import asyncio
import json
import os
import sys
import tempfile
import unittest
import zipfile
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
    from mutagen.id3 import ID3
    from fabricas_audio import mp3_falso
except ImportError:  # dependências de conversão ausentes no ambiente local
    aa = None


_LIVRO_TXT = (
    "Capítulo 1 — O Começo\n\n"
    + ("Era uma vez um teste automatizado de conversão em audiobook. " * 45)
    + "\n\nCapítulo 2 — A Continuação\n\n"
    + ("Depois da divisão em blocos, a síntese em cache e a junção em MP3 fecham o ciclo. " * 35)
    + "\n"
)


@unittest.skipIf(aa is None, "módulos de conversão indisponíveis")
class ConversaoPontaAPontaTest(unittest.TestCase):
    def test_fluxo_completo_txt_com_edge_mock_e_cache(self):
        chamadas_edge = []

        class _CommunicateFalso:
            def __init__(self, texto, voz, rate="+0%", pitch="+0Hz", **_k):
                self.texto = texto
                self.voz = voz
                self.rate = rate
                self.pitch = pitch

            async def stream(self):
                # A conversão consome o stream (com vigia de inatividade), não o save().
                chamadas_edge.append((self.texto, self.voz, self.rate, self.pitch))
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

            progressos = []

            def on_progress(pct, msg):
                progressos.append((pct, msg))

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
                # Garante motor auto/edge
                aa.set_motor("auto")

                with mock.patch.object(tts.edge_tts, "Communicate", _CommunicateFalso), \
                        mock.patch.object(cpa, "TEMP_DIR", cfg.TEMP_DIR), \
                        mock.patch.object(cpa, "_inicios_dos_chunks", wraps=cpa._inicios_dos_chunks) as linha_do_tempo, \
                        mock.patch.object(cpa, "obter_capa", lambda *_a, **_k: None):
                    res1 = aa.processar_arquivo_sync(
                        caminho_arquivo=livro_path,
                        voz="pt-BR-ThalitaMultilingualNeural",
                        velocidade="+0%",
                        tom="+0Hz",
                        estilo="padrao",
                        saida_mp3=saida_mp3,
                        progress_callback=on_progress,
                        titulo_etiqueta="Livro Teste",
                        autor_etiqueta="Autora Teste",
                        album_etiqueta="Coleção Teste",
                    )

                    self.assertTrue(res1.get("ok"), f"1ª conversão falhou: {res1}")
                    self.assertTrue(os.path.isfile(saida_mp3))
                    self.assertGreater(os.path.getsize(saida_mp3), 0)
                    self.assertGreaterEqual(len(res1.get("capitulos", [])), 2)

                    trechos = json.loads(res1.get("trechos_json", "[]"))
                    self.assertGreaterEqual(len(trechos), 1)
                    linha_do_tempo.assert_called_once()
                    self.assertGreaterEqual(len(chamadas_edge), 1)
                    self.assertTrue(all(v == "pt-BR-ThalitaMultilingualNeural" for _, v, _, _ in chamadas_edge))
                    self.assertTrue(any(pct == 100 for pct, _ in progressos))

                    tags = ID3(saida_mp3)
                    self.assertEqual(["Livro Teste"], list(tags["TIT2"].text))
                    self.assertEqual(["Autora Teste"], list(tags["TPE1"].text))
                    self.assertEqual(["Coleção Teste"], list(tags["TALB"].text))
                    self.assertGreaterEqual(len(tags.getall("CHAP")), 2)

                    chamadas_apos_primeira = len(chamadas_edge)

                    # 2ª conversão do mesmo livro/voz: deve reutilizar o cache sem chamar o Edge TTS
                    os.remove(saida_mp3)
                    res2 = aa.processar_arquivo_sync(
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

                    self.assertTrue(res2.get("ok"), f"2ª conversão falhou: {res2}")
                    self.assertTrue(os.path.isfile(saida_mp3))
                    self.assertEqual(
                        chamadas_apos_primeira,
                        len(chamadas_edge),
                        "2ª conversão deveria usar o cache sem novas chamadas ao Edge TTS",
                    )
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


def _docx_com_capitulos(caminho):
    """DOCX com 3 capítulos (título em Heading1) e corpo longo o bastante para vários blocos."""
    namespace = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    xml = []
    for k in (1, 2, 3):
        xml.append(f'<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Capitulo {k}</w:t></w:r></w:p>')
        for j in range(12):
            frase = f"Parágrafo {j} do capítulo {k}. " + ("Texto corrido para encher o parágrafo. " * 8)
            xml.append(f"<w:p><w:r><w:t>{frase}</w:t></w:r></w:p>")
    documento = f'<w:document xmlns:w="{namespace}"><w:body>{"".join(xml)}</w:body></w:document>'
    with zipfile.ZipFile(caminho, "w") as zf:
        zf.writestr("[Content_Types].xml", "<Types/>")
        zf.writestr("word/document.xml", documento)


@unittest.skipIf(aa is None, "módulos de conversão indisponíveis")
class CapitulosNoAudiobookTest(unittest.TestCase):
    def test_texto_narrado_igual_ao_de_antes(self):
        with tempfile.TemporaryDirectory() as tmp:
            caminho = os.path.join(tmp, "livro.docx")
            _docx_com_capitulos(caminho)
            esperado = cpa.remover_secao_notas_final(cpa.extrair_texto_limpo(caminho, ".docx"))
            capturado = {}

            async def processar_falso(**kwargs):
                capturado.update(kwargs)
                return {"ok": True}

            with mock.patch.object(cpa, "processar", processar_falso), \
                    mock.patch.object(aa, "_paragrafos_docx", wraps=aa._paragrafos_docx) as ler:
                asyncio.run(cpa.processar_arquivo(caminho_arquivo=caminho, voz="voz"))
            ler.assert_called_once_with(caminho)

        self.assertEqual(esperado, capturado["texto"])
        self.assertIsNotNone(capturado["capitulos_info"])
        self.assertEqual(3, len(capturado["capitulos_info"]))

    def test_retomada_de_conversao_antiga_continua(self):
        # Hash de um job feito antes desta mudança: as marcas de capítulo não entram no identificador.
        texto = "Capítulo 1. " + ("Era uma vez um livro com frases curtas. " * 30) + "\n\nCapítulo 2. " + (
            "Outra frase do segundo capítulo. " * 20)
        blocos = cpa.dividir_em_sentencas(texto, limite=2500)
        self.assertEqual(
            "1ce0b57fea82242f",
            cpa._job_hash(blocos, "pt-BR-ThalitaMultilingualNeural", "padrao", velocidade="+0%", tom="+0Hz"),
        )
