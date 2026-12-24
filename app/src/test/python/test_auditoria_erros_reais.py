"""Erros reais apontados na segunda auditoria: o ebooklib só abre EPUB que passou pelo leitor
seguro, e um Cancelar apertado durante a extração do texto não se perde."""
import asyncio
import sys
import zipfile
from pathlib import Path

import pytest

PYTHON_SRC = Path(__file__).parents[2] / "main" / "python"
sys.path.insert(0, str(PYTHON_SRC))

import audiobook_android  # noqa: E402
import core_processor_android as cpa  # noqa: E402
from audiobook_android import ArquivoSuspeitoError, verificar_epub_antes_do_ebooklib  # noqa: E402
from utils import extrair_texto_limpo  # noqa: E402

TEXTO_BOM = "Texto do capitulo bom, longo o bastante para ser mantido na conversao."


def _gravar_epub(caminho: Path, capitulos: dict, extras: dict = None, opf_prefixo: str = "") -> Path:
    itens = "".join(
        f'<item id="c{i}" href="{nome}" media-type="application/xhtml+xml"/>'
        for i, nome in enumerate(capitulos)
    )
    refs = "".join(f'<itemref idref="c{i}"/>' for i in range(len(capitulos)))
    opf = (
        f'<?xml version="1.0"?>\n{opf_prefixo}'
        '<package xmlns="http://www.idpf.org/2007/opf" version="3.0">'
        f"<manifest>{itens}</manifest><spine>{refs}</spine></package>"
    )
    container = (
        '<?xml version="1.0"?><container version="1.0" '
        'xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
        '<rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>'
        "</rootfiles></container>"
    )
    with zipfile.ZipFile(caminho, "w") as zf:
        zf.writestr("mimetype", "application/epub+zip")
        zf.writestr("META-INF/container.xml", container)
        zf.writestr("content.opf", opf)
        for nome, xhtml in capitulos.items():
            zf.writestr(nome, xhtml)
        for nome, dados in (extras or {}).items():
            zf.writestr(nome, dados)
    return caminho


def _capitulo(texto: str) -> str:
    return f'<html xmlns="http://www.w3.org/1999/xhtml"><body><h1>Cap</h1><p>{texto}</p></body></html>'


# ── EPUB: verificação antes do ebooklib ─────────────────────────────────────

def test_epub_valido_passa_na_verificacao(tmp_path):
    caminho = _gravar_epub(tmp_path / "ok.epub", {"c1.xhtml": _capitulo(TEXTO_BOM)})
    verificar_epub_antes_do_ebooklib(str(caminho))


def test_entrada_que_nao_e_texto_acima_do_teto_e_recusada(tmp_path, monkeypatch):
    # Uma imagem nunca passa pelo leitor por item, mas o ebooklib a lê inteira para a memória.
    monkeypatch.setattr(audiobook_android._LeitorZipSeguro, "LIMITE_ENTRADA", 1000)
    caminho = _gravar_epub(
        tmp_path / "img.epub", {"c1.xhtml": _capitulo(TEXTO_BOM)}, extras={"capa.jpg": b"\xff" * 2000}
    )
    with pytest.raises(ArquivoSuspeitoError):
        verificar_epub_antes_do_ebooklib(str(caminho))


def test_opf_com_entidade_e_recusado_antes_do_ebooklib(tmp_path):
    caminho = _gravar_epub(
        tmp_path / "opf.epub", {"c1.xhtml": _capitulo(TEXTO_BOM)},
        opf_prefixo='<!DOCTYPE package [<!ENTITY e "x">]>',
    )
    with pytest.raises(ArquivoSuspeitoError):
        verificar_epub_antes_do_ebooklib(str(caminho))


def test_conversao_de_epub_recusado_nao_abre_o_ebooklib(tmp_path, monkeypatch):

    monkeypatch.setattr(audiobook_android._LeitorZipSeguro, "LIMITE_ENTRADA", 1000)
    caminho = _gravar_epub(
        tmp_path / "img.epub", {"c1.xhtml": _capitulo(TEXTO_BOM)}, extras={"capa.jpg": b"\xff" * 2000}
    )

    def _nao_chamar(*_a, **_k):
        raise AssertionError("o ebooklib não pode abrir um EPUB recusado")

    from ebooklib import epub
    monkeypatch.setattr(epub, "read_epub", _nao_chamar)
    texto = " ".join(extrair_texto_limpo(str(caminho), ".epub").split())
    # Cai no extrator do leitor, que lê só o texto (dentro do teto) e converte o livro.
    assert TEXTO_BOM in texto


def test_capa_de_epub_recusado_sai_vazia(tmp_path, monkeypatch):
    import cover_art

    monkeypatch.setattr(audiobook_android._LeitorZipSeguro, "LIMITE_ENTRADA", 1000)
    caminho = _gravar_epub(
        tmp_path / "img.epub", {"c1.xhtml": _capitulo(TEXTO_BOM)}, extras={"capa.jpg": b"\xff" * 2000}
    )
    assert cover_art.extrair_capa_epub(str(caminho)) is None


# ── Cancelar durante a extração do texto ─────────────────────────────────────

def _rodar(coro):
    loop = asyncio.new_event_loop()
    try:
        return loop.run_until_complete(coro)
    finally:
        loop.close()


def test_cancelar_durante_a_extracao_nao_se_perde(tmp_path, monkeypatch):
    arquivo = tmp_path / "livro.txt"
    arquivo.write_text(TEXTO_BOM, encoding="utf-8")

    def _extrair_e_cancelar(caminho, ext):
        cpa.cancelar()  # o usuário aperta Cancelar enquanto o texto é extraído
        return TEXTO_BOM

    async def _processar_nao_chamado(**_k):
        raise AssertionError("a síntese não pode começar depois de um Cancelar")

    monkeypatch.setattr(cpa, "extrair_texto_limpo", _extrair_e_cancelar)
    monkeypatch.setattr(cpa, "processar", _processar_nao_chamado)
    r = _rodar(cpa.processar_arquivo(str(arquivo), "voz"))
    assert r == {"ok": False, "erro": "Cancelado pelo usuário."}


def test_cancelamento_antigo_nao_vale_para_a_nova_conversao(tmp_path, monkeypatch):
    arquivo = tmp_path / "livro.txt"
    arquivo.write_text(TEXTO_BOM, encoding="utf-8")
    chamadas = []

    async def _processar(**k):
        chamadas.append(k)
        return {"ok": True}

    cpa.cancelar()  # sobra de uma conversão anterior
    monkeypatch.setattr(cpa, "extrair_texto_limpo", lambda caminho, ext: TEXTO_BOM)
    monkeypatch.setattr(cpa, "processar", _processar)
    assert _rodar(cpa.processar_arquivo(str(arquivo), "voz")) == {"ok": True}
    # A síntese não zera o cancelamento de novo: um Cancelar entre a extração e ela continua valendo.
    assert chamadas[0]["zerar_cancelamento"] is False
