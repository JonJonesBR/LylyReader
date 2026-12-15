import base64
import struct
import sys
import unittest
from pathlib import Path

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


if __name__ == "__main__":
    unittest.main()
