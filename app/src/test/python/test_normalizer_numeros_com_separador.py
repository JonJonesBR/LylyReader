"""A pontuação final não pode partir número ao meio."""
from text_normalizer import normalizar


def test_decimal_e_milhar_ficam_inteiros():
    for texto in ("São 2,5 milhões.", "Foram 3,14 vezes", "Tem 1.234,5 pontos", "Lei 8.112 de hoje"):
        assert normalizar(texto, "pt") == texto
    assert normalizar("It costs 1,234.5 today", "en") == "It costs 1,234.5 today"


def test_pontuacao_continua_ganhando_espaco():
    assert normalizar("Sim,claro.Vamos:já", "pt") == "Sim, claro. Vamos: já"
    assert normalizar("Em 1990,ele saiu", "pt") == "Em 1990, ele saiu"
