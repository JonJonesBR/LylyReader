import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).parents[2] / "main" / "python"))
from narration_normalizer import limpar_para_tela  # noqa: E402
from text_normalizer import normalizar  # noqa: E402
from referencia_narracao import carregar_casos, gerar  # noqa: E402
from test_extracao_formatos_exoticos import _paragrafos  # noqa: E402


def utf16(texto):
    return len(texto.encode("utf-16-le")) // 2


def validar_limites(caso):
    dados = caso["texto"].encode("utf-16-le")
    cursor = 0
    for intervalo in caso["limites_utf16"].split(","):
        inicio, fim = map(int, intervalo.split("-"))
        assert cursor <= inicio < fim <= len(dados) // 2
        assert dados[cursor * 2:inicio * 2].decode("utf-16-le").strip(" ") == ""
        assert dados[inicio * 2:fim * 2].decode("utf-16-le")
        cursor = fim
    assert dados[cursor * 2:].decode("utf-16-le").strip(" ") == ""


def test_casos_tem_cobertura_ordenada_e_variacoes():
    casos = carregar_casos()
    assert len({c["id"] for c in casos}) == len(casos)
    for grupo in "RDTJNX":
        assert sum(c["id"].startswith(grupo) for c in casos) >= 3
    for caso in casos:
        assert caso["idioma"] in ("pt", "en", "es")
        assert caso["normalizacao"] == "espacos_entre_blocos"
        assert caso["roteiro"]
        validar_limites(caso)
    longo = next(c for c in casos if c["id"] == "F3")
    assert utf16(longo["texto"]) > 120
    assert all(s in longo["texto"] for s in ("INICIO", "SENTINELA", "FIM"))
    assert not next(c for c in casos if c["id"] == "F2")["texto"].endswith(".")
    fronteira = next(c for c in casos if c["id"] == "F4")
    assert "😀," in fronteira["texto"] and "e\u0301" in fronteira["texto"]
    frase = next(c for c in casos if c["id"] == "F6")
    assert "😀! Cafe\u0301" in frase["texto"] and len(frase["limites_utf16"].split(",")) == 2


def test_limite_alterado_falha():
    caso = dict(carregar_casos()[0], limites_utf16="0-1")
    with pytest.raises(AssertionError):
        validar_limites(caso)


def test_normalizadores_aceitam_os_casos_e_respeitam_idioma():
    for caso in carregar_casos():
        assert limpar_para_tela(caso["texto"]).strip(), caso["id"]
        assert normalizar(caso["texto"], caso["idioma"]).strip(), caso["id"]
    estrangeiro = next(c for c in carregar_casos() if c["id"] == "X4")["texto"]
    # A conversão para abreviação e medida é da fala: a tela deixa "Dr." e "km" como estão.
    assert "doutor" not in limpar_para_tela(estrangeiro).lower()
    assert "doutor" in normalizar(estrangeiro, "pt").lower()
    assert "doutor" not in normalizar(estrangeiro, "es").lower()
    assert "quilômetros" not in normalizar(estrangeiro, "es").lower()
    ingles = next(c for c in carregar_casos() if c["id"] == "X1")["texto"]
    assert "chapter four" in normalizar(ingles, "en")
    assert "quatro" not in normalizar(ingles, "en")


def test_livro_sintetico_tem_quatro_capitulos_e_repeticoes_distintas(tmp_path):
    txt, epub = gerar(tmp_path, 2)
    assert "Rodada 1 caso R1" in txt.read_text(encoding="utf-8")
    assert "Rodada 2 caso R1" in txt.read_text(encoding="utf-8")
    paragrafos, resultado = _paragrafos(epub)
    assert len(resultado["capitulos"]) == 4
    assert [c["titulo"] for c in resultado["capitulos"]] == [f"Capítulo {i}" for i in range(1, 5)]
    assert {p["capitulo_idx"] for p in resultado["paragrafos"]} == set(range(4))
    assert any("Rodada 1 caso R1" in p for p in paragrafos)
    assert any("Rodada 2 caso R1" in p for p in paragrafos)
    _, resultado_txt = _paragrafos(txt)
    assert [c["titulo"] for c in resultado_txt["capitulos"]] == [f"Capítulo {i}" for i in range(1, 5)]
    for indice in range(4):
        partes = [p["texto"] for p in resultado["paragrafos"] if p["capitulo_idx"] == indice]
        assert f"caso H{indice + 1}A" in partes[0]
        assert f"caso H{indice + 1}B" in partes[1]
