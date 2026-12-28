"""Digitalizações do Wikisource importadas para leitura em texto."""
import sys
from pathlib import Path
from unittest.mock import Mock

from pypdf import PdfWriter
from pypdf.generic import DecodedStreamObject, DictionaryObject, NameObject

sys.path.insert(0, str(Path(__file__).parents[2] / "main" / "python"))
import pdf_extract  # noqa: E402


def digitalizacao(caminho, textos):
    pdf = PdfWriter()
    fonte = DictionaryObject({
        NameObject("/Type"): NameObject("/Font"),
        NameObject("/Subtype"): NameObject("/Type1"),
        NameObject("/BaseFont"): NameObject("/Helvetica"),
    })
    for texto in textos:
        pagina = pdf.add_blank_page(width=600, height=800)
        if texto:
            pagina[NameObject("/Resources")] = DictionaryObject({
                NameObject("/Font"): DictionaryObject({NameObject("/F1"): fonte})
            })
            camada = DecodedStreamObject()
            camada.set_data(f"BT /F1 12 Tf 3 Tr 20 700 Td ({texto}) Tj ET".encode("ascii"))
            pagina[NameObject("/Contents")] = pdf._add_object(camada)
    pdf.write(str(caminho))


def test_salva_texto_invisivel_ate_a_ultima_pagina(tmp_path):
    pdf = tmp_path / "volume.pdf"
    txt = tmp_path / "volume.txt"
    inicio = "O navio atravessou o oceano e encontrou uma ilha distante."
    fim = "Ao final da viagem os marinheiros voltaram para suas casas."
    digitalizacao(pdf, ["", inicio, "", fim])
    assert pdf_extract.salvar_texto_wikisource(pdf, txt)
    texto = txt.read_text(encoding="utf-8")
    assert texto.index(inicio) < texto.index(fim)


def test_recusa_digitalizacao_com_texto_so_na_introducao(tmp_path):
    pdf = tmp_path / "volume.pdf"
    txt = tmp_path / "volume.txt"
    digitalizacao(pdf, ["Uma breve noticia sobre a vida e a obra do escritor."] + [""] * 20)
    assert not pdf_extract.salvar_texto_wikisource(pdf, txt)
    assert not txt.exists()


def test_interrompe_sem_publicar_texto_parcial(tmp_path):
    pdf = tmp_path / "volume.pdf"
    txt = tmp_path / "volume.txt"
    digitalizacao(pdf, ["Primeira folha", "Segunda folha"])
    tarefa = Mock()
    tarefa.isActive.side_effect = [True, False]
    assert not pdf_extract.salvar_texto_wikisource(pdf, txt, tarefa)
    assert not txt.exists()
