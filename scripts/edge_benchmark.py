"""
edge_benchmark.py - Benchmark reproduzível para Edge TTS (etapas E2a e E3 do BACKLOG).

Mede por bloco (reusando `tts.converter_tts_bloco` e a concorrência/pausa de `config_android.py`):
  - tempo de conexão (handshake WebSocket via aiohttp)
  - tempo até o 1º byte de áudio
  - tempo total do bloco (incluindo eventuais retries)
  - caracteres sintetizados
  - falhas e retries

Usa exclusivamente texto neutro em português de domínio público embutido/gerado
(nunca texto de livro do usuário nem dado pessoal).

Uso:
    python scripts/edge_benchmark.py --dry-run
    python scripts/edge_benchmark.py --tamanhos 1500 2500 3500 --json-out resultado.json
"""

from __future__ import annotations

import argparse
import contextlib
import contextvars
import importlib.metadata
import json
import math
import os
import re
import sys
import tempfile
import time
from pathlib import Path
from typing import Any, Optional

import asyncio

ROOT_DIR = Path(__file__).resolve().parent.parent
PYTHON_SRC = ROOT_DIR / "app" / "src" / "main" / "python"
if str(PYTHON_SRC) not in sys.path:
    sys.path.insert(0, str(PYTHON_SRC))

TAMANHOS_PADRAO = (1500, 2500, 3500)
VOZ_PADRAO = "pt-BR-ThalitaMultilingualNeural"
CHARS_ALVO_PADRAO = 21000

# Texto neutro em português de domínio público (prosa descritiva sem dados pessoais).
PARAGRAFOS_DOMINIO_PUBLICO: tuple[str, ...] = (
    (
        "A observação cuidadosa dos céus sempre acompanhou as grandes viagens marítimas. "
        "Antes dos instrumentos eletrônicos, navegadores mediam a altura dos astros sobre o "
        "horizonte com quadrantes e astrolábios, comparando tabelas solares para estimar a "
        "latitude ao longo de semanas inteiras em mar aberto."
    ),
    (
        "Nas encostas voltadas para o oceano, a neblina da manhã sobe devagar entre as copas "
        "das árvores e condensa sobre as folhas largas. Pequenos filetes de água escorrem "
        "pelos troncos até alcançar o solo úmido, alimentando nascentes que formam riachos "
        "claros nos vales mais baixos."
    ),
    (
        "A arquitetura das antigas bibliotecas públicas priorizava grandes janelas altas para "
        "aproveitar a luz natural durante todo o dia. Mesas de madeira maciça ocupavam o salão "
        "central, enquanto estantes numeradas organizavam volumes de história, geografia, "
        "botânica e astronomia em corredores silenciosos."
    ),
    (
        "Os rios de planície mudam lentamente de curso ao longo das décadas. Durante as cheias "
        "sazonais, a correnteza deposita sedimentos férteis nas margens externas e escava novas "
        "curvas, desenhando meandros que podem ser vistos com nitidez do alto das colinas."
    ),
    (
        "O som viaja mais depressa na água do que no ar porque as moléculas do meio líquido "
        "estão muito mais próximas umas das outras. Essa propriedade física permite que ondas "
        "acústicas percorram longas distâncias submarinas sem perder tanta energia no trajeto."
    ),
    (
        "No outono, a redução gradual das horas de claridade altera o ritmo das plantas "
        "caducifólias. A produção de clorofila diminui, revelando pigmentos amarelos e "
        "alaranjados que antes ficavam ocultos sob o verde intenso do verão."
    ),
    (
        "Mapas topográficos representam o relevo por meio de curvas de nível traçadas em "
        "intervalos regulares de altitude. Quando as linhas aparecem muito próximas umas das "
        "outras, indicam uma subida íngreme; quando se afastam, revelam um terreno suave."
    ),
    (
        "A cerâmica cozida em fornos de alta temperatura preserva registros duradouros de "
        "oficinas antigas. Fragmentos encontrados em escavações mostram como artesãos "
        "selecionavam argilas locais, misturavam areia fina para evitar rachaduras e aplicavam "
        "esmaltes minerais antes da queima."
    ),
    (
        "Correntes atmosféricas em grande altitude funcionam como rios de vento que contornam "
        "o planeta de oeste para leste. Elas influenciam o deslocamento de frentes frias, a "
        "formação de nuvens altas e o tempo de travessia de aeronaves em rotas intercontinentais."
    ),
    (
        "Relógios de pêndulo dependem da regularidade da gravidade local e do comprimento da "
        "haste metálica. Pequenas variações de temperatura podem dilatar o metal e atrasar os "
        "ponteiros em alguns segundos por semana, exigindo ajustes periódicos de compensação."
    ),
)

