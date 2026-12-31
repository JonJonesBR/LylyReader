import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock


PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import metadados_livro  # noqa: E402
from metadados_livro import metadados_json  # noqa: E402


def _ler(resultado: str) -> dict:
    return json.loads(resultado)


class PdfTest(unittest.TestCase):
    def setUp(self):
        self.pasta = tempfile.TemporaryDirectory()
        self.addCleanup(self.pasta.cleanup)

    def _pdf(self, nome: str, metadados: dict | None = None, senha: str | None = None) -> str:
        from pypdf import PdfWriter

        escritor = PdfWriter()
        escritor.add_blank_page(612, 792)
        if metadados:
            escritor.add_metadata(metadados)
        if senha:
            escritor.encrypt(senha)
        caminho = Path(self.pasta.name) / nome
        with open(caminho, "wb") as saida:
            escritor.write(saida)
        return str(caminho)

    def test_titulo_e_autor_do_pdf(self):
        caminho = self._pdf("a.pdf", {"/Title": "Meu PDF", "/Author": "Ana Lima"})

        dados = _ler(metadados_json(caminho, "pdf"))

        self.assertEqual("Meu PDF", dados["titulo"])
        self.assertEqual("Ana Lima", dados["autor"])
        self.assertIsNone(dados["capa"])

    def test_pdf_protegido_por_senha_devolve_nulos(self):
        caminho = self._pdf("b.pdf", {"/Title": "Segredo"}, senha="segredo")

        dados = _ler(metadados_json(caminho, "pdf"))

        self.assertIsNone(dados["titulo"])
        self.assertIsNone(dados["autor"])
        self.assertIsNone(dados["capa"])

    def test_pdf_corrompido_devolve_nulos_sem_lancar(self):
        caminho = Path(self.pasta.name) / "ruim.pdf"
        caminho.write_bytes(b"isto nao e um pdf")

        dados = _ler(metadados_json(str(caminho), "pdf"))

        self.assertEqual({"titulo": None, "autor": None, "capa": None}, dados)


class DocxTest(unittest.TestCase):
    def setUp(self):
        self.pasta = tempfile.TemporaryDirectory()
        self.addCleanup(self.pasta.cleanup)

    def _docx(self, titulo: str, autor: str) -> str:
        from docx import Document

        documento = Document()
        documento.core_properties.title = titulo
        documento.core_properties.author = autor
        caminho = Path(self.pasta.name) / "a.docx"
        documento.save(str(caminho))
        return str(caminho)

    def test_titulo_e_autor_do_docx(self):
        caminho = self._docx("Relatorio Anual", "Joao Souza")

        dados = _ler(metadados_json(caminho, "docx"))

        self.assertEqual("Relatorio Anual", dados["titulo"])
        self.assertEqual("Joao Souza", dados["autor"])
        self.assertIsNone(dados["capa"])

    def test_docx_sem_metadados_devolve_nulos(self):
        caminho = self._docx("", "")

        dados = _ler(metadados_json(caminho, "docx"))

        self.assertIsNone(dados["titulo"])
        self.assertIsNone(dados["autor"])


