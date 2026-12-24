"""A pontuação final não pode partir número ao meio."""
from text_normalizer import normalizar


def test_decimal_e_milhar_ficam_inteiros():
    for texto in ("São 2,5 milhões.", "Foram 3,14 vezes", "Tem 1.234,5 pontos", "Lei 8.112 de hoje"):
        assert normalizar(texto, "pt") == texto
    assert normalizar("It costs 1,234.5 today", "en") == "It costs 1,234.5 today"


def test_pontuacao_continua_ganhando_espaco():
    assert normalizar("Sim,claro.Vamos:já", "pt") == "Sim, claro. Vamos: já"
    assert normalizar("Em 1990,ele saiu", "pt") == "Em 1990, ele saiu"


def test_valores_em_reais_por_extenso():
    casos = {
        "R$ 2,5 milhões": "dois vírgula cinco milhões de reais",
        "R$ 10. Ele saiu.": "dez reais. Ele saiu.",
        "R$ 15 mil": "quinze mil reais",
        "R$ 1 mil": "mil reais",
        "R$ 2 milhões de reais": "dois milhões de reais",
        "R$ 15 mil reais": "quinze mil reais",
        "R$ 1,5 bi": "um vírgula cinco bilhão de reais",
        "R$ 3 mi": "três milhões de reais",
        "US$ 1.5 bilhão": "um vírgula cinco bilhão de dólares",
        "R$1 milhão": "um milhão de reais",
        "US$ 3 bilhões": "três bilhões de dólares",
        "R$ 1.000.000,00": "um milhão de reais",
        "R$ 0,50": "cinquenta centavos",
        "R$ 1,00": "um real",
        "R$ 30.00": "trinta reais",
        "£ 2": "duas libras",
        "R$ 1 milhão e meio": "um milhão e meio de reais",
        "R$ 10, R$ 20 e R$ 30": "dez reais, vinte reais e trinta reais",
    }
    for entrada, esperado in casos.items():
        assert normalizar(entrada, "pt-BR") == esperado, entrada


def test_valor_grande_por_extenso_e_fora_do_alcance_fica_em_digitos():
    assert normalizar("R$ 1.234.567,89", "pt-BR") == (
        "um milhão duzentos e trinta e quatro mil quinhentos e sessenta e sete reais e oitenta e nove centavos"
    )
    assert normalizar("R$ 1.234.567.890,00", "pt-BR") == "1234567890 reais"


def test_reais_antigos_com_cifrao():
    assert normalizar("1:700$000", "pt-BR") == "um conto e setecentos mil réis"
    assert normalizar("2:000$000", "pt-BR") == "dois contos de réis"
    assert normalizar("500$000", "pt-BR") == "quinhentos mil réis"
    assert normalizar("2$500", "pt-BR") == "dois mil e quinhentos réis"
    # "$500" sozinho segue como dólar; só vira réis se o texto tiver outro valor em réis
    assert normalizar("$500", "pt-BR") == "quinhentos dólares"
    assert normalizar("Custou 2$500 e $500.", "pt-BR") == "Custou dois mil e quinhentos réis e quinhentos réis."


def test_dolares_com_cifrao_continuam_dolares():
    assert normalizar("$ 50", "pt-BR") == "cinquenta dólares"
    assert normalizar("$10,50", "pt-BR") == "dez dólares e cinquenta centavos"
    assert normalizar("US$ 500", "pt-BR") == "quinhentos dólares"


def test_referencias_biblicas_leem_capitulo_e_versiculo():
    assert normalizar("João 3:16", "pt-BR") == "João três, dezesseis"
    assert normalizar("1 Coríntios 13:4", "pt-BR") == "primeira Coríntios treze, quatro"
    assert normalizar("Mateus 5:3-12", "pt-BR") == "Mateus cinco, três a doze"
    assert normalizar("2 Reis 4:1", "pt-BR") == "segundo Reis quatro, um"
    assert normalizar("Salmo 23:1", "pt-BR") == "Salmo vinte e três, um"
    assert normalizar("Mt 5:3; 1 Co 13:4", "pt-BR") == "Mateus cinco, três; primeira Coríntios treze, quatro"


def test_horas_e_nomes_de_pessoa_nao_viram_referencia():
    assert normalizar("Chegou às 7:45", "pt-BR") == "Chegou às sete horas e quarenta e cinco minutos"
    assert normalizar("Marcos chegou às 3:15", "pt-BR") == "Marcos chegou às três horas e quinze minutos"
    assert normalizar("Saiu com João 10:30 da manhã", "pt-BR") == "Saiu com João dez horas e trinta minutos da manhã"
    assert normalizar("Encontrei Pedro 12:00.", "pt-BR") == "Encontrei Pedro doze horas."
    assert normalizar("Ele chamou João. 3:15 era a hora.", "pt-BR") == (
        "Ele chamou João. três horas e quinze minutos era a hora."
    )
    assert normalizar("Capítulo 1 Daniel 3:15", "pt-BR") == "Capítulo um Daniel três, quinze"
    assert ", quinze" not in normalizar("Os 3:15 minutos", "pt-BR")
    assert normalizar("Às 10 João 3:16", "pt-BR") == "Às 10 João três, dezesseis"


def test_frases_com_moeda_e_referencia_mantem_pontuacao():
    casos = {
        "Ele pagou R$ 10. Ele saiu.": "Ele pagou dez reais. Ele saiu.",
        "Custou R$ 1.234,56.": "Custou mil duzentos e trinta e quatro reais e cinquenta e seis centavos.",
        "Valeu R$ 10, R$ 20 e R$ 30.": "Valeu dez reais, vinte reais e trinta reais.",
        "Leia João 3:16.": "Leia João três, dezesseis.",
        "Ganhou US$ 3 bilhões.": "Ganhou três bilhões de dólares.",
    }
    for entrada, esperado in casos.items():
        assert normalizar(entrada, "pt-BR") == esperado