_REGISTRO_TENTATIVAS: contextvars.ContextVar[Optional[list]] = contextvars.ContextVar(
    "edge_benchmark_tentativas", default=None
)
_TENTATIVA_ATUAL: contextvars.ContextVar[Optional[dict]] = contextvars.ContextVar(
    "edge_benchmark_tentativa_atual", default=None
)


def gerar_texto_neutro(alvo_chars: int) -> str:
    """Gera texto neutro em português de domínio público com pelo menos `alvo_chars` caracteres."""
    alvo = max(1, int(alvo_chars))
    partes: list[str] = []
    total = 0
    idx = 0
    while total < alvo:
        paragrafo = PARAGRAFOS_DOMINIO_PUBLICO[idx % len(PARAGRAFOS_DOMINIO_PUBLICO)]
        partes.append(paragrafo)
        total += len(paragrafo) + 2
        idx += 1
    return "\n\n".join(partes)


def dividir_blocos(texto: str, limite: int) -> list[str]:
    """Divide `texto` por sentenças em blocos de até `limite` caracteres (espelho de utils.dividir_em_sentencas)."""
    limite = max(1, int(limite))
    sentencas = re.split(r"(?<=[.!?])\s+", texto.strip())
    blocos: list[str] = []
    bloco_atual = ""
    for sentenca in sentencas:
        sentenca = sentenca.strip()
        if not sentenca:
            continue
        if len(bloco_atual) + len(sentenca) + 1 <= limite:
            bloco_atual += (" " if bloco_atual else "") + sentenca
        else:
            if bloco_atual:
                blocos.append(bloco_atual)
            if len(sentenca) > limite:
                blocos.extend(sentenca[i:i + limite] for i in range(0, len(sentenca), limite))
                bloco_atual = ""
            else:
                bloco_atual = sentenca
    if bloco_atual:
        blocos.append(bloco_atual)
    return blocos


def calcular_percentil(valores: list[Optional[float]], p: float) -> Optional[float]:
    """Percentil pelo método do posto mais próximo (alinhado a metricas_conversao._percentil).
    Ignora valores None; devolve None se não houver amostras válidas.
    """
    validos = sorted(float(v) for v in valores if v is not None)
    n = len(validos)
    if n == 0:
        return None
    posicao = max(1, math.ceil((p / 100.0) * n))
    return round(validos[min(posicao, n) - 1], 2)


def resumir_lote(chunk_limite: int, blocos: list[dict[str, Any]], tempo_parede_s: float) -> dict[str, Any]:
    """Calcula métricas agregadas de um lote de síntese para um dado `chunk_limite`."""
    blocos_total = len(blocos)
    blocos_validos = [b for b in blocos if b.get("ok")]
    blocos_ok = len(blocos_validos)
    blocos_falhos = blocos_total - blocos_ok

    tentativas_total = sum(int(b.get("tentativas", 1)) for b in blocos)
    retries_total = sum(
        int(b.get("retries", max(0, int(b.get("tentativas", 1)) - 1))) for b in blocos
    )
    tentativas_falhas = sum(
        max(0, int(b.get("tentativas", 1)) - (1 if b.get("ok") else 0)) for b in blocos
    )

    chars_total = sum(int(b.get("chars", 0)) for b in blocos)
    chars_ok = sum(int(b.get("chars", 0)) for b in blocos_validos)
    tempo_s = max(0.0, float(tempo_parede_s))

    taxa_falha_blocos = round(blocos_falhos / blocos_total, 4) if blocos_total > 0 else 0.0
    taxa_falha_tentativas = round(tentativas_falhas / tentativas_total, 4) if tentativas_total > 0 else 0.0
    vazao_chars_s = round(chars_ok / tempo_s, 2) if tempo_s > 0 else 0.0

    amostras_conexao = [b.get("conexao_ms") for b in blocos_validos]
    amostras_primeiro_byte = [b.get("primeiro_byte_ms") for b in blocos_validos]
    amostras_total = [b.get("total_ms") for b in blocos_validos]

    return {
        "chunk_limite": int(chunk_limite),
        "blocos_total": blocos_total,
        "blocos_ok": blocos_ok,
        "blocos_falhos": blocos_falhos,
        "tentativas_total": tentativas_total,
        "retries_total": retries_total,
        "tentativas_falhas": tentativas_falhas,
        "taxa_falha_blocos": taxa_falha_blocos,
        "taxa_falha_tentativas": taxa_falha_tentativas,
        "chars_total": chars_total,
        "chars_ok": chars_ok,
        "tempo_parede_s": round(tempo_s, 3),
        "vazao_chars_s": vazao_chars_s,
        "conexao_ms_p50": calcular_percentil(amostras_conexao, 50),
        "conexao_ms_p95": calcular_percentil(amostras_conexao, 95),
        "primeiro_byte_ms_p50": calcular_percentil(amostras_primeiro_byte, 50),
        "primeiro_byte_ms_p95": calcular_percentil(amostras_primeiro_byte, 95),
        "total_ms_p50": calcular_percentil(amostras_total, 50),
        "total_ms_p95": calcular_percentil(amostras_total, 95),
    }


