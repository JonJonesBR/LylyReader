"""
gemini_tts.py - Cliente Gemini TTS com rotação de chaves e cache.
Adaptado do Studio AI para o Bot Audiobook.

Funcionalidades:
  - KeyManager: rotação automática de chaves API com asyncio.Lock
  - GeminiTTSClient: síntese via Gemini API, converte PCM->WAV
  - Integração com AudioCache
  - Retry com backoff exponencial (até 10 tentativas)
"""

import asyncio
import base64
import os
import struct
import xml.sax.saxutils as saxutils
from pathlib import Path
from typing import List, Optional

import aiohttp

from audio_cache import CACHE, copy_cache_to
from config_android import logger
from erros_tts import ErroDeChave

# Texto que o Google devolve (HTTP 400) quando a chave é inválida ou mal formada.
_MARCAS_CHAVE_INVALIDA_GEMINI = ("API_KEY_INVALID", "API key not valid")


def _chave_invalida_gemini(texto_erro: str) -> bool:
    return any(marca in texto_erro for marca in _MARCAS_CHAVE_INVALIDA_GEMINI)


# Nome do motor no cache de áudio. Mudou com a chegada do 3.8 e da instrução de estilo: o áudio antigo,
# mais plano, não é reaproveitado.
MOTOR_CACHE_GEMINI = "gemini-estilo1"

# Instrução de estilo dos modelos 3.x. Fica em inglês (o Google recomenda assim mesmo para texto em outra
# língua) e não é lida em voz alta: vai separada do texto, em speech_metadata.
_ESTILO_NARRACAO = (
    "Expressive, warm audiobook narration. Read the text exactly as written, following its punctuation, "
    "and act out the dialogue with natural emotion."
)
_ESTILO_PORTUGUES = " Brazilian Portuguese accent."
_LETRAS_DO_PORTUGUES = set("ãõçÃÕÇ")


# Modelos indisponíveis nesta sessão do app. Cada trecho cria
# um cliente novo; sem esta memória, quem não tem acesso ao 3.8 esperaria as duas recusas em todo trecho.
_MODELOS_RECUSADOS: set = set()


def modelos_a_tentar(modelos: List[str]) -> List[str]:
    """Modelos na ordem, sem os que já recusaram; se todos recusaram, tenta a lista inteira de novo."""
    disponiveis = [m for m in modelos if m not in _MODELOS_RECUSADOS]
    return disponiveis or list(modelos)


def modelo_aceita_estilo(modelo: str) -> bool:
    """Os modelos TTS da geração 3 (3.1, 3.8...) aceitam a instrução de estilo; os 2.5 não."""
    return modelo.startswith("gemini-3")


def estilo_para(texto: str) -> str:
    """Estilo de narração; com sotaque brasileiro quando o texto tem letras típicas do português."""
    if any(c in _LETRAS_DO_PORTUGUES for c in texto):
        return _ESTILO_NARRACAO + _ESTILO_PORTUGUES
    return _ESTILO_NARRACAO


def corpo_do_pedido(modelo: str, texto: str, voz: str) -> dict:
    """
    Corpo do generateContent. Nos modelos 3.x a voz vai em voiceConfig.voice e o estilo em
    speech_metadata; nos 2.5, o formato antigo (prebuiltVoiceConfig), sem estilo.
    """
    if modelo_aceita_estilo(modelo):
        return {
            "contents": [{
                "role": "user",
                "parts": [{"text": texto, "speech_metadata": {"style": estilo_para(texto)}}],
            }],
            "generationConfig": {
                "responseModalities": ["AUDIO"],
                "speechConfig": {"voiceConfig": {"voice": voz}},
            },
        }
    return {
        "contents": [{"parts": [{"text": texto}]}],
        "generationConfig": {
            "responseModalities": ["AUDIO"],
            "speechConfig": {
                "voiceConfig": {
                    "prebuiltVoiceConfig": {"voiceName": voz}
                }
            },
        },
    }


# =============================================================================
# GERENCIADOR DE CHAVES GEMINI
# =============================================================================

class KeyManager:
    def __init__(self, keys: List[str]):
        self._keys = [k.strip() for k in keys if k.strip()]
        self._idx  = 0
        self._lock = asyncio.Lock()

    @property
    def has_keys(self) -> bool:
        return bool(self._keys)

    @property
    def count(self) -> int:
        return len(self._keys)

    async def current(self) -> Optional[str]:
        async with self._lock:
            return self._keys[self._idx] if self._keys else None

    async def rotate(self):
        async with self._lock:
            if not self._keys:
                return
            old = self._idx
            self._idx = (self._idx + 1) % len(self._keys)
            logger.warning(f"Chave Gemini rotacionada: #{old+1} -> #{self._idx+1}")


