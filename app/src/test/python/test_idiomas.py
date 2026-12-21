"""Confere os recursos traduzíveis sem depender do SDK Android."""
import re
from pathlib import Path
from xml.etree import ElementTree as ET

import pytest

RES = Path(__file__).resolve().parents[2] / "main" / "res"
FORMATO = re.compile(
    r"%(?:([1-9]\d*)\$)?([-#+0,(<]*)\d*(?:\.\d+)?"
    r"([tT][a-zA-Z]|[bBhHsScCdoxXeEfgGaA%n])"
)


def argumentos(texto):
    tipos = set()
    ultimo = implicito = 0
    for indice, flags, tipo in FORMATO.findall(texto):
        if tipo in ("%", "n"):
            continue
        if indice:
            ultimo = int(indice)
        elif "<" not in flags:
            implicito += 1
            ultimo = implicito
        tipos.add((ultimo, tipo.lower()))
    return sorted(tipos)


def carregar(pasta):
    recursos = {}
    for arquivo in sorted(pasta.glob("strings*.xml")):
        for elemento in ET.parse(arquivo).getroot():
            if elemento.tag not in ("string", "plurals"):
                continue
            chave = (elemento.tag, elemento.attrib["name"])
            assert chave not in recursos, f"{arquivo}: duplicado {chave}"
            recursos[chave] = elemento
    return recursos


def assinatura(item, recursos, contexto, vistos=()):
    texto = "".join(item.itertext()).strip()
    if item.get("formatted") == "false":
        return []
    if texto.startswith("@string/"):
        nome = texto.split("/", 1)[1]
        alvo = recursos.get(("string", nome))
        assert alvo is not None and nome not in vistos, f"{contexto}: referência inválida {texto}"
        return assinatura(alvo, recursos, contexto, vistos + (nome,))
    return argumentos(texto)


def variantes(elemento, recursos, contexto):
    if elemento.tag == "string":
        return {"other": assinatura(elemento, recursos, contexto)}
    itens = {}
    for item in elemento.findall("item"):
        quantidade = item.attrib["quantity"]
        assert quantidade not in itens, f"{contexto}: {quantidade} duplicado"
        itens[quantidade] = (
            [] if elemento.get("formatted") == "false" else assinatura(item, recursos, contexto)
        )
    assert "other" in itens, f"{contexto}: falta other"
    return itens


def conferir(base, traducao, idioma):
    erros = []
    resolvidos = {**base, **traducao}
    for chave in sorted(base.keys() | traducao.keys()):
        contexto = f"{idioma} {chave[0]}/{chave[1]}"
        original = base.get(chave)
        local = traducao.get(chave)
        if original is None:
            erros.append(f"{contexto}: sem original")
        elif original.get("translatable") == "false":
            continue
        elif local is None:
            erros.append(f"{contexto}: tradução ausente")
        else:
            esperado = variantes(original, base, f"en {chave}")
            atual = variantes(local, resolvidos, contexto)
            for quantidade, tipos in atual.items():
                referencia = esperado.get(quantidade, esperado["other"])
                if tipos != referencia:
                    erros.append(f"{contexto} {quantidade}: esperado {referencia}, recebido {tipos}")
    assert not erros, "\n".join(erros)


@pytest.mark.parametrize("idioma", ["pt", "es"])
def test_textos_do_app(idioma):
    base = carregar(RES / "values")
    assert base
    conferir(base, carregar(RES / f"values-{idioma}"), idioma)


def amostra(texto):
    return {("string", "voz"): ET.fromstring(f'<string name="voz">{texto}</string>')}


@pytest.mark.parametrize("texto", ["%1$s %2$s", "%1$s", "%1$s %3$d"])
def test_indica_tipo_indice_ou_argumento_ausente(texto):
    with pytest.raises(AssertionError, match="pt string/voz.*esperado"):
        conferir(amostra("%1$s %2$d"), amostra(texto), "pt")


def test_reordenacao_referencia_e_percentual():
    base = amostra("%1$s\n%2$.1f%%")
    local = amostra("@string/modelo")
    base["string", "modelo"] = ET.fromstring(
        '<string name="modelo" translatable="false">%2$f%% %1$s</string>'
    )
    conferir(base, local, "es")
    assert argumentos("100% local %% %n %s %d") == [(1, "s"), (2, "d")]
    assert assinatura(ET.fromstring('<string formatted="false">%d</string>'), {}, "") == []


def test_plural_com_quantidades_locais():
    chave = ("plurals", "livros")
    base = {chave: ET.fromstring('<plurals><item quantity="other">%d books</item></plurals>')}
    itens = ET.fromstring('<plurals><item quantity="one">%d livro</item></plurals>')
    with pytest.raises(AssertionError, match="falta other"):
        conferir(base, {chave: itens}, "pt")
    ET.SubElement(itens, "item", quantity="other").text = "%d livros"
    conferir(base, {chave: itens}, "pt")
    itens[0].text = "%s livro"
    with pytest.raises(AssertionError, match="pt plurals/livros one"):
        conferir(base, {chave: itens}, "pt")


def test_recursos_em_arquivos_distintos(tmp_path):
    (tmp_path / "strings.xml").write_text(
        '<resources><string name="voz">Voice</string></resources>', encoding="utf-8"
    )
    (tmp_path / "strings_extra.xml").write_text(
        '<resources><string name="livro">Book</string></resources>', encoding="utf-8"
    )
    base = carregar(tmp_path)
    with pytest.raises(AssertionError, match="es string/livro: tradução ausente"):
        conferir(base, amostra("Voz"), "es")
    with pytest.raises(AssertionError, match="es string/livro: sem original"):
        conferir(amostra("Voice"), base, "es")
