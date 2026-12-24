import asyncio
import sys
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import core_processor_android
import tts
from text_normalizer import (
    com_idioma_do_livro, definir_idioma_do_livro, idioma_do_livro, normalizar,
)
from utils import idioma_do_texto


TEXTO_PT = (
    "O livro conta a história de uma família que vive na cidade e que tem muitos filhos, "
    "mas não tem dinheiro para a casa nova. "
) * 5

CABECALHO_EN = (
    "The Project Gutenberg eBook of this book. The terms of use are in the text, and you may "
    "use it for free, but the license is the one of the project. "
) * 30

CORPO_ES = (
    "El hombre de la casa era muy pobre, pero su mujer tenía los hijos en la ciudad y los cuidaba "
    "con amor. Las calles eran largas y el sol quemaba todos los días. "
) * 150

LICENCA_EN = (
    "This eBook is for the use of anyone anywhere at no cost and with almost no restrictions. "
) * 30


class IdiomaDaFalaTest(unittest.TestCase):
    def setUp(self):
        definir_idioma_do_livro(None)

    def tearDown(self):
        definir_idioma_do_livro(None)

    def test_voz_edge_com_idioma_no_nome_ignora_o_livro(self):
        definir_idioma_do_livro("pt-BR")
        self.assertEqual(tts.idioma_da_fala("pt-BR-FranciscaNeural"), "pt")
        self.assertEqual(tts.idioma_da_fala("es-MX-DaliaNeural"), "es")
        self.assertEqual(tts.idioma_da_fala("en-US-AriaNeural"), "en")

    def test_vozes_multilingues_seguem_o_livro(self):
        for voz in ("Kore", "elevenlabs-abc123", "openrouter-coral", "supertonic-f1"):
            with self.subTest(voz=voz):
                definir_idioma_do_livro("pt")
                self.assertEqual(tts.idioma_da_fala(voz), "pt")
                definir_idioma_do_livro("en")
                self.assertEqual(tts.idioma_da_fala(voz), "en")
                definir_idioma_do_livro(None)
                self.assertEqual(tts.idioma_da_fala(voz), "pt")

    def test_edge_multilingual_segue_o_livro_e_cai_no_prefixo(self):
        definir_idioma_do_livro("pt")
        self.assertEqual(tts.idioma_da_fala("en-US-AvaMultilingualNeural"), "pt")
        definir_idioma_do_livro(None)
        self.assertEqual(tts.idioma_da_fala("en-US-AvaMultilingualNeural"), "en")

    def test_vozes_locais_de_idioma_fixo(self):
        definir_idioma_do_livro("pt")
        self.assertEqual(tts.idioma_da_fala("kokoro-em-alex"), "es")
        self.assertEqual(tts.idioma_da_fala("pocket-es-lola"), "es")
        self.assertEqual(tts.idioma_da_fala("pocket-en-alba"), "en")
        self.assertEqual(tts.idioma_da_fala("kokoro-pf-dora"), "pt")
        self.assertEqual(tts.idioma_da_fala("tinyvoca-haple-m"), "pt")
        self.assertEqual(tts.idioma_da_fala("kitten-nano-es-f1"), "es")
        self.assertEqual(tts.idioma_da_fala("kitten-pico-en-f1"), "en")
        self.assertEqual(tts.idioma_da_fala("piper-esmx-claude-high::main"), "es")
        self.assertEqual(tts.idioma_da_fala("piper-enus-ljspeech-medium::main"), "en")
        self.assertEqual(tts.idioma_da_fala("piper-ptbr-razo::main"), "pt")
        self.assertEqual(tts.idioma_da_fala("mms-por::main-pt"), "pt")

    def test_android_com_locale_no_nome(self):
        definir_idioma_do_livro("en")
        self.assertEqual(tts.idioma_da_fala("android::com.google::pt-BR-language"), "pt")
        self.assertEqual(tts.idioma_da_fala("android::com.x::de-DE-x-local"), "en")
        self.assertEqual(tts.idioma_da_fala("android::com.x::voz-sem-locale"), "en")
        definir_idioma_do_livro("es")
        self.assertEqual(tts.idioma_da_fala("android::com.x::voz-sem-locale"), "es")

    def test_definir_idioma_aceita_tag_e_descarta_desconhecido(self):
        definir_idioma_do_livro("pt-BR")
        self.assertEqual(idioma_do_livro(), "pt")
        definir_idioma_do_livro("fr")
        self.assertIsNone(idioma_do_livro())
        definir_idioma_do_livro(None)
        self.assertIsNone(idioma_do_livro())

    def test_contexto_sem_idioma_nao_herda_o_da_guiada(self):
        definir_idioma_do_livro("pt")
        with com_idioma_do_livro("fr"):
            self.assertIsNone(idioma_do_livro())
            self.assertEqual(tts.idioma_da_fala("Kore"), "pt")
        self.assertEqual(idioma_do_livro(), "pt")

    def test_seculo_xix_com_gemini(self):
        definir_idioma_do_livro("pt")
        self.assertEqual(normalizar("século XIX", tts.idioma_da_fala("Kore")), "século dezenove")


