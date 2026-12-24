import sys
import tempfile
import time
import unittest
from pathlib import Path

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import artigo_web  # noqa: E402
from html_extract import extrair_blocos  # noqa: E402

FRASE = "Naquela manhã o rio subiu devagar, sem barulho, e a cidade inteira só percebeu quando já era tarde demais. "


def _p(marca: str) -> str:
    return f"<p>{marca}. {FRASE * 2}</p>"


NOTICIA = f"""<!DOCTYPE html><html><head><meta charset="utf-8">
<meta property="og:title" content="A cheia do rio | Jornal da Serra"><title>A cheia do rio | Jornal da Serra</title>
<script type="application/ld+json">{{"headline": "não narrar"}}</script></head>
<body class="has-sidebar">
<header><h1>Jornal da Serra</h1>
<nav><ul><li><a href="/">Início</a></li><li><a href="/e">Esportes</a></li></ul></nav></header>
<div class="cookie-banner"><p>Usamos cookies para melhorar a sua navegação neste site e em outros.</p></div>
<main><article class="post tag-publicidade">
<header><h1>A cheia do rio</h1><p>Por Redação, 10 de março</p></header>
<div class="share-buttons"><a href="#">Facebook</a><a href="#">WhatsApp</a></div>
{_p("Primeiro")}
<p>Publicidade</p>
<figure><img src="a.jpg"><figcaption>Foto: Divulgação</figcaption></figure>
<h2>O que <em>mudou</em></h2>
{_p("Segundo &amp; meio &lt;b&gt;")}
<p><strong>Leia também:</strong> <a href="/x">Outra notícia qualquer da semana na região</a></p>
<ul><li>Primeiro cuidado</li><li>Segundo cuidado</li></ul>
<h2>Mais lidas</h2>
<ul><li><a href="/1">Prefeitura anuncia obras na avenida principal</a></li>
<li><a href="/2">Escolas voltam às aulas na próxima segunda-feira</a></li></ul>
</article></main>
<div id="comments"><p>{"Comentário de leitor que não é do artigo. " * 60}</p></div>
<aside><p>Assine a nossa newsletter e receba tudo por e-mail, todos os dias, sem pagar nada.</p></aside>
<footer><p>Todos os direitos reservados ao Jornal da Serra, desde mil novecentos e vinte.</p></footer>
</body></html>"""


