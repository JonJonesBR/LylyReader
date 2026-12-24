import asyncio
import json
import sys
import tempfile
import types
import unittest
from pathlib import Path
from unittest import mock

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import audiobook_android  # noqa: E402
import core_processor_android as cpa  # noqa: E402
import utils  # noqa: E402
from metadados_livro import metadados_json  # noqa: E402

FB2 = """<?xml version="1.0" encoding="{codificacao}"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
<description><title-info>
<author><first-name>Machado</first-name><last-name>de Assis</last-name></author>
<book-title>Dom Casmurro</book-title>
</title-info></description>
<body>
<section><title><p>Do título</p></title>
<p>Uma noite destas, vindo da cidade<a l:href="#n1" type="note">[1]</a> para o Engenho Novo.</p>
<p>— Sim.</p>
<poem><stanza><v>Ó flor do céu!</v></stanza></poem>
</section>
<section><title><p>Do livro</p></title><p>Agora que expliquei o título, passo a escrever o livro.</p></section>
</body>
<body name="notes"><section><p>Nota de rodapé que não se narra.</p></section></body>
</FictionBook>
"""

HTML = """<!DOCTYPE html>
<html><head><title>Aba do navegador</title><style>p { color: red }</style></head>
<body><nav><p>Menu do site</p></nav>
<h1>Capítulo <em>um</em></h1>
<p>Era uma vez uma <span>N</span>oite de verão
muito comprida.</p>
<p>— Não.</p>
<script>alert("não narrar")</script>
<h2>Capítulo dois</h2>
<div>Outro parágrafo, com <img src="https://exemplo.invalido/a.png"> imagem.</div>
</body></html>
"""


class _Base(unittest.TestCase):
    def setUp(self):
        self.pasta = tempfile.TemporaryDirectory()
        self.addCleanup(self.pasta.cleanup)

    def _gravar(self, nome: str, conteudo, codificacao: str = "utf-8") -> str:
        caminho = Path(self.pasta.name) / nome
        caminho.write_bytes(conteudo if isinstance(conteudo, bytes) else conteudo.encode(codificacao))
        return str(caminho)

    def _textos(self, caminho: str) -> list:
        resultado = audiobook_android.extrair_texto_estruturado(caminho)
        self.assertTrue(resultado["ok"], resultado)
        return [p["texto"] for p in resultado["paragrafos"]]

    def _erro(self, caminho: str) -> str:
        resultado = audiobook_android.extrair_texto_estruturado(caminho)
        self.assertFalse(resultado["ok"], resultado)
        return resultado["erro"]

    def _conferir_conversao(self, caminho: str):
        extensao = Path(caminho).suffix
        esperado = utils.limpar_texto_avancado("\n\n".join(self._textos(caminho)))
        self.assertEqual(esperado, utils.extrair_texto_limpo(caminho, extensao))