# =============================================================================
# CLIENTE GEMINI TTS
# =============================================================================

class GeminiTTSClient:
    API = "https://generativelanguage.googleapis.com/v1beta/models"

    def __init__(
        self,
        km: KeyManager,
        models,
        speaking_rate: float = 0.95,
        enable_ssml: bool = True,
        session: Optional[aiohttp.ClientSession] = None,
    ):
        self.km             = km
        # Aceita string (compat legada) ou lista de modelos para rotação
        self._models: List[str] = [models] if isinstance(models, str) else list(models)
        self.model          = self._models[0]  # propriedade legada
        self.speaking_rate  = max(0.5, min(2.0, speaking_rate))  # 0.5 a 2.0
        self.enable_ssml    = enable_ssml
        self._sess: Optional[aiohttp.ClientSession] = session
        self._sess_externa: bool = session is not None

    async def __aenter__(self):
        if self._sess is None or getattr(self._sess, "closed", False):
            timeout = aiohttp.ClientTimeout(total=120)
            self._sess = aiohttp.ClientSession(timeout=timeout)
            self._sess_externa = False
        return self

    async def __aexit__(self, *_):
        if self._sess and not self._sess_externa:
            await self._sess.close()

    @staticmethod
    def _pcm_to_wav(pcm: bytes) -> bytes:
        """Converte PCM bruto (24000Hz, mono, 16-bit) para WAV com header RIFF."""
        sr, ch, bps = 24000, 1, 16
        size = len(pcm)
        hdr  = bytearray()
        hdr += b"RIFF" + struct.pack("<I", 36 + size) + b"WAVE"
        hdr += b"fmt " + struct.pack("<IHHIIHH", 16, 1, ch, sr,
                                      sr * ch * bps // 8, ch * bps // 8, bps)
        hdr += b"data" + struct.pack("<I", size)
        return bytes(hdr) + pcm

    @classmethod
    def _audio_para_wav(cls, audio: bytes) -> bytes:
        """Os modelos 3.x já devolvem um WAV completo; os 2.5, PCM cru (que ganha o cabeçalho aqui)."""
        if audio[:4] == b"RIFF" and audio[8:12] == b"WAVE":
            return audio
        return cls._pcm_to_wav(audio)

    def _text_to_ssml(self, text: str) -> str:
        """
        Converte texto em SSML para melhor controle de pausas e ritmo.
        Substitui marcadores de pausa por tags SSML precisas.

        ⭐ Tempos aumentados para evitar aceleração do Gemini TTS:
        - Pausas longas: 1000ms (era 800ms)
        - Pausas médias: 700ms (era 500ms)
        - Reticências: 500ms (era 400ms)
        """
        # Escapar caracteres XML especiais
        text = saxutils.escape(text)

        # Pausas longas (parágrafos) -> 1000ms (aumentado de 800ms)
        text = text.replace("\\n\\n\\n", '<break time="1000ms"/>')
        text = text.replace("\n\n\n", '<break time="1000ms"/>')

        # Pausas médias (entre sentenças) -> 700ms (aumentado de 500ms)
        text = text.replace("\\n\\n", '<break time="700ms"/>')
        text = text.replace("\n\n", '<break time="700ms"/>')

        # Reticências -> 500ms (aumentado de 400ms)
        text = text.replace("...", '<break time="500ms"/>')
        text = text.replace("…", '<break time="500ms"/>')

        # Quebras de linha simples -> 300ms (aumentado de 200ms)
        text = text.replace("\\n", '<break time="300ms"/>')
        text = text.replace("\n", '<break time="300ms"/>')

        # Wrap em tags SSML com prosódia
        prosody = f'<prosody rate="{self.speaking_rate}">'
        return f"<speak>{prosody}{text}</prosody></speak>"

    async def synth_chunk(self, text: str, voice: str, out: str) -> bool:
        """
        Sintetiza um chunk de texto para WAV (PCM 24000Hz, mono, 16-bit).
        Usa cache - se já existir, não chama a API.
        Rotaciona modelos automaticamente em caso de erro de API.
        """
        text_input = self._text_to_ssml(text) if self.enable_ssml else text
        motor_cache = MOTOR_CACHE_GEMINI + ("-ssml" if self.enable_ssml else "")
        if copy_cache_to(CACHE, text_input, voice, motor_cache, out):
            return True

        modelos = modelos_a_tentar(self._models)
        model_idx = 0
        chaves_recusadas = set()
        for attempt in range(10):
            model = modelos[model_idx % len(modelos)]
            key = await self.km.current()
            if not key:
                return False

            # A chave vai no cabeçalho (não na URL): endereço com chave pode acabar em registros de erro.
            url = f"{self.API}/{model}:generateContent"
            cabecalhos = {"x-goog-api-key": key}
            body = corpo_do_pedido(model, text_input, voice)
            try:
                async with self._sess.post(url, json=body, headers=cabecalhos) as resp:
                    if resp.status == 200:
                        data = await resp.json()
                        parts = (
                            (data.get("candidates") or [{}])[0]
                                .get("content", {})
                                .get("parts", [])
                        )
                        b64 = (parts[0].get("inlineData", {}).get("data", "")) if parts else ""
                        if not b64:
                            logger.warning(f"Gemini: resposta sem áudio (tentativa {attempt+1})")
                            model_idx += 1
                            logger.warning(f"Tentando modelo: {modelos[model_idx % len(modelos)]}")
                            continue
                        wav = self._audio_para_wav(base64.b64decode(b64))
                        Path(out).write_bytes(wav)
                        CACHE.put(text_input, voice, motor_cache, wav)
                        return True

                    elif resp.status == 429:
                        logger.warning(f"Rate limit Gemini (chave #{self.km._idx+1}), rotacionando chave e modelo...")
                        await self.km.rotate()
                        model_idx += 1
                        delay = min(60, 2 ** attempt)
                        await asyncio.sleep(delay)

                    elif resp.status in (401, 403) or (
                        # Google responde 400 (API_KEY_INVALID) para chave inválida ou mal formada.
                        resp.status == 400 and _chave_invalida_gemini(await resp.text())
                    ):
                        # Chave recusada: tenta as outras chaves; só desiste quando todas foram recusadas.
                        chaves_recusadas.add(self.km._idx)
                        if len(chaves_recusadas) >= self.km.count:
                            raise ErroDeChave(
                                f"Gemini: chave recusada (HTTP {resp.status}). "
                                "Verifique a chave Gemini em Configurações."
                            )
                        logger.error(f"Gemini: chave recusada (HTTP {resp.status}), rotacionando chave e modelo...")
                        await self.km.rotate()
                        model_idx += 1
                        await asyncio.sleep(2)

                    elif resp.status in (400, 404):
                        motivo = (await resp.text()).lower()
                        if "model" in motivo and ("not found" in motivo or "not supported for generatecontent" in motivo):
                            _MODELOS_RECUSADOS.add(model)
                        model_idx += 1
                        proximo = modelos[model_idx % len(modelos)]
                        logger.warning(f"HTTP {resp.status} no modelo '{model}', tentando '{proximo}'...")
                        await asyncio.sleep(2)

                    else:
                        logger.warning(f"Gemini HTTP {resp.status} (modelo '{model}'), rotacionando modelo...")
                        model_idx += 1
                        await asyncio.sleep(5)

            except ErroDeChave:
                raise
            except aiohttp.ClientError as e:
                logger.warning(f"Gemini rede: {e}, aguardando 5s...")
                await asyncio.sleep(5)
            except Exception as e:
                logger.warning(f"Gemini tentativa {attempt+1}: {type(e).__name__}: {e}")
                await asyncio.sleep(2)

        return False

    async def process(
        self,
        chunks: List[str],
        voice: str,
        temp_dir: str,
        progress_callback=None,
    ) -> tuple[List[str], int]:
        """
        Processa todos os chunks sequencialmente.

        Args:
            chunks: lista de textos
            voice: ID da voz Gemini
            temp_dir: diretório para arquivos temporários
            progress_callback: async callable(concluidos, total) opcional

        Returns:
            (lista de arquivos gerados com sucesso, no de falhas)
        """
        total   = len(chunks)
        falhas  = 0
        arquivos_ok: List[str] = []

        for i, chunk in enumerate(chunks):
            out = os.path.join(temp_dir, f"gemini_chunk_{i:04d}.wav")

            ok = await self.synth_chunk(chunk, voice, out)
            if ok:
                arquivos_ok.append(out)
            else:
                logger.warning(f"Gemini chunk {i+1}/{total} falhou, re-tentando em 60s...")
                await asyncio.sleep(60)
                ok = await self.synth_chunk(chunk, voice, out)
                if ok:
                    arquivos_ok.append(out)
                else:
                    falhas += 1

            if progress_callback:
                try:
                    await progress_callback(i + 1, total)
                except Exception:
                    pass

        return arquivos_ok, falhas