class ArtigoWebTest(unittest.TestCase):
    def setUp(self):
        pasta = tempfile.TemporaryDirectory()
        self.addCleanup(pasta.cleanup)
        self.pagina = Path(pasta.name) / "pagina.tmp"
        self.destino = Path(pasta.name) / "artigo.html"

    def _extrair(self, pagina, charset=None):
        self.pagina.write_bytes(pagina if isinstance(pagina, bytes) else pagina.encode("utf-8"))
        return artigo_web.extrair_artigo(str(self.pagina), str(self.destino), charset)

    def _blocos(self, corpo: str, cabeca: str = "<title>Um título</title>") -> list:
        self.assertIsNotNone(self._extrair(f"<html><head>{cabeca}</head><body>{corpo}</body></html>"))
        return extrair_blocos(str(self.destino))

    def _textos(self, corpo: str) -> str:
        return "\n".join(texto for texto, _ in self._blocos(corpo))

    def test_noticia_so_com_o_artigo(self):
        self.assertEqual("A cheia do rio", self._extrair(NOTICIA))
        blocos = extrair_blocos(str(self.destino))
        self.assertEqual(["A cheia do rio", "O que mudou"], [texto for texto, titulo in blocos if titulo])
        paragrafos = [texto for texto, titulo in blocos if not titulo]
        self.assertEqual("Por Redação, 10 de março", paragrafos[0])
        self.assertEqual(["Primeiro", "Segundo & meio <b>"], [texto.split(".")[0] for texto in paragrafos[1:3]])
        self.assertEqual(["Primeiro cuidado", "Segundo cuidado"], paragrafos[3:])

    def test_pagina_sem_marcacao_de_artigo(self):
        texto = self._textos(
            '<div id="topo"><a href="/">Início</a></div>'
            f'<div><div class="texto">{_p("Um")}{_p("Dois")}</div></div>'
            '<div class="sidebar"><p>Texto lateral que não interessa a quem lê o artigo principal.</p></div>'
        )
        self.assertIn("Um.", texto)
        self.assertIn("Dois.", texto)
        self.assertNotIn("lateral", texto)
        self.assertNotIn("Início", texto)

    def test_blog_antigo_sem_paragrafos(self):
        blocos = self._blocos(f"<h1>Um título</h1><div>Um. {FRASE * 2}<br><br>Dois. {FRASE * 2}</div>")
        self.assertEqual([True, False, False], [titulo for _, titulo in blocos])

    def test_corpo_repartido_em_varias_caixas(self):
        caixas = "".join(f'<div class="elementor-widget"><div>{_p(marca)}</div></div>' for marca in "ABCD")
        texto = self._textos(caixas)
        for marca in "ABCD":
            self.assertIn(f"{marca}. Naquela", texto)

    def test_moldura_com_nome_de_ruido_fica(self):
        self.assertIn("Um.", self._textos(f'<form><div class="with-sidebar">{_p("Um")}{_p("Dois")}</div></form>'))

    def test_link_no_meio_da_frase_e_lista_de_nomes_ficam(self):
        texto = self._textos(
            f'<article><p>{FRASE * 3}Foi o que disse <a href="/m">Machado</a>.</p>'
            '<ul><li><a href="/a">Dom Casmurro</a></li><li><a href="/b">Quincas Borba</a></li></ul>'
            f'{_p("Fim")}</article>'
        )
        self.assertIn("Foi o que disse Machado.", texto)
        self.assertIn("Quincas Borba", texto)

    def test_assuntos_e_credito_de_foto_no_fim_saem(self):
        texto = self._textos(
            f"<article>{_p('Um') * 2}<p>Rio cheio — Foto: Arte/Jornal</p><ul><li>Item final</li></ul>"
            '<div><a href="/r">Rio</a></div><div><a href="/c">Cidade</a>, <a href="/s">Serra</a></div></article>'
        )
        self.assertTrue(texto.endswith("Item final"), texto[-80:])
        self.assertNotIn("Foto", texto)

    def test_link_que_abraca_titulo_e_texto(self):
        cartao = f'<a href="/x"><h2>Dentro</h2><p>{FRASE * 2}</p></a>'
        blocos = self._blocos(f'<article>{_p("Um")}{cartao}{_p("Dois")}</article>')
        self.assertEqual(["Um título", "Dentro"], [texto for texto, titulo in blocos if titulo])

    def test_titulo_ou_secao_com_nome_de_ruido_fica(self):
        blocos = self._blocos(
            f'<article><h2 id="references">Referências</h2>{_p("Um")}<h2 id="h-como-compartilhar-arquivos">Como</h2>'
            f'{_p("Dois")}<section id="usando-social-login"><h2 class="social">Login</h2>{_p("Três")}</section>'
            "</article>"
        )
        self.assertEqual(["Um título", "Referências", "Como", "Login"], [texto for texto, titulo in blocos if titulo])
        self.assertEqual(3, sum(not titulo for _, titulo in blocos))

    def test_linha_fina_do_cabecalho_do_artigo_vira_texto(self):
        blocos = self._blocos(f"<article><header><h2>A linha-fina</h2></header>{_p('Um') * 2}</article>")
        self.assertEqual([("Um título", True), ("A linha-fina", False)], blocos[:2])

    def test_cabecalho_de_secao_abre_capitulo(self):
        secao = f"<section><header><h2>Capítulo dois</h2></header>{_p('Dois')}</section>"
        self.assertIn(("Capítulo dois", True), self._blocos(f"<article>{_p('Um')}{secao}</article>"))

    def test_caixas_de_ruido_marcadas_so_pelo_id_saem(self):
        for nome in ("onetrust-consent-sdk", "cookie-banner", "related-posts", "newsletter-signup", "paywall-box"):
            with self.subTest(nome):
                caixa = f'<div id="{nome}"><p>Aviso que não faz parte do texto do artigo.</p></div>'
                texto = self._textos(f"<article>{_p('Um')}{caixa}{_p('Dois')}</article>")
                self.assertNotIn("Aviso", texto)

    def test_ancora_dentro_do_titulo_fica(self):
        for ancora in ("Impacto_social", "References", "Menu_do_dia"):
            with self.subTest(ancora):
                editar = '<span class="mw-editsection">[editar]</span>'
                titulo = f'<h2><span class="mw-headline" id="{ancora}">O impacto</span>{editar}</h2>'
                blocos = self._blocos(f"<article>{_p('Um')}{titulo}{_p('Dois')}</article>")
                self.assertIn(("O impacto", True), blocos)

    def test_titulo_so_para_leitor_de_tela_sai(self):
        oculto = '<h2 class="screen-reader-text">Navegação de posts</h2>'
        self.assertNotIn("Navegação", self._textos(f"<article>{_p('Um')}{oculto}{_p('Dois')}</article>"))

    def test_texto_entre_marcas_enganosas_de_script_fica(self):
        texto = self._textos(
            f'<!-- <script src="x"> -->{_p("Um")}<script>y()</script><div data-x="<style>">{_p("Dois")}</div>'
            f'<style>p {{}}</style><svg class="icon"/><p>{FRASE}</p>'
        )
        self.assertIn("Um.", texto)
        self.assertIn("Dois.", texto)
        self.assertNotIn("y()", texto)

    def test_caracteres_de_controle_por_entidade(self):
        texto = self._textos(f"<p>&#1;</p><p>&#1;x</p><p>&#2;y</p>{_p('Um') * 2}")
        self.assertEqual(["Um título", "x", "y"], texto.splitlines()[:3])

    def test_frase_que_comeca_por_credito_fica(self):
        frase = "Crédito, consumo e emprego cresceram no trimestre."
        texto = self._textos(f"<p>Crédito, Ana Lima | Jornal</p><p>{frase}</p>{_p('Um') * 2}")
        self.assertIn(frase, texto)
        self.assertNotIn("Ana Lima", texto)

    def test_paginas_hostis_nao_travam(self):
        cidades = ", ".join(f"<a>c{i}</a>" for i in range(2000))
        paginas = {
            "links em sequência": f"{_p('Um') * 2}<p>{cidades} são cidades.</p>",
            "itens aninhados": f"{_p('Um') * 2}" + "<li>" * 20000 + "<a>x</a>",
            "muitas irmãs": f"{_p('Um') * 2}" + "<b></b><nav></nav>" * 12000,
            "links aninhados": f"{_p('Um') * 2}" + "<a>x" * 20000,
            "cabeçalhos aninhados": f"{_p('Um') * 2}" + "<header>" * 20000,
        }
        for nome, corpo in paginas.items():
            with self.subTest(nome):
                inicio = time.monotonic()
                self._textos(corpo)
                self.assertLess(time.monotonic() - inicio, 30)

    def test_subtitulo_sem_texto_embaixo_sai(self):
        texto = _p("Um") * 2
        blocos = self._blocos(f"<article><h2>Parte</h2><h3>Seção</h3>{texto}<h2>Vazia</h2><h2>Fim</h2></article>")
        self.assertEqual(["Um título", "Parte", "Seção"], [texto for texto, titulo in blocos if titulo])

    def test_pagina_sem_texto_para_ler(self):
        for corpo in (
            "", "<div id='root'></div><noscript>Ative o JavaScript para continuar.</noscript>",
            "<form><p>Entre com a sua conta para continuar lendo.</p><input name='email'></form>",
            f"<div id='comments'>{_p('Comentário') * 5}</div>",
        ):
            with self.subTest(corpo=corpo[:30]):
                self.assertIsNone(self._extrair(f"<html><body>{corpo}</body></html>"))
                self.assertFalse(self.destino.exists())

    def test_vazia_ou_grande_demais(self):
        self.assertIsNone(self._extrair(b""))
        self.assertIsNone(self._extrair(b"<p>" + b"a" * artigo_web.LIMITE_BYTES))
        muitas_tags = "<br>" * artigo_web.LIMITE_DE_TAGS
        self.assertIsNone(self._extrair(f"<article>{_p('Um')}{_p('Dois')}{muitas_tags}</article>"))
        disfarce = "<a x='<script>'>" + "<br>" * 3 * artigo_web.LIMITE_DE_TAGS + "</script>"
        self.assertIsNone(self._extrair(f"<article>{_p('Um')}{_p('Dois')}{disfarce}</article>"))

    def test_scripts_grandes_nao_contam_no_tamanho(self):
        script = "<SCRIPT>" + "'<b>'" * artigo_web.LIMITE_DE_TAGS + "</Script >"
        texto = self._textos(f"{script}{_p('Um')}<style>p {{}}</style>{_p('Dois')}<script>sem fim")
        self.assertEqual(3, len(texto.splitlines()))

    def test_charset_do_servidor_vale_mais_que_o_da_pagina(self):
        pagina = f'<meta charset="utf-8"><title>Ação</title>{_p("Um")}{_p("Dois")}'
        self.assertEqual("Ação", self._extrair(pagina.encode("cp1252"), "ISO-8859-1"))
        self.assertIn("manhã", self.destino.read_text(encoding="utf-8"))
        for charset in (None, "", "inexistente", "base64", "não é ascii"):
            with self.subTest(charset=charset):
                self.assertEqual("Ação", self._extrair(pagina, charset))

    def test_titulo(self):
        casos = {
            "<title>Só na aba</title><h1>Logotipo</h1>": "Só na aba",
            "<title>A cheia - Jornal</title><h1>Jornal da Serra</h1><h1>A cheia</h1>": "A cheia",
            '<meta property="og:title" content="Ana Lima: O rio que subiu"><h1>O rio que subiu</h1>': "O rio que subiu",
            '<meta property="og:title" content="Rio – Enciclopédia livre"><h1>Rio</h1>': "Rio",
            '<meta property="og:title" content="G9 - A cheia do rio"><h1>G9</h1><h1>A cheia do rio</h1>':
                "A cheia do rio",
            '<meta property="og:title" content="Rio cheio de novo na serra"><h1>Rio</h1>': "Rio cheio de novo na serra",
            "<h1>Só o h1</h1>": "Só o h1",
            '<meta property="og:title" content="Do &quot;og&quot;"><h1>Outro</h1>': 'Do "og"',
            "<meta property='og:title'>": "",
        }
        for cabeca, esperado in casos.items():
            with self.subTest(cabeca=cabeca):
                self.assertEqual(esperado, self._extrair(cabeca + _p("Um") + _p("Dois")))

    def test_aninhamento_enorme_nao_derruba(self):
        self.assertIn("Um.", self._textos("<div>" * 5000 + _p("Um") + _p("Dois") + "</div>" * 5000))


if __name__ == "__main__":
    unittest.main()