class Fb2Test(_Base):
    def _fb2(self, codificacao: str = "utf-8") -> str:
        return self._gravar("livro.fb2", FB2.format(codificacao=codificacao), codificacao)

    def test_secoes_viram_capitulos_e_notas_ficam_de_fora(self):
        resultado = audiobook_android.extrair_texto_estruturado(self._fb2())

        self.assertEqual(["Do título", "Do livro"], [c["titulo"] for c in resultado["capitulos"]])
        self.assertEqual(
            ["Do título", "Uma noite destas, vindo da cidade para o Engenho Novo.", "— Sim.", "Ó flor do céu!",
             "Do livro", "Agora que expliquei o título, passo a escrever o livro."],
            [p["texto"] for p in resultado["paragrafos"]],
        )
        self.assertEqual([0, 0, 0, 0, 1, 1], [p["capitulo_idx"] for p in resultado["paragrafos"]])
        self.assertEqual(3, resultado["capitulos"][0]["fim"])

    def test_conversao_le_o_mesmo_texto_do_leitor(self):
        self._conferir_conversao(self._fb2())

    def test_fb2_em_cp1251_e_lido(self):
        texto = FB2.format(codificacao="windows-1251").split("<body>")[0]
        texto += "<body><section><p>Война и мир</p></section></body></FictionBook>"
        self.assertEqual(["Война и мир"], self._textos(self._gravar("a.fb2", texto, "cp1251")))

    def test_entidade_externa_e_recusada(self):
        ataque = (
            '<?xml version="1.0"?><!DOCTYPE x [<!ENTITY a SYSTEM "file:///etc/passwd">]>'
            "<FictionBook><body><section><p>&a;</p></section></body></FictionBook>"
        )
        for codificacao in ("utf-8", "utf-16"):
            with self.subTest(codificacao):
                caminho = self._gravar("mau.fb2", ataque, codificacao)
                self.assertIn("recusado", self._erro(caminho))
                with self.assertRaises(ValueError):
                    utils.extrair_texto_limpo(caminho, ".fb2")
                self.assertIsNone(json.loads(metadados_json(caminho, "fb2"))["titulo"])

    def test_secoes_muito_aninhadas_nao_estouram_a_recursao(self):
        fundo = "<section>" * 5000 + "<p>Lá no fundo.</p>" + "</section>" * 5000
        caminho = self._gravar("f.fb2", f"<FictionBook><body>{fundo}</body></FictionBook>")
        self.assertEqual(["Lá no fundo."], self._textos(caminho))

    def test_arquivo_que_nao_e_fb2_ou_esta_quebrado(self):
        for conteudo in ("<html><body/></html>", "<FictionBook><body>", "lixo"):
            with self.subTest(conteudo):
                self.assertIn("invalido", self._erro(self._gravar("r.fb2", conteudo)))

    def test_fb2_sem_texto_e_vazio(self):
        self.assertIn("vazio", self._erro(self._gravar("v.fb2", "<FictionBook><body/></FictionBook>")))

    def test_arquivo_grande_demais_e_recusado(self):
        import fb2_extract

        caminho = self._fb2()
        with mock.patch.object(fb2_extract, "LIMITE_BYTES", 100):
            self.assertIn("grande demais", self._erro(caminho))

    def test_titulo_autor_e_capa(self):
        import base64
        import io

        from PIL import Image

        imagem = io.BytesIO()
        Image.new("RGB", (40, 60), "blue").save(imagem, "PNG")
        capa = base64.b64encode(imagem.getvalue()).decode()
        texto = FB2.format(codificacao="utf-8")
        texto = texto.replace("</book-title>", '</book-title><coverpage><image l:href="#c.png"/></coverpage>')
        texto = texto.replace("</FictionBook>", f'<binary id="c.png">{capa}</binary></FictionBook>')

        dados = json.loads(metadados_json(self._gravar("c.fb2", texto), "fb2"))

        self.assertEqual("Dom Casmurro", dados["titulo"])
        self.assertEqual("Machado de Assis", dados["autor"])
        self.assertTrue(Path(dados["capa"]).is_file())
        Path(dados["capa"]).unlink()


class HtmlTest(_Base):
    def test_titulos_viram_capitulos_e_o_resto_do_site_fica_de_fora(self):
        for extensao in ("html", "htm", "xhtml"):
            with self.subTest(extensao):
                resultado = audiobook_android.extrair_texto_estruturado(self._gravar(f"a.{extensao}", HTML))
                self.assertEqual(["Capítulo um", "Capítulo dois"], [c["titulo"] for c in resultado["capitulos"]])
                self.assertEqual(
                    ["Capítulo um", "Era uma vez uma Noite de verão muito comprida.", "— Não.",
                     "Capítulo dois", "Outro parágrafo, com imagem."],
                    [p["texto"] for p in resultado["paragrafos"]],
                )

    def test_conversao_le_o_mesmo_texto_do_leitor(self):
        self._conferir_conversao(self._gravar("a.html", HTML))

    def test_head_sem_fechamento_nao_engole_o_corpo(self):
        caminho = self._gravar("s.html", "<html><head><title>T</title><body><p>Texto do corpo.</p>")
        self.assertEqual(["Texto do corpo."], self._textos(caminho))

    def test_codificacao_do_meta_e_alternativas(self):
        casos = (
            ('<meta charset="windows-1251"><p>Война и мир</p>', "cp1251", "Война и мир"),
            ('<meta http-equiv="Content-Type" content="text/html; charset=iso-8859-1"><p>ação “já”</p>',
             "cp1252", "ação “já”"),
            ("<p>coração em UTF-8</p>", "utf-8", "coração em UTF-8"),
            ("<p>coração em ANSI</p>", "cp1252", "coração em ANSI"),
            ('<meta charset="nao-existe"><p>coração</p>', "utf-8", "coração"),
            ('<meta charset="utf-16"><p>coração</p>', "utf-8", "coração"),
            ('<meta charset="base64"><p>coração</p>', "utf-8", "coração"),
            ('<meta charset="idna"><p>coração</p>', "utf-8", "coração"),
            ("<p>coração em UTF-16</p>", "utf-16", "coração em UTF-16"),
        )
        for conteudo, codificacao, esperado in casos:
            with self.subTest(conteudo=conteudo, codificacao=codificacao):
                self.assertEqual([esperado], self._textos(self._gravar("c.html", conteudo, codificacao)))

    def test_html_sem_titulos_tem_um_capitulo(self):
        resultado = audiobook_android.extrair_texto_estruturado(self._gravar("u.html", "<p>Só isto.</p>"))
        self.assertEqual([{"titulo": "Documento", "inicio": 0, "fim": 0}], resultado["capitulos"])

    def test_html_sem_texto_e_vazio(self):
        self.assertIn("vazio", self._erro(self._gravar("v.html", "<html><body><script>x()</script></body></html>")))

    def test_blocos_muito_aninhados_nao_estouram_a_recursao(self):
        caminho = self._gravar("f.html", "<div>" * 3000 + "Lá no fundo." + "</div>" * 3000)
        self.assertEqual(["Lá no fundo."], self._textos(caminho))


