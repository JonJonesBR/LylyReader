"""
audio_cache.py - Cache de chunks de áudio em disco.
Adaptado para Android/Chaquopy.

DIR não é criado no __init__ - é criado sob demanda em get/put.
config_android.init() reaponta CACHE.DIR para context.cacheDir após inicializar.
"""

import hashlib
import json
import os
import shutil
import tempfile
import time
from pathlib import Path
from typing import Optional


class AudioCache:
    # Placeholder - será substituído por config_android.init()
    # NÃO usa Path.home() nem /tmp pois o Android bloqueia ambos
    DIR = Path("/data/local/tmp/audio_chunks_placeholder")
    MIN_SIZE = 200
    MAX_WORDS_BYTES = 1024 * 1024
    MAX_AGE_DAYS = 7
    MAX_BYTES = 256 * 1024 * 1024
    TRIM_EVERY_WRITES = 64
    TRIM_INTERVAL_S = 300.0
    PROTECT_RECENT_S = 60.0

    def __init__(self):
        # Não cria o diretório aqui - espera o init() do config_android
        self._dir_ready: Optional[Path] = None
        self._writes_since_trim = 0
        self._last_trim_ts = time.monotonic()

    def _ensure_dir(self):
        """Garante que o diretório existe, evitando mkdir repetido enquanto DIR não muda."""
        if self._dir_ready == self.DIR and self.DIR.is_dir():
            return
        try:
            self.DIR.mkdir(parents=True, exist_ok=True)
            self._dir_ready = self.DIR
        except Exception:
            pass

    def _key(self, text: str, voice: str, engine: str) -> str:
        return hashlib.sha256(f"{engine}:{voice}:{text}".encode()).hexdigest()[:16]

    def _path(self, text: str, voice: str, engine: str) -> Path:
        return self.DIR / f"{self._key(text, voice, engine)}.bin"

    def get(self, text: str, voice: str, engine: str) -> Optional[bytes]:
        self._ensure_dir()
        p = self._path(text, voice, engine)
        try:
            data = p.read_bytes()
            if len(data) < self.MIN_SIZE:
                return None
            try:
                os.utime(p, None)
            except OSError:
                pass
            return data
        except OSError:
            return None

    def copy_to(self, text: str, voice: str, engine: str, dest_path) -> bool:
        """Copia o áudio em cache direto para dest_path sem carregar o arquivo inteiro em RAM."""
        if "get" in self.__dict__:
            data = self.get(text, voice, engine)
            if not data:
                return False
            try:
                Path(dest_path).write_bytes(data)
                return True
            except OSError:
                return False
        self._ensure_dir()
        p = self._path(text, voice, engine)
        try:
            st = p.stat()
            if st.st_size < self.MIN_SIZE:
                return False
            shutil.copyfile(p, dest_path)
            try:
                os.utime(p, None)
            except OSError:
                pass
            return True
        except OSError:
            return False

    def put(self, text: str, voice: str, engine: str, data: bytes) -> bool:
        if not data or len(data) < self.MIN_SIZE:
            return False
        self._ensure_dir()
        if not self._write_atomic(self._path(text, voice, engine), data):
            return False
        self._maybe_trim()
        return True

    @staticmethod
    def _write_atomic(destino: Path, data: bytes) -> bool:
        temporario = None
        try:
            with tempfile.NamedTemporaryFile(dir=destino.parent, delete=False) as arquivo:
                temporario = Path(arquivo.name)
                arquivo.write(data)
            os.replace(temporario, destino)
            return True
        except OSError:
            if temporario is not None:
                try:
                    temporario.unlink()
                except OSError:
                    pass
            return False

    @staticmethod
    def _audio_digest(path) -> str:
        # A mesma chave pode receber outro MP3 enquanto a guiada lê o anterior.
        digest = hashlib.sha256()
        with open(path, "rb") as audio:
            for bloco in iter(lambda: audio.read(65536), b""):
                digest.update(bloco)
        return digest.hexdigest()

    def put_words(self, text, voice, engine, audio_path, words) -> bool:
        # Também termina em .bin para participar do teto, expiração e limpeza dos dois caches.
        destino = self._path(text, voice, engine).with_suffix(".words.bin")
        try:
            data = json.dumps([self._audio_digest(audio_path), words], ensure_ascii=False).encode()
            return len(data) <= self.MAX_WORDS_BYTES and self._write_atomic(destino, data)
        except (OSError, ValueError, TypeError):
            return False

    def get_words(self, text, voice, engine, audio_path) -> list:
        path = self._path(text, voice, engine).with_suffix(".words.bin")
        try:
            with path.open("rb") as arquivo:
                if os.fstat(arquivo.fileno()).st_size > self.MAX_WORDS_BYTES:
                    return []
                digest, words = json.load(arquivo)
            if not isinstance(words, list) or digest != self._audio_digest(audio_path):
                return []
            if not all(
                isinstance(w, dict) and isinstance(w.get("texto"), str)
                and type(w.get("inicio_ms")) is int and type(w.get("fim_ms")) is int
                and 0 <= w["inicio_ms"] <= w["fim_ms"]
                for w in words
            ):
                return []
            os.utime(path, None)
            return words
        except (OSError, ValueError, TypeError, RecursionError):
            return []

    def put_from_file(self, text: str, voice: str, engine: str, src_path) -> bool:
        """Publica no cache a partir de um arquivo existente sem ler o conteúdo todo em RAM."""
        origem = Path(src_path)
        if "put" in self.__dict__:
            try:
                return bool(self.put(text, voice, engine, origem.read_bytes()))
            except OSError:
                return False
        try:
            if not origem.is_file() or origem.stat().st_size < self.MIN_SIZE:
                return False
        except OSError:
            return False
        self._ensure_dir()
        temporario = None
        try:
            destino = self._path(text, voice, engine)
            with tempfile.NamedTemporaryFile(dir=destino.parent, delete=False) as arquivo:
                temporario = Path(arquivo.name)
                with origem.open("rb") as src:
                    shutil.copyfileobj(src, arquivo, length=65536)
            os.replace(temporario, destino)
            self._maybe_trim()
            return True
        except OSError:
            if temporario is not None:
                try:
                    temporario.unlink()
                except OSError:
                    pass
            return False

    def _maybe_trim(self) -> None:
        self._writes_since_trim += 1
        agora = time.monotonic()
        if (
            self._writes_since_trim < self.TRIM_EVERY_WRITES
            and (agora - self._last_trim_ts) < self.TRIM_INTERVAL_S
        ):
            return
        self._writes_since_trim = 0
        self._last_trim_ts = agora
        try:
            self._podar_uma_passada(self.MAX_AGE_DAYS, self.MAX_BYTES)
        except Exception:
            pass

    def _podar_uma_passada(
        self,
        max_age_days: int,
        max_bytes: int,
        now: Optional[float] = None,
    ) -> int:
        """Expira antigos e aplica o teto de tamanho em uma única varredura os.scandir."""
        if not self.DIR.is_dir():
            return 0
        agora = time.time() if now is None else now
        cutoff = (agora - max_age_days * 86400) if max_age_days >= 0 else None
        itens = []
        total = 0
        removidos = 0
        try:
            with os.scandir(self.DIR) as entries:
                for entry in entries:
                    if not entry.name.endswith(".bin"):
                        continue
                    try:
                        st = entry.stat(follow_symlinks=False)
                    except OSError:
                        continue
                    if cutoff is not None and st.st_mtime < cutoff:
                        try:
                            os.unlink(entry.path)
                            removidos += 1
                        except OSError:
                            pass
                        continue
                    if max_bytes > 0:
                        total += st.st_size
                        itens.append((st.st_mtime, st.st_size, entry.path))
        except OSError:
            return removidos
        if max_bytes <= 0 or total <= max_bytes:
            return removidos
        alvo = int(max_bytes * 0.8)
        itens.sort(key=lambda item: item[0])
        for mtime, tamanho, caminho in itens:
            if total <= alvo:
                break
            if (agora - mtime) < self.PROTECT_RECENT_S:
                continue
            try:
                os.unlink(caminho)
                total -= tamanho
                removidos += 1
            except OSError:
                pass
        return removidos

    def trim_to_max_bytes(self, max_bytes: int, now: Optional[float] = None) -> int:
        """Apaga os arquivos .bin mais antigos até voltar a 80% de max_bytes, protegendo os recentes."""
        if max_bytes <= 0:
            return 0
        return self._podar_uma_passada(max_age_days=-1, max_bytes=max_bytes, now=now)

    def clear_old(self, days: int = 7) -> int:
        return self._podar_uma_passada(max_age_days=days, max_bytes=0)

    def clear_all(self) -> int:
        return self.clear_old(days=0)


def copy_cache_to(cache, text: str, voice: str, engine: str, dest_path) -> bool:
    """Copia do cache direto para dest_path quando cache é AudioCache; com mocks, cai no get()."""
    if isinstance(cache, AudioCache):
        return cache.copy_to(text, voice, engine, dest_path)
    data = cache.get(text, voice, engine)
    if not data:
        return False
    Path(dest_path).write_bytes(data)
    return True


CACHE = AudioCache()