def _fmt_num(val: Optional[float], casas: int = 1) -> str:
    if val is None:
        return "-"
    return f"{val:.{casas}f}"


def _fmt_par(p50: Optional[float], p95: Optional[float]) -> str:
    if p50 is None and p95 is None:
        return "-"
    return f"{_fmt_num(p50)} / {_fmt_num(p95)}"


def formatar_tabela_markdown(
    resultados: list[dict[str, Any]],
    metadata: Optional[dict[str, Any]] = None,
) -> str:
    """Formata os resultados dos tamanhos testados como resumo + tabela Markdown."""
    meta = metadata or {}
    versao = meta.get("edge_tts_versao", "desconhecida")
    voz = meta.get("voz", VOZ_PADRAO)
    workers = meta.get("workers_inicial", "-")
    teto = meta.get("workers_teto", "-")
    pausa = meta.get("pausa_entre_requisicoes_s", "-")
    modo = "dry-run (sem rede)" if meta.get("dry_run") else "rede real"

    linhas = [
        f"## Benchmark Edge TTS (`edge-tts=={versao}`)",
        "",
        f"- **Modo**: {modo}",
        f"- **Voz**: `{voz}`",
        f"- **Concorrência (`config_android.py`)**: inicial={workers}, teto={teto}, pausa={pausa}s",
        "",
        (
            "| CHUNK_LIMITE | Blocos (OK/Total) | Retries | Taxa de falha | "
            "Vazão (chars/s) | Conexão p50 / p95 (ms) | 1º byte p50 / p95 (ms) | "
            "Bloco total p50 / p95 (ms) | Parede (s) |"
        ),
        "| ---: | :---: | ---: | ---: | ---: | :---: | :---: | :---: | ---: |",
    ]
    for item in resultados:
        r = item["resumo"] if "resumo" in item else item
        taxa_pct = f"{r['taxa_falha_blocos'] * 100:.1f}%"
        linhas.append(
            f"| {r['chunk_limite']} | {r['blocos_ok']}/{r['blocos_total']} | "
            f"{r['retries_total']} | {taxa_pct} | {r['vazao_chars_s']:.2f} | "
            f"{_fmt_par(r['conexao_ms_p50'], r['conexao_ms_p95'])} | "
            f"{_fmt_par(r['primeiro_byte_ms_p50'], r['primeiro_byte_ms_p95'])} | "
            f"{_fmt_par(r['total_ms_p50'], r['total_ms_p95'])} | "
            f"{r['tempo_parede_s']:.2f} |"
        )
    return "\n".join(linhas)


