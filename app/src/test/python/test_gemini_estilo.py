import asyncio
import base64
import struct
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

try:
    import gemini_tts
except ImportError:  # dependências de conversão ausentes no ambiente de teste
    gemini_tts = None


@unittest.skipIf(gemini_tts is None, "dependências do Gemini ausentes")
class GeminiEstiloTest(unittest.TestCase):
    def test_modelos_3x_levam_estilo_e_voz_no_formato_novo(self):
        corpo = gemini_tts.corpo_do_pedido("gemini-3.8-flash-tts", "— Não acredito! — gritou ela.", "Kore")
        parte = corpo["contents"][0]["parts"][0]
        self.assertEqual("— Não acredito! — gritou ela.", parte["text"])
        self.assertIn("emotion", parte["speech_metadata"]["style"])
        self.assertIn("Brazilian Portuguese", parte["speech_metadata"]["style"])
        self.assertEqual({"voice": "Kore"}, corpo["generationConfig"]["speechConfig"]["voiceConfig"])
        self.assertEqual(["AUDIO"], corpo["generationConfig"]["responseModalities"])

    def test_texto_sem_letras_do_portugues_nao_pede_sotaque(self):
        estilo = gemini_tts.estilo_para("She smiled and said hello.")
        self.assertNotIn("Portuguese", estilo)

    def test_modelos_2_5_mantem_o_formato_antigo_sem_estilo(self):
        corpo = gemini_tts.corpo_do_pedido("gemini-2.5-flash-preview-tts", "Olá, mundo.", "Kore")
        parte = corpo["contents"][0]["parts"][0]
        self.assertEqual({"text": "Olá, mundo."}, parte)
        voz = corpo["generationConfig"]["speechConfig"]["voiceConfig"]
        self.assertEqual({"prebuiltVoiceConfig": {"voiceName": "Kore"}}, voz)

    def test_3_8_vem_primeiro_e_2_5_fica_de_reserva(self):
        import config_android
        modelos = config_android.MODELOS_GEMINI
        self.assertTrue(modelos[0].startswith("gemini-3.8"))
        self.assertIn("gemini-2.5-flash-preview-tts", modelos)

    def test_wav_completo_passa_como_veio_e_pcm_ganha_cabecalho(self):
        pcm = struct.pack("<4h", 0, 1000, -1000, 0)
        wav = gemini_tts.GeminiTTSClient._pcm_to_wav(pcm)
        self.assertEqual(wav, gemini_tts.GeminiTTSClient._audio_para_wav(wav))
        convertido = gemini_tts.GeminiTTSClient._audio_para_wav(pcm)
        self.assertEqual(b"RIFF", convertido[:4])
        self.assertEqual(pcm, convertido[-len(pcm):])

    def test_resposta_com_wav_do_3_8_vira_o_arquivo_sem_cabecalho_duplo(self):
        pcm = struct.pack("<4h", 0, 1000, -1000, 0)
        wav = gemini_tts.GeminiTTSClient._pcm_to_wav(pcm)
        decodificado = base64.b64decode(base64.b64encode(wav))
        saida = gemini_tts.GeminiTTSClient._audio_para_wav(decodificado)
        self.assertEqual(1, saida.count(b"RIFF"))


class _Resp:
    def __init__(self, status, dados=None):
        self.status = status
        self._dados = dados or {}

    async def text(self):
        return "model not found"

    async def json(self):
        return self._dados

    async def __aenter__(self):
        return self

    async def __aexit__(self, *_):
        return False


class _Sess:
    def __init__(self):
        self.urls = []

    def post(self, url, json=None, headers=None):
        self.urls.append(url)
        if "gemini-3.8" in url:
            return _Resp(404)
        pcm = b"\x00\x00" * 240
        dados = {"candidates": [{"content": {"parts": [{"inlineData": {"data": base64.b64encode(pcm).decode()}}]}}]}
        return _Resp(200, dados)


@unittest.skipIf(gemini_tts is None, "dependências do Gemini ausentes")
class GeminiModeloRecusadoTest(unittest.TestCase):
    def setUp(self):
        gemini_tts._MODELOS_RECUSADOS.clear()
        self.addCleanup(gemini_tts._MODELOS_RECUSADOS.clear)
        cache = mock.MagicMock()
        cache.get.return_value = None
        patcher = mock.patch.object(gemini_tts, "CACHE", cache)
        patcher.start()
        self.addCleanup(patcher.stop)

    def test_modelo_que_recusou_nao_e_tentado_de_novo_no_proximo_trecho(self):
        modelos = ["gemini-3.8-flash-tts", "gemini-2.5-flash-preview-tts"]
        sess = _Sess()

        async def _sem_espera(*_):
            return None

        async def sintetizar(saida):
            client = gemini_tts.GeminiTTSClient(gemini_tts.KeyManager(["AAA"]), modelos, enable_ssml=False)
            client._sess = sess
            return await client.synth_chunk("Olá.", "Kore", saida)

        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.object(gemini_tts.asyncio, "sleep", new=_sem_espera):
            self.assertTrue(asyncio.run(sintetizar(str(Path(tmp) / "a.wav"))))
            self.assertEqual(2, len(sess.urls))
            self.assertTrue(asyncio.run(sintetizar(str(Path(tmp) / "b.wav"))))
        # O segundo trecho foi direto ao 2.5.
        self.assertEqual(3, len(sess.urls))
        self.assertIn("gemini-2.5", sess.urls[-1])

    def test_pedido_invalido_e_resposta_vazia_nao_bloqueiam_modelo(self):
        invalido = _Resp(400)
        invalido.text = mock.AsyncMock(return_value="invalid argument")
        sess = _Sess()
        ok = sess.post("ok")
        sess.post = mock.Mock(side_effect=[invalido, _Resp(200, {"candidates": []}), ok])
        client = gemini_tts.GeminiTTSClient(gemini_tts.KeyManager(["AAA"]), ["a", "b"])
        client._sess = sess
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(gemini_tts.asyncio, "sleep") as pausa:
            self.assertTrue(asyncio.run(client.synth_chunk("Olá", "Kore", str(Path(tmp) / "a.wav"))))
        pausa.assert_awaited_once()
        self.assertFalse(gemini_tts._MODELOS_RECUSADOS)

    def test_cache_separa_velocidades_e_modo_sem_ssml(self):
        gemini_tts.CACHE.get.return_value = b"audio"
        with tempfile.TemporaryDirectory() as tmp:
            for taxa, ssml in [(1.0, True), (1.2, True), (1.0, False)]:
                client = gemini_tts.GeminiTTSClient(
                    gemini_tts.KeyManager(["AAA"]), ["a"], speaking_rate=taxa, enable_ssml=ssml
                )
                asyncio.run(client.synth_chunk("Olá", "Kore", str(Path(tmp) / "a.wav")))
        self.assertEqual(3, len({chamada.args for chamada in gemini_tts.CACHE.get.call_args_list}))

    def test_se_todos_recusaram_tenta_a_lista_inteira(self):
        gemini_tts._MODELOS_RECUSADOS.update({"a", "b"})
        self.assertEqual(["a", "b"], gemini_tts.modelos_a_tentar(["a", "b"]))
        gemini_tts._MODELOS_RECUSADOS.discard("b")
        self.assertEqual(["b"], gemini_tts.modelos_a_tentar(["a", "b"]))


if __name__ == "__main__":
    unittest.main()
