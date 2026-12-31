"""
metadados_livro.py - Título, autor e capa de PDF, MOBI, AZW3, FB2 e DOCX para a biblioteca.

Chamado pelo Kotlin na importação (MetadadosDeArquivo). Nunca lança: qualquer falha vira campo nulo,
porque metadado ruim não pode impedir o livro de entrar na biblioteca. A capa de PDF não sai daqui:
ela é desenhada no Kotlin (PdfRenderer), que é o que existe no Android.
"""
import base64
import json
import os
import shutil
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from typing import Optional

import fb2_extract
from cover_art import _processar_imagem, extrair_capa_epub
from mobi_extract import desempacotar


def metadados_json(caminho: str, formato: str) -> str:
    """Devolve {"titulo", "autor", "capa"} em JSON. "capa" é o caminho de um arquivo temporário
    (quem lê deve apagar) ou null."""
    try:
        if formato == "pdf":
            dados = _pdf(caminho)
        elif formato in ("mobi", "azw3"):
            dados = _mobi(caminho)
        elif formato == "fb2":
            dados = _fb2(caminho)
        elif formato == "docx":
            dados = _docx(caminho)
        else:
            dados = _resultado()
    except Exception:
        dados = _resultado()
    return json.dumps(dados, ensure_ascii=False)


def _resultado(titulo=None, autor=None, capa: Optional[str] = None) -> dict:
    return {"titulo": _limpo(titulo), "autor": _limpo(autor), "capa": capa}


def _limpo(valor) -> Optional[str]:
    if valor is None:
        return None
    texto = str(valor).strip()
    return texto or None


def _pdf(caminho: str) -> dict:
    from pypdf import PdfReader

    leitor = PdfReader(caminho)
    # Com senha de usuário, os metadados não são legíveis: segue sem nada (a capa também não sai).
    if leitor.is_encrypted and not _destravar_sem_senha(leitor):
        return _resultado()
    meta = leitor.metadata
    return _resultado(getattr(meta, "title", None), getattr(meta, "author", None))


def _destravar_sem_senha(leitor) -> bool:
    try:
        return bool(leitor.decrypt(""))
    except Exception:
        return False


def _docx(caminho: str) -> dict:
    from docx import Document

    propriedades = Document(caminho).core_properties
    return _resultado(propriedades.title, propriedades.author)


def _fb2(caminho: str) -> dict:
    """Título e autor do title-info; a capa é o <binary> que a coverpage aponta."""
    raiz = fb2_extract.abrir(caminho)
    info = next((e for e in raiz.iter() if _nome_da_tag(e.tag) == "title-info"), None)
    if info is None:
        return _resultado()
    return _resultado(_primeiro_texto(info, "book-title"), _autor_do_fb2(info), _capa_do_fb2(raiz, info))


def _autor_do_fb2(info) -> Optional[str]:
    autor = next((e for e in info if _nome_da_tag(e.tag) == "author"), None)
    if autor is None:
        return None
    partes = [_primeiro_texto(autor, nome) for nome in ("first-name", "middle-name", "last-name")]
    return " ".join(p for p in partes if p) or _primeiro_texto(autor, "nickname")


def _capa_do_fb2(raiz, info) -> Optional[str]:
    """Falha só tira a capa; título e autor continuam."""
    try:
        pagina = next(e for e in info if _nome_da_tag(e.tag) == "coverpage")
        imagem = next(e for e in pagina if _nome_da_tag(e.tag) == "image")
        alvo = next(valor for nome, valor in imagem.attrib.items() if _nome_da_tag(nome) == "href").lstrip("#")
        binario = next(e for e in raiz if _nome_da_tag(e.tag) == "binary" and e.get("id") == alvo)
        return _gravar_capa(_processar_imagem(base64.b64decode(binario.text)))
    except Exception:
        return None


def _mobi(caminho: str) -> dict:
    tipo, arquivo, pasta_extraida = desempacotar(caminho)
    try:
        if tipo == "epub":
            titulo, autor = _titulo_e_autor_do_epub(arquivo)
            return _resultado(titulo, autor, _capa_em_arquivo_temporario(arquivo))
        if tipo == "pdf":
            return _pdf(arquivo)
        return _mobi_antigo(os.path.dirname(arquivo))
    finally:
        # O pacote desempacotado é do chamador limpar (ver mobi_extract); a capa já foi copiada para fora.
        shutil.rmtree(pasta_extraida, ignore_errors=True)


def _mobi_antigo(pasta: str) -> dict:
    """MOBI sem EPUB dentro: o desempacotador deixa o content.opf e as imagens ao lado do HTML."""
    with open(os.path.join(pasta, "content.opf"), "rb") as entrada:
        opf = _xml(entrada.read())
    return _resultado(_primeiro_texto(opf, "title"), _primeiro_texto(opf, "creator"), _capa_do_opf(opf, pasta))


def _capa_do_opf(opf, pasta: str) -> Optional[str]:
    """Capa declarada no OPF (<meta name="cover">). Falha só tira a capa; título e autor continuam."""
    try:
        elementos = list(opf.iter())
        id_capa = next(e.get("content") for e in elementos if _nome_da_tag(e.tag) == "meta" and e.get("name") == "cover")
        href = next(e.get("href") for e in elementos if _nome_da_tag(e.tag) == "item" and e.get("id") == id_capa)
        raiz = os.path.realpath(pasta)
        imagem = os.path.realpath(os.path.join(raiz, href))
        if not imagem.startswith(raiz + os.sep):
            return None
        with open(imagem, "rb") as entrada:
            return _gravar_capa(_processar_imagem(entrada.read()))
    except Exception:
        return None


def _xml(dados: bytes):
    from audiobook_android import _verificar_xml_sem_dtd

    _verificar_xml_sem_dtd(dados, doctype_qualquer=False)
    return ET.fromstring(dados)


def _titulo_e_autor_do_epub(caminho_epub: str) -> tuple:
    # Container e OPF passam pelo leitor com teto do extrator de EPUB (import local, como em utils.py):
    # uma entrada que descomprime demais estoura aqui, antes de qualquer leitura, e vira (None, None).
    try:
        from audiobook_android import _LeitorZipSeguro

        with zipfile.ZipFile(caminho_epub) as zf:
            leitor = _LeitorZipSeguro(zf)
            container = _xml(leitor.ler("META-INF/container.xml"))
            raiz_opf = next(e for e in container.iter() if _nome_da_tag(e.tag) == "rootfile")
            opf = _xml(leitor.ler(raiz_opf.get("full-path")))
    except Exception:
        return None, None
    return _primeiro_texto(opf, "title"), _primeiro_texto(opf, "creator")


def _nome_da_tag(tag: str) -> str:
    return tag.rsplit("}", 1)[-1]


def _primeiro_texto(raiz, nome: str) -> Optional[str]:
    for elemento in raiz.iter():
        if _nome_da_tag(elemento.tag) == nome and elemento.text and elemento.text.strip():
            return elemento.text.strip()
    return None


def _capa_em_arquivo_temporario(caminho_epub: str) -> Optional[str]:
    return _gravar_capa(extrair_capa_epub(caminho_epub))  # mesma busca de capa do EPUB


def _gravar_capa(imagem: Optional[bytes]) -> Optional[str]:
    """Grava num arquivo que sobrevive à limpeza da pasta desempacotada."""
    if not imagem:
        return None
    descritor, caminho = tempfile.mkstemp(prefix="capa-mobi-", suffix=".img")
    with os.fdopen(descritor, "wb") as saida:
        saida.write(imagem)
    return caminho
