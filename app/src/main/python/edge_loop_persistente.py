"""
edge_loop_persistente.py - Event loop Python persistente em thread daemon para Edge TTS na guiada.

Evita abrir um event loop novo a cada parágrafo na leitura guiada (etapa E1c), permitindo
2 chamadas Edge simultâneas (prefetch + reprodução) no mesmo loop sem erro
"bound to a different event loop", com cancelamento por `request_id`, recuperação automática
se o loop morrer e shutdown limpo.
"""

import asyncio
import atexit
import collections
import concurrent.futures
import sys
import threading
from typing import Any, Callable, Coroutine, Optional


class EdgeLoopPersistente:
    """Runner de um event loop asyncio persistente em thread daemon própria."""

    def __init__(self, nome_thread: str = "lyly-edge-loop"):
        self._nome_thread = nome_thread
        self._lock = threading.Lock()
        self._loop: Optional[asyncio.AbstractEventLoop] = None
        self._thread: Optional[threading.Thread] = None
        self._pronto: Optional[threading.Event] = None
        self._tarefas: dict[str, dict[str, Any]] = {}
        self._cancelados_pendentes: collections.deque[str] = collections.deque(maxlen=64)
        self._anon_seq = 0

    def loop_atual(self) -> Optional[asyncio.AbstractEventLoop]:
        """Devolve o loop ativo se estiver rodando e aberto; None caso contrário."""
        with self._lock:
            loop = self._loop
            thread = self._thread
            if (
                loop is not None
                and not loop.is_closed()
                and loop.is_running()
                and thread is not None
                and thread.is_alive()
            ):
                return loop
            return None

    def _garantir_loop(self) -> asyncio.AbstractEventLoop:
        for _ in range(3):
            esperar_evento: Optional[threading.Event] = None
            thread_morrendo: Optional[threading.Thread] = None
            with self._lock:
                loop = self._loop
                thread = self._thread
                if (
                    loop is not None
                    and not loop.is_closed()
                    and loop.is_running()
                    and thread is not None
                    and thread.is_alive()
                ):
                    return loop

                if thread is not None and thread.is_alive():
                    if self._pronto is not None and not self._pronto.is_set():
                        esperar_evento = self._pronto
                    elif thread is not threading.current_thread():
                        thread_morrendo = thread
                else:
                    pronto = threading.Event()
                    self._pronto = pronto
                    self._loop = None

                    def _rodar(ev: threading.Event = pronto) -> None:
                        novo_loop = asyncio.new_event_loop()
                        asyncio.set_event_loop(novo_loop)
                        try:
                            with self._lock:
                                self._loop = novo_loop
                            novo_loop.call_soon(ev.set)
                            novo_loop.run_forever()
                        except BaseException:
                            ev.set()
                        finally:
                            try:
                                pendentes = [t for t in asyncio.all_tasks(novo_loop) if not t.done()]
                                for t in pendentes:
                                    t.cancel()
                                if pendentes:
                                    novo_loop.run_until_complete(
                                        asyncio.gather(*pendentes, return_exceptions=True)
                                    )
                                tts_mod = sys.modules.get("tts")
                                if tts_mod is not None and hasattr(tts_mod, "fechar_sessoes_http_do_loop"):
                                    novo_loop.run_until_complete(tts_mod.fechar_sessoes_http_do_loop())
                                novo_loop.run_until_complete(novo_loop.shutdown_asyncgens())
                            except Exception:
                                pass
                            try:
                                novo_loop.close()
                            except Exception:
                                pass
                            with self._lock:
                                if self._loop is novo_loop:
                                    self._loop = None
                                    self._thread = None
                                    self._pronto = None

                    nova_thread = threading.Thread(
                        target=_rodar, name=self._nome_thread, daemon=True
                    )
                    self._thread = nova_thread
                    nova_thread.start()
                    esperar_evento = pronto

            if thread_morrendo is not None:
                thread_morrendo.join(timeout=5.0)
                continue

            if esperar_evento is not None and not esperar_evento.wait(timeout=5.0):
                raise RuntimeError("Timeout ao iniciar event loop persistente Edge.")

            with self._lock:
                loop = self._loop
                thread = self._thread
                if (
                    loop is not None
                    and not loop.is_closed()
                    and loop.is_running()
                    and thread is not None
                    and thread.is_alive()
                ):
                    return loop

        raise RuntimeError("Não foi possível inicializar event loop persistente Edge.")

    def _cancelar_entry_locked(self, entry: dict[str, Any]) -> bool:
        entry["cancelado"] = True
        task = entry.get("task")
        loop = entry.get("loop")
        if task is not None and loop is not None and not loop.is_closed():
            try:
                loop.call_soon_threadsafe(task.cancel)
                return True
            except RuntimeError:
                pass
        fut = entry.get("fut")
        if fut is not None:
            return bool(fut.cancel())
        return False

    def executar(
        self,
        criar_coro: Callable[[], Coroutine],
        request_id: str = "",
        timeout: Optional[float] = None,
    ):
        """Agenda a corrotina no loop persistente e aguarda o resultado na thread chamadora."""
        with self._lock:
            if request_id and request_id in self._cancelados_pendentes:
                self._cancelados_pendentes.remove(request_id)
                raise asyncio.CancelledError()
            if request_id:
                req_id = request_id
            else:
                self._anon_seq += 1
                req_id = f"_anon_{self._anon_seq}"

        fut: Optional[concurrent.futures.Future] = None
        entry: Optional[dict[str, Any]] = None
        for tentativa in range(2):
            loop = self._garantir_loop()
            entry_atual: dict[str, Any] = {
                "loop": loop,
                "task": None,
                "fut": None,
                "cancelado": False,
            }
            with self._lock:
                self._tarefas[req_id] = entry_atual

            coro_interna = criar_coro()

            async def _executar_rastreado(
                c: Coroutine = coro_interna,
                reg: dict[str, Any] = entry_atual,
            ):
                try:
                    with self._lock:
                        reg["task"] = asyncio.current_task()
                        ja_cancelado = reg["cancelado"]
                    if ja_cancelado:
                        raise asyncio.CancelledError()
                    return await c
                finally:
                    try:
                        c.close()
                    except Exception:
                        pass

            coro_wrapper = _executar_rastreado()
            try:
                fut = asyncio.run_coroutine_threadsafe(coro_wrapper, loop)
                entry_atual["fut"] = fut
                entry = entry_atual
                break
            except RuntimeError:
                for pendente in (coro_wrapper, coro_interna):
                    try:
                        pendente.close()
                    except Exception:
                        pass
                with self._lock:
                    estava_cancelado = bool(entry_atual.get("cancelado"))
                    if self._tarefas.get(req_id) is entry_atual:
                        self._tarefas.pop(req_id, None)
                if estava_cancelado:
                    raise asyncio.CancelledError()
                if tentativa == 1:
                    raise

        assert fut is not None and entry is not None
        with self._lock:
            if request_id and request_id in self._cancelados_pendentes:
                self._cancelados_pendentes.remove(request_id)
                self._cancelar_entry_locked(entry)

        try:
            return fut.result(timeout=timeout)
        except concurrent.futures.CancelledError as exc:
            raise asyncio.CancelledError() from exc
        except BaseException:
            if not fut.done():
                with self._lock:
                    self._cancelar_entry_locked(entry)
            raise
        finally:
            with self._lock:
                if self._tarefas.get(req_id) is entry:
                    self._tarefas.pop(req_id, None)

    def cancelar(self, request_id: str = "") -> int:
        """Cancela a tarefa em andamento com `request_id` (ou todas se vazio)."""
        with self._lock:
            if request_id:
                entry = self._tarefas.get(request_id)
                if entry is not None:
                    self._cancelar_entry_locked(entry)
                    return 1
                if request_id not in self._cancelados_pendentes:
                    self._cancelados_pendentes.append(request_id)
                return 0
            canceladas = 0
            for entry in list(self._tarefas.values()):
                if self._cancelar_entry_locked(entry):
                    canceladas += 1
            return canceladas

    def shutdown(self, timeout: float = 5.0) -> None:
        """Encerra o loop persistente e aguarda o término da thread daemon."""
        with self._lock:
            loop = self._loop
            thread = self._thread
            for entry in list(self._tarefas.values()):
                self._cancelar_entry_locked(entry)
            self._cancelados_pendentes.clear()
            if loop is not None and not loop.is_closed():
                try:
                    loop.call_soon_threadsafe(loop.stop)
                except RuntimeError:
                    pass

        if thread is not None and thread is not threading.current_thread():
            thread.join(timeout=timeout)


_RUNNER_EDGE = EdgeLoopPersistente()


def executar_no_loop_edge(
    criar_coro: Callable[[], Coroutine],
    request_id: str = "",
    timeout: Optional[float] = None,
):
    return _RUNNER_EDGE.executar(criar_coro, request_id=request_id, timeout=timeout)


def cancelar_no_loop_edge(request_id: str = "") -> int:
    return _RUNNER_EDGE.cancelar(request_id=request_id)


def encerrar_loop_edge(timeout: float = 5.0) -> None:
    _RUNNER_EDGE.shutdown(timeout=timeout)


atexit.register(encerrar_loop_edge)
