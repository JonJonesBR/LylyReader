import asyncio
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))
sys.path.insert(0, str(Path(__file__).parent))

try:
    import audiobook_android as aa
    import audio_cache
    import config_android as cfg
    import core_processor_android as cpa
    import tts
    from fabricas_audio import mp3_falso
except ImportError:  # dependências de conversão ausentes no ambiente local
    aa = None


# Frase que só existe num bloco do livro (o título do capítulo não vai para a síntese): o falso Edge
# derruba esse bloco enquanto "falhar" estiver ligado.
_MARCADOR_BLOCO_RUIM = "Bloco exclusivo de teste"

_LIVRO_TXT = (
    "Capítulo 1 — O Começo\n\n"
    + ("Era uma vez um teste automatizado de conversão em audiobook. " * 45)
    + "\n\nCapítulo 2 — A Continuação\n\n"
    + _MARCADOR_BLOCO_RUIM + ". "
    + ("Depois da divisão em blocos, a síntese em cache e a junção em MP3 fecham o ciclo. " * 35)
    + "\n"
)

_sleep_original = asyncio.sleep


async def _sleep_curto(delay, *args, **kwargs):
    # Zera as esperas de retry (Edge, rodadas e intervalo entre requisições) sem perder o ceder de controle.
    return await _sleep_original(min(delay, 0.01))


@unittest.skipIf(aa is None, "módulos de conversão indisponíveis")
class SemTrechosFaltandoTest(unittest.TestCase):
    def test_bloco_que_falha_nao_monta_audiobook_e_retomada_refaz_so_o_que_falta(self):
        chamadas_edge = []
        estado = {"falhar": True}

        class _CommunicateFalso:
            def __init__(self, texto, voz, rate="+0%", pitch="+0Hz", **_k):
                self.texto = texto
                self.voz = voz
                self.rate = rate
                self.pitch = pitch

            async def stream(self):
                # A conversão consome o stream (com vigia de inatividade), não o save().
                chamadas_edge.append(self.texto)
                if estado["falhar"] and _MARCADOR_BLOCO_RUIM in self.texto:
                    raise RuntimeError("falha simulada do Edge")
                yield {"type": "audio", "data": mp3_falso(3000, semente=len(chamadas_edge))}

        with tempfile.TemporaryDirectory() as tmp:
            files_dir = os.path.join(tmp, "files")
            cache_dir = os.path.join(tmp, "cache")
            os.makedirs(files_dir, exist_ok=True)
            os.makedirs(cache_dir, exist_ok=True)

            livro_path = os.path.join(tmp, "livro_teste.txt")
            saida_mp3 = os.path.join(tmp, "livro_teste.mp3")
            with open(livro_path, "w", encoding="utf-8") as f:
                f.write(_LIVRO_TXT)

            argumentos = dict(
                caminho_arquivo=livro_path,
                voz="pt-BR-ThalitaMultilingualNeural",
                velocidade="+0%",
                tom="+0Hz",
                estilo="padrao",
                saida_mp3=saida_mp3,
                titulo_etiqueta="Livro Teste",
                autor_etiqueta="Autora Teste",
                album_etiqueta="Coleção Teste",
            )

            estado_anterior = (
                tempfile.tempdir,
                cfg.FILES_DIR,
                cfg.CACHE_DIR,
                cfg.BASE_DIR,
                cfg.TEMP_DIR,
                cfg.CONFIG_FILE,
                cfg.HISTORICO_FILE,
                cfg.TEXTO_PRONTO,
                cfg.SEMAFORO_TTS,
                audio_cache.CACHE.DIR,
                cpa.TEMP_DIR,
            )
            try:
                aa.init(files_dir, cache_dir)
                aa.set_motor("auto")

                with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateFalso), \
                        mock.patch.object(asyncio, "sleep", _sleep_curto), \
                        mock.patch.object(cpa, "TEMP_DIR", cfg.TEMP_DIR), \
                        mock.patch.object(cpa, "obter_capa", lambda *_a, **_k: None):
                    # (a) Um bloco falha sempre: a conversão aborta e nada é montado.
                    res1 = aa.processar_arquivo_sync(**argumentos)

                    self.assertFalse(res1.get("ok"), f"a conversão com bloco falho não deveria dar ok: {res1}")
                    self.assertIn("blocos não puderam ser convertidos", res1.get("erro", ""))
                    self.assertFalse(os.path.exists(saida_mp3), "nenhum MP3 final pode ser criado com bloco faltando")
                    self.assertTrue(res1.get("job"), "o erro precisa devolver o job para a retomada")

                    chamadas_apos_primeira = len(chamadas_edge)
                    self.assertTrue(
                        any(_MARCADOR_BLOCO_RUIM in t for t in chamadas_edge),
                        "o bloco que falha deveria ter sido tentado",
                    )

                    # (b) O Edge volta a funcionar: a 2ª conversão retoma e refaz só o bloco que faltava.
                    estado["falhar"] = False
                    res2 = aa.processar_arquivo_sync(**argumentos)

                    self.assertTrue(res2.get("ok"), f"a retomada deveria terminar: {res2}")
                    self.assertTrue(os.path.isfile(saida_mp3))
                    self.assertGreater(os.path.getsize(saida_mp3), 0)

                    novas_chamadas = chamadas_edge[chamadas_apos_primeira:]
                    self.assertEqual(
                        1,
                        len(novas_chamadas),
                        f"a retomada deveria chamar o Edge só para o bloco faltante: {len(novas_chamadas)} chamadas",
                    )
                    self.assertIn(_MARCADOR_BLOCO_RUIM, novas_chamadas[0])
            finally:
                (
                    tempfile.tempdir,
                    cfg.FILES_DIR,
                    cfg.CACHE_DIR,
                    cfg.BASE_DIR,
                    cfg.TEMP_DIR,
                    cfg.CONFIG_FILE,
                    cfg.HISTORICO_FILE,
                    cfg.TEXTO_PRONTO,
                    cfg.SEMAFORO_TTS,
                    audio_cache.CACHE.DIR,
                    cpa.TEMP_DIR,
                ) = estado_anterior