class MobiTest(unittest.TestCase):
    def setUp(self):
        self.pasta = tempfile.TemporaryDirectory()
        self.addCleanup(self.pasta.cleanup)

    def _epub(self) -> str:
        caminho = Path(self.pasta.name) / "pacote.epub"
        opf = (
            '<?xml version="1.0"?>'
            '<package xmlns="http://www.idpf.org/2007/opf" '
            'xmlns:dc="http://purl.org/dc/elements/1.1/">'
            "<metadata><dc:title>Dom Casmurro</dc:title>"
            "<dc:creator>Machado de Assis</dc:creator></metadata></package>"
        )
        container = (
            '<?xml version="1.0"?>'
            '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
            '<rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>'
        )
        with zipfile.ZipFile(caminho, "w") as zf:
            zf.writestr("META-INF/container.xml", container)
            zf.writestr("OEBPS/content.opf", opf)
        return str(caminho)

    def test_metadados_e_capa_do_pacote_mobi(self):
        epub = self._epub()
        pasta_extraida = Path(self.pasta.name) / "extraido"
        pasta_extraida.mkdir()
        capa_bytes = b"\xff\xd8\xff capa de teste"

        with mock.patch.object(metadados_livro, "desempacotar", return_value=("epub", epub, str(pasta_extraida))), \
                mock.patch.object(metadados_livro, "extrair_capa_epub", return_value=capa_bytes):
            dados = _ler(metadados_json("/qualquer/livro.mobi", "mobi"))

        self.assertEqual("Dom Casmurro", dados["titulo"])
        self.assertEqual("Machado de Assis", dados["autor"])
        self.assertTrue(Path(dados["capa"]).is_file())
        self.assertEqual(capa_bytes, Path(dados["capa"]).read_bytes())
        Path(dados["capa"]).unlink()
        self.assertFalse(pasta_extraida.exists(), "a pasta extraída do .mobi deve ser apagada")

    def test_sem_capa_no_epub_do_mobi_devolve_capa_nula(self):
        epub = self._epub()
        pasta_extraida = Path(self.pasta.name) / "extraido"
        pasta_extraida.mkdir()

        with mock.patch.object(metadados_livro, "desempacotar", return_value=("epub", epub, str(pasta_extraida))), \
                mock.patch.object(metadados_livro, "extrair_capa_epub", return_value=None):
            dados = _ler(metadados_json("/qualquer/livro.mobi", "mobi"))

        self.assertIsNone(dados["capa"])
        self.assertEqual("Dom Casmurro", dados["titulo"])

    def _mobi_antigo(self, extra_no_opf="") -> dict:
        pasta_extraida = Path(self.pasta.name) / "extraido"
        mobi7 = pasta_extraida / "mobi7"
        (mobi7 / "Images").mkdir(parents=True)
        (mobi7 / "book.html").write_text("<html/>", encoding="utf-8")
        (mobi7 / "content.opf").write_text(
            f'<?xml version="1.0"?>{extra_no_opf}<package xmlns:dc="http://purl.org/dc/elements/1.1/">'
            "<metadata><dc:title>Iracema</dc:title><dc:creator>José de Alencar</dc:creator>"
            '<meta name="cover" content="cover_img"/></metadata>'
            '<manifest><item id="cover_img" href="Images/cover00001.jpeg"/></manifest></package>',
            encoding="utf-8",
        )
        (mobi7 / "Images" / "cover00001.jpeg").write_bytes(b"imagem")
        with mock.patch.object(metadados_livro, "desempacotar",
                               return_value=("html", str(mobi7 / "book.html"), str(pasta_extraida))), \
                mock.patch.object(metadados_livro, "_processar_imagem", side_effect=lambda dados: dados):
            return _ler(metadados_json("/qualquer/antigo.mobi", "mobi"))

    def test_mobi_antigo_le_o_opf_ao_lado_do_html(self):
        dados = self._mobi_antigo()

        self.assertEqual("Iracema", dados["titulo"])
        self.assertEqual("José de Alencar", dados["autor"])
        self.assertEqual(b"imagem", Path(dados["capa"]).read_bytes())
        Path(dados["capa"]).unlink()

    def test_opf_com_entidade_e_recusado(self):
        dados = self._mobi_antigo('<!DOCTYPE p [<!ENTITY a "b">]>')

        self.assertEqual({"titulo": None, "autor": None, "capa": None}, dados)

    def test_pacote_invalido_devolve_nulos_e_nao_lanca(self):
        def falha(_caminho):
            raise RuntimeError("pacote invalido")

        with mock.patch.object(metadados_livro, "desempacotar", side_effect=falha):
            dados = _ler(metadados_json("/qualquer/ruim.mobi", "mobi"))

        self.assertEqual({"titulo": None, "autor": None, "capa": None}, dados)


class EpubTituloEAutorTest(unittest.TestCase):
    CONTAINER = (
        '<?xml version="1.0"?>'
        '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
        '<rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>'
    )

    def setUp(self):
        self.pasta = tempfile.TemporaryDirectory()
        self.addCleanup(self.pasta.cleanup)

    def _epub(self, container: str) -> str:
        caminho = Path(self.pasta.name) / "livro.epub"
        opf = (
            '<?xml version="1.0"?>'
            '<package xmlns="http://www.idpf.org/2007/opf" '
            'xmlns:dc="http://purl.org/dc/elements/1.1/">'
            "<metadata><dc:title>Dom Casmurro</dc:title>"
            "<dc:creator>Machado de Assis</dc:creator></metadata></package>"
        )
        with zipfile.ZipFile(caminho, "w") as zf:
            zf.writestr("META-INF/container.xml", container)
            zf.writestr("OEBPS/content.opf", opf)
        return str(caminho)

    def test_epub_normal_devolve_titulo_e_autor(self):
        caminho = self._epub(self.CONTAINER)

        self.assertEqual(("Dom Casmurro", "Machado de Assis"), metadados_livro._titulo_e_autor_do_epub(caminho))

    def test_container_acima_do_teto_devolve_nulos_sem_ler_a_entrada(self):
        from audiobook_android import _LeitorZipSeguro

        caminho = self._epub(self.CONTAINER + " " * 5000)
        with mock.patch.object(_LeitorZipSeguro, "LIMITE_ENTRADA", 1000), \
                mock.patch.object(zipfile.ZipFile, "open") as abrir:
            resultado = metadados_livro._titulo_e_autor_do_epub(caminho)

        self.assertEqual((None, None), resultado)
        abrir.assert_not_called()

    def test_opf_acima_do_teto_devolve_nulos(self):
        from audiobook_android import _LeitorZipSeguro

        caminho = self._epub(self.CONTAINER)
        with mock.patch.object(_LeitorZipSeguro, "LIMITE_ENTRADA", 100):
            self.assertEqual((None, None), metadados_livro._titulo_e_autor_do_epub(caminho))


class FormatoDesconhecidoTest(unittest.TestCase):
    def test_formato_sem_leitura_devolve_nulos(self):
        dados = _ler(metadados_json("/qualquer/livro.txt", "txt"))

        self.assertEqual({"titulo": None, "autor": None, "capa": None}, dados)


if __name__ == "__main__":
    unittest.main()