class Azw3Test(_Base):
    """AZW3 segue o mesmo caminho do MOBI (o desempacotador é falso: não há um AZW3 pequeno de verdade)."""

    def _desempacotador(self, extract):
        modulo = types.ModuleType("mobi")
        modulo.extract = extract
        return mock.patch.dict(sys.modules, {"mobi": modulo})

    def _extrair(self, _caminho):
        pasta = tempfile.mkdtemp()
        saida = Path(pasta) / "book.html"
        saida.write_text("<p>Um parágrafo bem comprido do livro em AZW3.</p>", encoding="utf-8")
        return pasta, str(saida)

    def test_azw3_gera_texto_nos_dois_caminhos(self):
        caminho = self._gravar("a.azw3", b"x")
        with self._desempacotador(self._extrair):
            self.assertEqual(["Um parágrafo bem comprido do livro em AZW3."], self._textos(caminho))
            self.assertIn("livro em AZW3", utils.extrair_texto_limpo(caminho, ".azw3"))

    def test_azw3_com_drm_da_a_mensagem_do_mobi(self):
        caminho = self._gravar("d.azw3", b"x")
        with self._desempacotador(mock.Mock(side_effect=ValueError("Book is encrypted"))):
            azw3 = self._erro(caminho)
            mobi = self._erro(self._gravar("d.mobi", b"x"))
        self.assertEqual(mobi, azw3)


class FormatosDaConversaoTest(unittest.TestCase):
    def test_conversao_aceita_os_formatos_novos(self):
        import core_processor_android

        for extensao in (".azw3", ".fb2", ".html", ".htm", ".xhtml"):
            self.assertIn(extensao, core_processor_android.FORMATOS_SUPORTADOS)


class CapitulosNoMp3Test(_Base):
    """A conversão marca no MP3 os mesmos capítulos que o Leitor mostra."""

    TITULOS = ["Do título", "Do livro", "A denúncia"]

    def _corpo(self, capitulo: int) -> list:
        return [f"Parágrafo {n} do capítulo {capitulo}, com palavras de sobra para encher o bloco. " * 6 for n in range(5)]

    def _html(self) -> str:
        return "<html><body>" + "".join(
            f"<h2>{titulo}</h2>" + "".join(f"<p>{p}</p>" for p in self._corpo(k))
            for k, titulo in enumerate(self.TITULOS)
        ) + "</body></html>"

    def _marcas(self, caminho: str, **opcoes):
        """capitulos_info e texto que a conversão receberia."""
        recebido = {}

        async def processar(**argumentos):
            recebido.update(argumentos)
            return {"ok": True}

        with mock.patch.object(cpa, "processar", processar):
            asyncio.run(cpa.processar_arquivo(caminho, voz="pt-BR-FranciscaNeural", **opcoes))
        return recebido["capitulos_info"], recebido["texto"]

    def _conferir(self, caminho: str):
        marcas, texto = self._marcas(caminho)
        self.assertEqual(self.TITULOS, [m["titulo"] for m in marcas])
        blocos = utils.dividir_em_sentencas(texto, limite=cpa._config.get_chunk_limite())
        self.assertEqual(0, marcas[0]["inicio_chunk"])
        self.assertEqual(len(blocos), marcas[-1]["fim_chunk"])
        for k, marca in enumerate(marcas[1:], start=1):
            inicio = marca["inicio_chunk"]
            self.assertIn(f"Parágrafo 0 do capítulo {k}", " ".join(blocos[max(inicio - 1, 0):inicio + 1]))

    def test_fb2(self):
        secoes = "".join(
            f"<section><title><p>{titulo}</p></title>" + "".join(f"<p>{p}</p>" for p in self._corpo(k)) + "</section>"
            for k, titulo in enumerate(self.TITULOS)
        )
        livro = '<?xml version="1.0" encoding="utf-8"?><FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">'
        self._conferir(self._gravar("livro.fb2", f"{livro}<body>{secoes}</body></FictionBook>"))

    def test_html_htm_e_xhtml(self):
        for extensao in ("html", "htm", "xhtml"):
            with self.subTest(extensao=extensao):
                self._conferir(self._gravar(f"livro.{extensao}", self._html()))

    def test_blacklist_ou_livro_sem_titulos_sai_sem_marcas(self):
        caminho = self._gravar("livro.html", self._html())
        self.assertIsNone(self._marcas(caminho, blacklist='["palavra"]')[0])
        sem_titulos = self._gravar("solto.html", "".join(f"<p>{p}</p>" for p in self._corpo(1)))
        self.assertIsNone(self._marcas(sem_titulos)[0])


if __name__ == "__main__":
    unittest.main()
