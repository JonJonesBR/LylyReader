"""Distribui classes inteiras. A última parte roda o complemento pelo AndroidJUnitRunner."""
import re
from pathlib import Path

# Segundos por método, arredondados dos XMLs da execução 50439727654.
# Classes novas usam a média da suíte. O orquestrador gasta mais ~2 s por processo.
SEGUNDOS = {
    "TelaPequenaNoAparelhoTest": 30,
    "PaginasNoAparelhoTest": 18,
    "SelecaoComGuiadaTest": 15,
    "BarrasRecolhidasNoAparelhoTest": 19,
    "SelecaoSoLerTest": 12,
    "GuiadaNoAparelhoTest": 13,
    "CapitulosNoAparelhoTest": 23,
    "AparenciaQuatroTemasNoAparelhoTest": 20,
    "PiscarDaGuiadaTest": 14,
    "DefinirNoAparelhoTest": 17,
    "FocoNoFlingTest": 12,
    "SelecaoAlemDaPaginaNoAparelhoTest": 12,
    "ConversaoAudiobookNoAparelhoTest": 9,
    "SelecaoTrechoLidoClaroTest": 8,
    "AudiobooksVazioPaisagemNoAparelhoTest": 7,
    "LeitorNoAparelhoTest": 5,
    "SupertonicNativoTest": 1,
}


def distribuir(total):
    # Reconhece o padrão atual (uma classe Kotlin por arquivo). O runner descobre
    # outros formatos, inclusive Java, na última parte, sem depender desta leitura.
    classes = {}
    for arquivo in Path("app/src/androidTest").rglob("*.kt"):
        fonte = arquivo.read_text(encoding="utf-8")
        pacote = re.search(r"^package ([\w.]+)", fonte, re.M)
        metodos = re.findall(r"^\s*@Test\s+fun (\w+)\(", fonte, re.M)
        if pacote and metodos and re.search(rf"^class {re.escape(arquivo.stem)}\b", fonte, re.M):
            classes[f"{pacote[1]}.{arquivo.stem}"] = metodos

    def peso(classe):
        return (SEGUNDOS.get(classe.split(".")[-1], 17) + 2) * len(classes[classe])

    if not 1 <= total <= len(classes):
        raise ValueError("Número de partes incompatível com as classes de teste")
    partes = [{} for _ in range(total)]
    tempos = [0] * total
    for classe in sorted(classes, key=lambda c: (-peso(c), c)):
        indice = tempos.index(min(tempos))
        partes[indice][classe] = classes[classe]
        tempos[indice] += peso(classe)
    return partes


def argumento(partes, numero):
    if not 1 <= numero <= len(partes):
        raise ValueError("Parte inválida")
    if numero == len(partes):
        return "notClass=" + ",".join(c for parte in partes[:-1] for c in parte)
    return "class=" + ",".join(partes[numero - 1])


if __name__ == "__main__":
    import sys

    print(argumento(distribuir(int(sys.argv[1])), int(sys.argv[2])))