def _wav_pcm(amostras: bytes, sample_rate: int = 24000, channels: int = 1, bits: int = 16) -> bytes:
    import struct
    byte_rate = sample_rate * channels * bits // 8
    block_align = channels * bits // 8
    fmt = struct.pack("<IHHIIHH", 16, 1, channels, sample_rate, byte_rate, block_align, bits)
    return b"RIFF" + struct.pack("<I", 36 + len(amostras)) + b"WAVEfmt " + fmt + b"data" + struct.pack("<I", len(amostras)) + amostras


@unittest.skipIf(aa is None, "módulos de conversão indisponíveis")
class JuncaoEstritaTest(unittest.TestCase):
    def test_chunks_falhos_trata_oserror_de_stat_como_ausencia(self):
        with tempfile.TemporaryDirectory() as tmp:
            a = os.path.join(tmp, "a.mp3")
            b = os.path.join(tmp, "b.mp3")
            Path(a).write_bytes(mp3_falso(700, semente=1))
            Path(b).write_bytes(mp3_falso(700, semente=2))
            getsize_real = os.path.getsize

            def _getsize_com_erro(caminho):
                if caminho == b:
                    raise OSError("EIO simulado")
                return getsize_real(caminho)

            with mock.patch.object(cpa.os.path, "getsize", side_effect=_getsize_com_erro):
                self.assertEqual([1], cpa._chunks_falhos(2, {0, 1}, [a, b]))

    def test_juncao_estrita_rejeita_ausente_vazio_mistura_e_pcm_incompativel(self):
        with tempfile.TemporaryDirectory() as tmp:
            wav_a = os.path.join(tmp, "a.wav")
            wav_b = os.path.join(tmp, "b.wav")
            wav_c = os.path.join(tmp, "c.wav")
            wav_44k = os.path.join(tmp, "d44.wav")
            mp3_a = os.path.join(tmp, "a.mp3")
            mp3_b = os.path.join(tmp, "b.mp3")
            vazio = os.path.join(tmp, "vazio.mp3")
            trunc = os.path.join(tmp, "trunc.wav")
            saida = os.path.join(tmp, "out.mp3")

            amostras_a = b"\x01\x02" * 400
            amostras_b = b"\x03\x04" * 400
            amostras_c = b"\x05\x06" * 400
            Path(wav_a).write_bytes(_wav_pcm(amostras_a, 24000))
            Path(wav_b).write_bytes(_wav_pcm(amostras_b, 24000))
            Path(wav_c).write_bytes(_wav_pcm(amostras_c, 24000))
            Path(wav_44k).write_bytes(_wav_pcm(amostras_a, 44100))
            Path(mp3_a).write_bytes(mp3_falso(700, semente=10))
            Path(mp3_b).write_bytes(mp3_falso(700, semente=20))
            Path(vazio).write_bytes(b"")
            # WAV cujo chunk 'data' promete mais bytes do que existem no arquivo.
            dados_trunc = _wav_pcm(amostras_a, 24000)[:-100]
            Path(trunc).write_bytes(dados_trunc)

            self.assertFalse(tts._concatenar_mp3_puro([mp3_a, os.path.join(tmp, "nao_existe.mp3")], saida, estrito=True))
            self.assertFalse(tts._concatenar_mp3_puro([mp3_a, vazio], saida, estrito=True))
            self.assertFalse(tts._concatenar_mp3_puro([wav_a, mp3_a], saida, estrito=True))
            self.assertFalse(tts._concatenar_mp3_puro([mp3_a, wav_a], saida, estrito=True))
            self.assertFalse(tts._concatenar_mp3_puro([wav_a, trunc], saida, estrito=True))
            self.assertFalse(tts._concatenar_wav_puro([wav_a, wav_44k], saida, estrito=True))
            self.assertFalse(tts._concatenar_wav_puro([wav_a, trunc], saida, estrito=True))

            # Caminho feliz: ordem A/B/C preservada com amostras distintas.
            self.assertTrue(tts._concatenar_wav_puro([wav_a, wav_b, wav_c], saida, estrito=True))
            conteudo = Path(saida).read_bytes()
            self.assertEqual(amostras_a + amostras_b + amostras_c, conteudo[44:])

            # WAV com sentinela 0xFFFFFFFF no chunk 'data' deve ser aceito usando os bytes disponíveis.
            import struct
            wav_sentinela = os.path.join(tmp, "sentinela.wav")
            cab_sentinela = bytearray(_wav_pcm(amostras_a, 24000))
            cab_sentinela[40:44] = struct.pack("<I", 0xFFFFFFFF)
            Path(wav_sentinela).write_bytes(bytes(cab_sentinela))
            self.assertTrue(tts._concatenar_wav_puro([wav_sentinela, wav_b], saida, estrito=True))
            self.assertEqual(amostras_a + amostras_b, Path(saida).read_bytes()[44:])

            # MP3 apenas com ID3 (sem frames de áudio) deve falhar no modo estrito.
            so_id3 = os.path.join(tmp, "so_id3.mp3")
            Path(so_id3).write_bytes(b"ID3\x03\x00\x00\x00\x00\x00\x0a" + b"\x00" * 10)
            self.assertFalse(tts._concatenar_mp3_puro([mp3_a, so_id3], saida, estrito=True))

            # Ordem A/B/C para MP3 com FFmpeg indisponível.
            mp3_c = os.path.join(tmp, "c.mp3")
            Path(mp3_c).write_bytes(mp3_falso(700, semente=30))
            with mock.patch.object(tts, "executar_ffmpeg", side_effect=FileNotFoundError("sem ffmpeg")):
                self.assertTrue(asyncio.run(tts._concatenar_lista([mp3_a, mp3_b, mp3_c], saida, estrito=True)))
            self.assertGreater(os.path.getsize(saida), 1500)

    def test_juncao_preserva_primeiro_id3_e_remove_padding_dos_demais(self):
        cabecalho = b"ID3\x03\x00\x00\x00\x00\x00\x0a" + bytes(10)
        parte_a = b"\xff\xfb" + b"A" * 800
        parte_b = b"\xff\xfb" + b"B" * (tts._COPIA_BUFFER_BYTES + 45)
        with tempfile.TemporaryDirectory() as tmp:
            a, b, saida = (os.path.join(tmp, nome) for nome in ("a", "b", "saida"))
            Path(a).write_bytes(cabecalho + parte_a)
            Path(b).write_bytes(cabecalho + bytes(143) + parte_b)
            for estrito in (True, False):
                self.assertTrue(tts._concatenar_mp3_puro([a, b], saida, estrito=estrito))
                self.assertEqual(cabecalho + parte_a + parte_b, Path(saida).read_bytes())

    def test_bloco_removido_antes_da_juncao_aborta_sem_montar(self):
        with tempfile.TemporaryDirectory() as tmp:
            files_dir = os.path.join(tmp, "files")
            cache_dir = os.path.join(tmp, "cache")
            os.makedirs(files_dir, exist_ok=True)
            os.makedirs(cache_dir, exist_ok=True)
            livro_path = os.path.join(tmp, "livro_3.txt")
            saida_mp3 = os.path.join(tmp, "livro_3.mp3")
            # Três capítulos distintos garantem ao menos 3 blocos.
            with open(livro_path, "w", encoding="utf-8") as f:
                f.write(
                    "Capítulo 1 — Um\n\n"
                    + ("Primeiro bloco de texto para gerar audio. " * 45)
                    + "\n\nCapítulo 2 — Dois\n\n"
                    + ("Segundo bloco de texto para gerar audio. " * 45)
                    + "\n\nCapítulo 3 — Três\n\n"
                    + ("Terceiro bloco de texto para gerar audio. " * 45)
                )

            class _CommunicateOk:
                def __init__(self, texto, voz, rate="+0%", pitch="+0Hz", **_k):
                    self.texto = texto

                async def stream(self):
                    yield {"type": "audio", "data": mp3_falso(3000, semente=hash(self.texto) & 0xFF)}

            estado_anterior = (
                tempfile.tempdir, cfg.FILES_DIR, cfg.CACHE_DIR, cfg.BASE_DIR,
                cfg.TEMP_DIR, cfg.CONFIG_FILE, cfg.HISTORICO_FILE, cfg.TEXTO_PRONTO,
                cfg.SEMAFORO_TTS, audio_cache.CACHE.DIR, cpa.TEMP_DIR,
            )
            try:
                aa.init(files_dir, cache_dir)
                aa.set_motor("auto")
                reg_real = cpa._registrar_velocidade

                def _registrar_e_remover(*args, **kwargs):
                    # Executa exatamente após _aguardar_lotes e antes da revalidação pré-junção:
                    # remove o segundo arquivo part_*.mp3 do job atual.
                    for root, _dirs, files in os.walk(cfg.TEMP_DIR):
                        partes = sorted(f for f in files if f.startswith("part_") and f.endswith(".mp3"))
                        if len(partes) >= 2:
                            os.remove(os.path.join(root, partes[1]))
                            break
                    return reg_real(*args, **kwargs)

                with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateOk), \
                        mock.patch.object(asyncio, "sleep", _sleep_curto), \
                        mock.patch.object(cpa, "TEMP_DIR", cfg.TEMP_DIR), \
                        mock.patch.object(cpa, "obter_capa", lambda *_a, **_k: None), \
                        mock.patch.object(cpa.shutil, "which", return_value=None), \
                        mock.patch.object(cpa, "_registrar_velocidade", side_effect=_registrar_e_remover):
                    res = aa.processar_arquivo_sync(
                        caminho_arquivo=livro_path,
                        voz="pt-BR-ThalitaMultilingualNeural",
                        velocidade="+0%",
                        tom="+0Hz",
                        estilo="padrao",
                        saida_mp3=saida_mp3,
                        titulo_etiqueta="Livro 3",
                        autor_etiqueta="Autor",
                        album_etiqueta="Album",
                    )
                self.assertFalse(res.get("ok"), f"não deveria montar sem o bloco 2: {res}")
                self.assertIn("ausentes ou inválidos", res.get("erro", ""))
                self.assertTrue(res.get("job"))
                self.assertFalse(os.path.exists(saida_mp3))
            finally:
                (
                    tempfile.tempdir, cfg.FILES_DIR, cfg.CACHE_DIR, cfg.BASE_DIR,
                    cfg.TEMP_DIR, cfg.CONFIG_FILE, cfg.HISTORICO_FILE, cfg.TEXTO_PRONTO,
                    cfg.SEMAFORO_TTS, audio_cache.CACHE.DIR, cpa.TEMP_DIR,
                ) = estado_anterior

    def test_mistura_wav_mp3_sem_ffmpeg_aborta_sem_descartar_parte(self):
        with tempfile.TemporaryDirectory() as tmp:
            files_dir = os.path.join(tmp, "files")
            cache_dir = os.path.join(tmp, "cache")
            os.makedirs(files_dir, exist_ok=True)
            os.makedirs(cache_dir, exist_ok=True)
            livro_path = os.path.join(tmp, "livro_misto.txt")
            saida_mp3 = os.path.join(tmp, "livro_misto.mp3")
            with open(livro_path, "w", encoding="utf-8") as f:
                f.write(_LIVRO_TXT)

            contador = {"n": 0}

            class _CommunicateMisto:
                def __init__(self, texto, voz, rate="+0%", pitch="+0Hz", **_k):
                    self.texto = texto

                async def stream(self):
                    contador["n"] += 1
                    if contador["n"] == 1:
                        yield {"type": "audio", "data": _wav_pcm(b"\x11\x22" * 600, 24000)}
                    else:
                        yield {"type": "audio", "data": mp3_falso(3000, semente=contador["n"])}

            estado_anterior = (
                tempfile.tempdir, cfg.FILES_DIR, cfg.CACHE_DIR, cfg.BASE_DIR,
                cfg.TEMP_DIR, cfg.CONFIG_FILE, cfg.HISTORICO_FILE, cfg.TEXTO_PRONTO,
                cfg.SEMAFORO_TTS, audio_cache.CACHE.DIR, cpa.TEMP_DIR,
            )
            try:
                aa.init(files_dir, cache_dir)
                aa.set_motor("auto")
                with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateMisto), \
                        mock.patch.object(asyncio, "sleep", _sleep_curto), \
                        mock.patch.object(cpa, "TEMP_DIR", cfg.TEMP_DIR), \
                        mock.patch.object(cpa, "obter_capa", lambda *_a, **_k: None), \
                        mock.patch.object(cpa.shutil, "which", return_value=None):
                    res = aa.processar_arquivo_sync(
                        caminho_arquivo=livro_path,
                        voz="pt-BR-ThalitaMultilingualNeural",
                        velocidade="+0%",
                        tom="+0Hz",
                        estilo="padrao",
                        saida_mp3=saida_mp3,
                        titulo_etiqueta="Livro Misto",
                        autor_etiqueta="Autor",
                        album_etiqueta="Album",
                    )
                self.assertFalse(res.get("ok"), f"mistura WAV/MP3 sem FFmpeg deveria falhar: {res}")
                self.assertIn("incompatíveis", res.get("erro", ""))
                self.assertTrue(res.get("job"))
                self.assertFalse(os.path.exists(saida_mp3))
            finally:
                (
                    tempfile.tempdir, cfg.FILES_DIR, cfg.CACHE_DIR, cfg.BASE_DIR,
                    cfg.TEMP_DIR, cfg.CONFIG_FILE, cfg.HISTORICO_FILE, cfg.TEXTO_PRONTO,
                    cfg.SEMAFORO_TTS, audio_cache.CACHE.DIR, cpa.TEMP_DIR,
                ) = estado_anterior

    def test_manifesto_lote_sem_versao_e_rejeitado(self):
        import json
        with tempfile.TemporaryDirectory() as tmp:
            estado_anterior = cpa.TEMP_DIR
            try:
                cpa.TEMP_DIR = tmp
                jh = "job_teste_manifesto"
                os.makedirs(cpa._job_dir(jh), exist_ok=True)
                arq = os.path.join(cpa._job_dir(jh), "part_0000.mp3")
                Path(arq).write_bytes(mp3_falso(700, semente=1))
                Path(cpa._caminho_lote(jh, 0)).write_bytes(mp3_falso(700, semente=2))
                Path(cpa._caminho_manifesto_lote(jh, 0)).write_text(json.dumps({
                    "arquivos": [os.path.basename(arq)],
                    "assinatura": cpa._assinatura_arquivos([arq]),
                    "pausas": None,
                }), encoding="utf-8")
                self.assertFalse(cpa._lote_valido(jh, 0, [arq], None))
            finally:
                cpa.TEMP_DIR = estado_anterior


if __name__ == "__main__":
    unittest.main()
