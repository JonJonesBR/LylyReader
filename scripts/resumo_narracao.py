"""Resume localmente uma rodada do diagnóstico de narração."""

from __future__ import annotations

import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import re
from statistics import median
import sys


LIMITE_BYTES = 400_000
CENARIOS = ("S1", "S2", "S3", "S4", "S5")
TIPOS_A02 = {"primeira", "salto_capitulo", "paragrafo", "capitulo", "desconhecida"}
ORIGENS = {"direta", "pronto", "esperou-prefetch"}
METRICAS = ("intervalo_ms", "pausa_ms", "excesso_ms")
EVENTOS_DE_MEDIDA = {"guiada.transicao", "guiada.intervalo_v3"}
EVENTOS_DA_RODADA = EVENTOS_DE_MEDIDA | {"guiada.config", "guiada.inicio"}
LINHA = re.compile(
    r"(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]\.[0-9]{3} "
    r"p(?P<pid>[0-9]+) (?P<evento>[a-zA-Z0-9_.-]+) (?P<campos>.*) \| .*"
)
CAMPO = re.compile(r'([a-zA-Z_][a-zA-Z0-9_]*)=("[^"]*"|[^"\s]\S*|)(?: +|$)')
INTEIRO = re.compile(r"[0-9]{1,19}")
MAX_LONG = (1 << 63) - 1


def ler_campos(corpo, aceitos):
    campos = {}
    posicao = 0
    while posicao < len(corpo):
        encontrado = CAMPO.match(corpo, posicao)
        if encontrado is None:
            raise ValueError
        chave, valor = encontrado.groups()
        if chave in aceitos:
            if chave in campos:
                raise ValueError
            campos[chave] = valor
        posicao = encontrado.end()
    return campos


def milissegundos(valor):
    if not INTEIRO.fullmatch(valor):
        raise ValueError
    numero = int(valor)
    if numero > MAX_LONG:
        raise ValueError
    return numero


def ler_medida(evento, corpo):
    if evento == "guiada.intervalo_v3":
        campos = ler_campos(corpo, {"intervalo_ms", "pausa_prevista_ms", "excesso_ms"})
        tipo, origem = "oracao", None
        pausa = milissegundos(campos["pausa_prevista_ms"])
    else:
        campos = ler_campos(corpo, {"tipo", "origem", *METRICAS})
        tipo, origem = campos["tipo"], campos["origem"]
        if tipo not in TIPOS_A02 or origem not in ORIGENS:
            raise ValueError
        pausa = None if campos["pausa_ms"] == "-" else milissegundos(campos["pausa_ms"])
        if tipo in {"primeira", "salto_capitulo"} and pausa is not None:
            raise ValueError
    intervalo = milissegundos(campos["intervalo_ms"])
    excesso = milissegundos(campos["excesso_ms"]) if "excesso_ms" in campos else None
    if excesso != (None if pausa is None else max(0, intervalo - pausa)):
        raise ValueError
    return (tipo, origem), (intervalo, pausa, excesso)