class _WsCtxMedido:
    """Proxy leve para medir o handshake WebSocket de aiohttp.ClientSession.ws_connect."""

    def __init__(self, inner: Any, reg: dict[str, Any]):
        self._inner = inner
        self._reg = reg

    async def __aenter__(self):
        t0 = time.perf_counter()
        ws = await self._inner.__aenter__()
        elapsed_ms = (time.perf_counter() - t0) * 1000.0
        prev = self._reg.get("conexao_ms")
        self._reg["conexao_ms"] = elapsed_ms if prev is None else prev + elapsed_ms
        return ws

    async def __aexit__(self, exc_type, exc, tb):
        return await self._inner.__aexit__(exc_type, exc, tb)

    def __await__(self):
        async def _coro():
            t0 = time.perf_counter()
            ws = await self._inner
            elapsed_ms = (time.perf_counter() - t0) * 1000.0
            prev = self._reg.get("conexao_ms")
            self._reg["conexao_ms"] = elapsed_ms if prev is None else prev + elapsed_ms
            return ws

        return _coro().__await__()


@contextlib.contextmanager
def _instrumentar_edge(tts_mod: Any, dry_run: bool):
    """Instala wrappers reversíveis em aiohttp/tts para medir conexão, 1º byte e retries."""
    orig_salvar = tts_mod._salvar_edge_com_vigia
    orig_cache_get = tts_mod.CACHE.get
    orig_cache_put = tts_mod.CACHE.put
    orig_communicate = tts_mod.edge_tts.Communicate
    aiohttp_mod = tts_mod.aiohttp
    orig_ws_connect = aiohttp_mod.ClientSession.ws_connect if aiohttp_mod is not None else None

    async def _salvar_medido(communicate, arquivo_saida: str, sem_dados_s: float) -> None:
        tentativas = _REGISTRO_TENTATIVAS.get()
        if tentativas is None:
            return await orig_salvar(communicate, arquivo_saida, sem_dados_s)

        reg: dict[str, Any] = {
            "conexao_ms": None,
            "primeiro_byte_ms": None,
            "total_ms": None,
            "bytes_audio": 0,
            "ok": False,
            "erro": "",
        }
        tentativas.append(reg)
        inicio = time.perf_counter()
        token = _TENTATIVA_ATUAL.set(reg)
        orig_stream = communicate.stream

        async def _stream_medido():
            async for chunk in orig_stream():
                if chunk.get("type") == "audio":
                    data = chunk.get("data") or b""
                    if data and reg["primeiro_byte_ms"] is None:
                        reg["primeiro_byte_ms"] = round((time.perf_counter() - inicio) * 1000.0, 2)
                    reg["bytes_audio"] += len(data)
                yield chunk

        communicate.stream = _stream_medido
        try:
            await orig_salvar(communicate, arquivo_saida, sem_dados_s)
        except Exception as exc:
            reg["erro"] = f"{type(exc).__name__}: {str(exc)[:120]}"
            raise
        else:
            if os.path.exists(arquivo_saida) and os.path.getsize(arquivo_saida) > 500:
                reg["ok"] = True
            else:
                reg["erro"] = "arquivo_invalido"
        finally:
            if reg["conexao_ms"] is not None:
                reg["conexao_ms"] = round(float(reg["conexao_ms"]), 2)
            reg["total_ms"] = round((time.perf_counter() - inicio) * 1000.0, 2)
            _TENTATIVA_ATUAL.reset(token)

    def _ws_connect_medido(self, *args, **kwargs):
        ctx = orig_ws_connect(self, *args, **kwargs)
        reg = _TENTATIVA_ATUAL.get()
        if reg is None:
            return ctx
        return _WsCtxMedido(ctx, reg)

    class _DryRunCommunicate:
        def __init__(self, text: str, voice: str = VOZ_PADRAO, **_kwargs):
            self._text = text
            self._voice = voice

        async def stream(self):
            reg = _TENTATIVA_ATUAL.get()
            await asyncio.sleep(0.005)
            if reg is not None and reg.get("conexao_ms") is None:
                reg["conexao_ms"] = 5.0
            await asyncio.sleep(0.005)
            yield {"type": "WordBoundary", "offset": 0, "duration": 1, "text": "Teste"}
            yield {"type": "audio", "data": b"\xff\xfb" + b"\x00" * max(600, min(4096, len(self._text)))}

    tts_mod._salvar_edge_com_vigia = _salvar_medido
    tts_mod.CACHE.get = lambda *_a, **_kw: None
    tts_mod.CACHE.put = lambda *_a, **_kw: None
    if orig_ws_connect is not None and not dry_run:
        aiohttp_mod.ClientSession.ws_connect = _ws_connect_medido
    if dry_run:
        tts_mod.edge_tts.Communicate = _DryRunCommunicate
    try:
        yield
    finally:
        tts_mod._salvar_edge_com_vigia = orig_salvar
        tts_mod.CACHE.get = orig_cache_get
        tts_mod.CACHE.put = orig_cache_put
        tts_mod.edge_tts.Communicate = orig_communicate
        if orig_ws_connect is not None:
            aiohttp_mod.ClientSession.ws_connect = orig_ws_connect