class IdiomaDoTextoTest(unittest.TestCase):
    def test_livro_em_espanhol_com_cabecalho_e_licenca_em_ingles(self):
        texto = CABECALHO_EN + CORPO_ES + LICENCA_EN
        self.assertEqual(idioma_do_texto(texto), "es")

    def test_livro_em_portugues_com_licenca_em_ingles(self):
        texto = CABECALHO_EN + TEXTO_PT * 20 + LICENCA_EN
        self.assertEqual(idioma_do_texto(texto), "pt")


    def test_trechos_reais_de_livros(self):
        # Domínio público: Dom Quixote, Lazarillo de Tormes, Dom Casmurro e Orgulho e Preconceito.
        # O espanhol divide muitas palavras com o português (de, que, para, como).
        trechos = {
            "es": (
                "En un lugar de la Mancha, de cuyo nombre no quiero acordarme, no ha mucho tiempo que vivía "
                "un hidalgo de los de lanza en astillero, adarga antigua, rocín flaco y galgo corredor.",
                "Pues sepa Vuestra Merced, ante todas cosas, que a mí llaman Lázaro de Tormes, hijo de Tomé "
                "González y de Antona Pérez, naturales de Tejares, aldea de Salamanca. Mi nacimiento fue "
                "dentro del río Tormes, por la cual causa tomé el sobrenombre.",
                "El niño no sabe o no quiere decir lo que vio en la calle.",
            ),
            "pt": (
                "Uma noite destas, vindo da cidade para o Engenho Novo, encontrei no trem da Central um rapaz "
                "aqui do bairro, que eu conheço de vista e de chapéu. Cumprimentou-me, sentou-se ao pé de mim, "
                "falou da lua e dos ministros, e acabou recitando-me versos.",
                # Curta e com "está", que existe nas duas línguas.
                "O preço que está na capa é de R$ 10,00.",
            ),
            "en": (
                "It is a truth universally acknowledged, that a single man in possession of a good fortune, "
                "must be in want of a wife. However little known the feelings or views of such a man may be on "
                "his first entering a neighbourhood, this truth is so well fixed.",
            ),
        }
        for idioma, textos in trechos.items():
            for texto in textos:
                with self.subTest(idioma=idioma, texto=texto[:30]):
                    self.assertEqual(idioma_do_texto(texto), idioma)


class IdiomaNaConversaoTest(unittest.TestCase):
    def setUp(self):
        definir_idioma_do_livro(None)

    def tearDown(self):
        definir_idioma_do_livro(None)

    def test_idioma_nao_vaza_entre_conversoes(self):
        visto = []

        async def nucleo_com_falha(*args, **kwargs):
            visto.append(idioma_do_livro())
            raise RuntimeError("falha de teste")

        with mock.patch.object(core_processor_android, "_processar_nucleo", nucleo_com_falha):
            with self.assertRaises(RuntimeError):
                asyncio.run(core_processor_android.processar(TEXTO_PT, "Kore"))
        self.assertEqual(visto, ["pt"])
        self.assertIsNone(idioma_do_livro())


if __name__ == "__main__":
    unittest.main()