def estatisticas(valores):
    ordenados = sorted(v for v in valores if v is not None)
    n = len(ordenados)
    return {
        "n": n,
        "min": ordenados[0] if n else None,
        "mediana": median(ordenados) if n else None,
        "p95": ordenados[(95 * n + 99) // 100 - 1] if n >= 20 else None,
        "max": ordenados[-1] if n else None,
    }


def resultado(cenario, rodada, descartes, medidas=None, inicio_visto=False):
    grupos = []
    if medidas is not None:
        for (tipo, origem), amostras in sorted(medidas.items()):
            grupo = {"tipo": tipo, "origem": origem}
            for indice, metrica in enumerate(METRICAS):
                grupo[metrica] = estatisticas(amostra[indice] for amostra in amostras)
            grupos.append(grupo)
    return {
        "cenario": cenario,
        "rodada": rodada,
        "valida": medidas is not None,
        "inicio_visto": inicio_visto,
        "n_validas": sum(grupo["intervalo_ms"]["n"] for grupo in grupos),
        "descartes": dict(sorted(descartes.items())),
        "grupos": grupos,
    }


def resumir(linhas, cenario, rodada):
    """Lê uma captura binária de uma rodada, sem mesclar nem ordenar eventos por horário."""
    descartes = Counter()
    medidas = defaultdict(list)
    vistas = set()
    pid_da_guiada = None
    total_bytes = 0
    configurada = primeira = False
    inicios_legados = 0
    invalida = None
    for bruta in linhas:
        total_bytes += len(bruta)
        if total_bytes > LIMITE_BYTES:
            invalida = "limite_de_bytes"
            break
        if not bruta.endswith(b"\n"):
            invalida = "arquivo_truncado"
            break
        try:
            texto = bruta.decode("utf-8")
        except UnicodeDecodeError:
            descartes["linha_invalida"] += 1
            continue
        texto = texto.removesuffix("\n").removesuffix("\r")
        linha = LINHA.fullmatch(texto)
        if linha is None:
            descartes["linha_invalida"] += 1
            continue
        pid, evento, corpo = linha.groups()
        if evento not in EVENTOS_DA_RODADA:
            continue
        if pid_da_guiada is not None and pid != pid_da_guiada:
            invalida = "sessoes_misturadas"
            break
        pid_da_guiada = pid
        if texto in vistas:
            invalida = "linha_duplicada"
            break
        vistas.add(texto)

        if evento == "guiada.config":
            if configurada:
                invalida = "sessoes_misturadas"
                break
            configurada = True
        elif evento == "guiada.inicio":
            # O contador legado também começa do zero em avanços automáticos.
            inicios_legados += 1
        else:
            try:
                grupo, amostra = ler_medida(evento, corpo)
            except (ValueError, KeyError):
                descartes["campos_invalidos"] += 1
                continue
            if grupo[0] == "primeira":
                if primeira:
                    invalida = "sessoes_misturadas"
                    break
                primeira = True
            medidas[grupo].append(amostra)
    if invalida is not None:
        descartes[invalida] += 1
        return resultado(cenario, rodada, descartes)
    if inicios_legados and all(tipo == "oracao" for tipo, _ in medidas):
        descartes["legado_sem_transicao"] = inicios_legados
    return resultado(cenario, rodada, descartes, medidas, inicio_visto=configurada or primeira)


class Argumentos(argparse.ArgumentParser):
    def error(self, _mensagem):
        # As mensagens padrão do argparse podem conter caminhos e argumentos livres.
        self.exit(2, "Argumentos inválidos. Consulte --help.\n")


def numero_da_rodada(valor):
    if not re.fullmatch(r"[1-9][0-9]{0,8}", valor):
        raise argparse.ArgumentTypeError("rodada inválida")
    return int(valor)


def main(argv=None):
    parser = Argumentos(
        allow_abbrev=False,
        formatter_class=argparse.RawDescriptionHelpFormatter,
        description="Gera JSON agregado, sem conteúdo do log nem identificadores do aparelho.",
        epilog=(
            "Exemplo:\n"
            "  python3 scripts/resumo_narracao.py --cenario S2 --rodada 1 lyly_error_diag_sintese.txt\n\n"
            "Use uma captura nova e curta por rodada. Comece com o diagnóstico vazio,\n"
            "faça uma sessão de leitura e exporte uma cópia do arquivo ao terminar.\n"
            "O arquivo tem limite de 400.000 bytes e a rotação do app corta linhas\n"
            "inteiras sem sinalizar o corte. O utilitário rejeita arquivos acima do limite,\n"
            "mesmo antes da rotação. Descarte capturas que passaram pela rotação.\n"
            "inicio_visto indica configuração ou primeiro início presente no arquivo.\n"
            "Os registros não identificam todas as sessões do mesmo processo. Não concatene\n"
            "capturas. Apenas o evento explícito da A02 conta como primeiro início.\n"
            "Uma rodada inválida devolve JSON sem medidas e código de saída 1."
        ),
    )
    parser.add_argument("log", type=Path, help="cópia local do arquivo de uma única rodada")
    parser.add_argument("--cenario", choices=CENARIOS, required=True)
    parser.add_argument("--rodada", type=numero_da_rodada, required=True)
    args = parser.parse_args(argv)
    try:
        with args.log.open("rb") as arquivo:
            linhas = iter(lambda: arquivo.readline(LIMITE_BYTES + 1), b"")
            resumo = resumir(linhas, args.cenario, args.rodada)
    except (OSError, ValueError):
        resumo = resultado(args.cenario, args.rodada, {"leitura_falhou": 1})
    print(json.dumps(resumo, ensure_ascii=False))
    return 0 if resumo["valida"] else 1


if __name__ == "__main__":
    sys.exit(main())