async def _executar_lote(
    chunk_limite: int,
    blocos_texto: list[str],
    voz: str,
    tentativas: int,
    pasta_saida: Path,
    tts_mod: Any,
    cfg_mod: Any,
) -> dict[str, Any]:
    """Executa a síntese concorrente de um lote usando `tts.converter_tts_bloco` e `LimiteAdaptativo`."""
    tts_mod.zerar_diagnostico_edge()
    tts_mod._limpar_edge_ipv4()
    cfg_mod.SEMAFORO_TTS = None
    cfg_mod._RATE_LOCK = None

    limitador = cfg_mod.LimiteAdaptativo(
        inicial=cfg_mod.TTS_WORKERS,
        minimo=2,
        teto=cfg_mod.TTS_WORKERS_TETO,
        adaptativo=True,
    )
    lento_limite_ms = 60000.0

    async def _rodar_bloco(idx: int, texto: str) -> dict[str, Any]:
        arquivo = str(pasta_saida / f"c{chunk_limite}_b{idx:04d}.mp3")
        tentativas_reg: list[dict[str, Any]] = []
        token = _REGISTRO_TENTATIVAS.set(tentativas_reg)
        async with limitador:
            inicio_bloco = time.perf_counter()
            ok = False
            erro = ""
            try:
                ok = await tts_mod.converter_tts_bloco(
                    texto, voz, arquivo, tentativas=tentativas
                )
            except Exception as exc:
                erro = f"{type(exc).__name__}: {str(exc)[:120]}"
                ok = False
            finally:
                total_ms = round((time.perf_counter() - inicio_bloco) * 1000.0, 2)
                _REGISTRO_TENTATIVAS.reset(token)

            limitador.registrar(bool(ok), lento=total_ms >= lento_limite_ms)

        bytes_audio = os.path.getsize(arquivo) if ok and os.path.exists(arquivo) else 0
        tentativa_ref = next((t for t in reversed(tentativas_reg) if t.get("ok")), None)
        if tentativa_ref is None and tentativas_reg:
            tentativa_ref = tentativas_reg[-1]

        qtd_tentativas = len(tentativas_reg) if tentativas_reg else 1
        ultimo_erro = erro or (tentativa_ref.get("erro", "") if tentativa_ref else "")
        return {
            "idx": idx,
            "chars": len(texto),
            "ok": bool(ok),
            "tentativas": qtd_tentativas,
            "retries": max(0, qtd_tentativas - 1),
            "conexao_ms": tentativa_ref.get("conexao_ms") if tentativa_ref else None,
            "primeiro_byte_ms": tentativa_ref.get("primeiro_byte_ms") if tentativa_ref else None,
            "total_ms": total_ms,
            "bytes_audio": bytes_audio,
            "erro": "" if ok else ultimo_erro,
            "tentativas_detalhes": tentativas_reg,
        }

    inicio_parede = time.perf_counter()
    blocos_medidos = await asyncio.gather(
        *(_rodar_bloco(idx, texto) for idx, texto in enumerate(blocos_texto))
    )
    tempo_parede_s = time.perf_counter() - inicio_parede

    blocos_ordenados = sorted(blocos_medidos, key=lambda b: b["idx"])
    resumo = resumir_lote(chunk_limite, blocos_ordenados, tempo_parede_s)
    return {
        "resumo": resumo,
        "diagnostico_edge": tts_mod.obter_diagnostico_edge(),
        "blocos": blocos_ordenados,
    }


def _versao_edge_tts() -> str:
    try:
        return importlib.metadata.version("edge-tts")
    except Exception:
        return "desconhecida"


async def executar_benchmark(
    tamanhos: list[int],
    chars_alvo: int = CHARS_ALVO_PADRAO,
    voz: str = VOZ_PADRAO,
    tentativas: Optional[int] = None,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Executa o benchmark para todos os `tamanhos` de CHUNK_LIMITE e devolve o relatório completo."""
    import config_android as cfg_mod
    import tts as tts_mod

    tentativas_efetivas = int(tentativas) if tentativas is not None else tts_mod._MAX_RETRIES
    texto_base = gerar_texto_neutro(chars_alvo)

    resultados: list[dict[str, Any]] = []
    with tempfile.TemporaryDirectory(prefix="lyly_edge_bench_") as tmp_dir:
        tmp_path = Path(tmp_dir)
        files_dir = tmp_path / "files"
        cache_dir = tmp_path / "cache"
        files_dir.mkdir(parents=True, exist_ok=True)
        cache_dir.mkdir(parents=True, exist_ok=True)
        cfg_mod.init(str(files_dir), str(cache_dir))

        with _instrumentar_edge(tts_mod, dry_run=dry_run):
            for tamanho in tamanhos:
                blocos_texto = dividir_blocos(texto_base, tamanho)
                pasta_lote = tmp_path / f"lote_{tamanho}"
                pasta_lote.mkdir(parents=True, exist_ok=True)
                lote_res = await _executar_lote(
                    chunk_limite=tamanho,
                    blocos_texto=blocos_texto,
                    voz=voz,
                    tentativas=tentativas_efetivas,
                    pasta_saida=pasta_lote,
                    tts_mod=tts_mod,
                    cfg_mod=cfg_mod,
                )
                resultados.append(lote_res)

    return {
        "edge_tts_versao": _versao_edge_tts(),
        "voz": voz,
        "chars_alvo": int(chars_alvo),
        "tentativas_max": tentativas_efetivas,
        "dry_run": bool(dry_run),
        "workers_inicial": cfg_mod.TTS_WORKERS,
        "workers_teto": cfg_mod.TTS_WORKERS_TETO,
        "pausa_entre_requisicoes_s": 0.18,
        "resultados": resultados,
    }


def _parse_args(argv: Optional[list[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Benchmark Edge TTS (etapas E2a e E3) usando tts.py e config_android.py."
    )
    parser.add_argument(
        "--tamanhos",
        type=int,
        nargs="+",
        default=list(TAMANHOS_PADRAO),
        help="Valores de CHUNK_LIMITE a testar (padrão: 1500 2500 3500).",
    )
    parser.add_argument(
        "--chars-alvo",
        type=int,
        default=CHARS_ALVO_PADRAO,
        help="Quantidade aproximada de caracteres sintetizados por tamanho (padrão: 21000).",
    )
    parser.add_argument(
        "--voz",
        default=VOZ_PADRAO,
        help=f"Voz Edge TTS usada no benchmark (padrão: {VOZ_PADRAO}).",
    )
    parser.add_argument(
        "--tentativas",
        type=int,
        default=None,
        help="Máximo de tentativas por bloco (padrão: _MAX_RETRIES de tts.py).",
    )
    parser.add_argument(
        "--json-out",
        default="",
        help="Caminho do arquivo JSON de saída (opcional).",
    )
    parser.add_argument(
        "--markdown-out",
        default="",
        help="Caminho do arquivo Markdown de saída (opcional).",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Executa sem rede usando mock determinístico de edge_tts.Communicate.",
    )
    return parser.parse_args(argv)


def main(argv: Optional[list[str]] = None) -> int:
    args = _parse_args(argv)
    relatorio = asyncio.run(
        executar_benchmark(
            tamanhos=args.tamanhos,
            chars_alvo=args.chars_alvo,
            voz=args.voz,
            tentativas=args.tentativas,
            dry_run=args.dry_run,
        )
    )
    tabela_md = formatar_tabela_markdown(relatorio["resultados"], metadata=relatorio)
    print(tabela_md)

    if args.markdown_out:
        md_path = Path(args.markdown_out)
        md_path.parent.mkdir(parents=True, exist_ok=True)
        md_path.write_text(tabela_md + "\n", encoding="utf-8")

    if args.json_out:
        json_path = Path(args.json_out)
        json_path.parent.mkdir(parents=True, exist_ok=True)
        json_path.write_text(
            json.dumps(relatorio, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
