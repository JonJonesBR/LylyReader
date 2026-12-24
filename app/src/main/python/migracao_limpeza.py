"""
migracao_limpeza.py - Leva índices de parágrafo (marcadores, destaques, posição) de uma versão antiga da limpeza
para a versão atual (smart_cleaner.VERSAO_LIMPEZA).

Limpa o texto bruto com a versão antiga e com a atual e liga cada parágrafo antigo ao novo: o mapa é exato
porque a limpeza devolve uma saída por parágrafo bruto (vazios são descartados depois). Parágrafo que não existe
no novo vai para o próximo que existe; se não houver, para o último. "exatos" diz, por parágrafo antigo, se o
mesmo parágrafo bruto existe no novo (só nesse caso as falas e os destaques são levados com precisão).

Offsets de destaque chegam e voltam em unidades UTF-16 (como o Kotlin conta); o miolo é calculado em code points.

Chamado pelo MigracaoDaLimpeza.kt. Nunca apaga item: sem correspondência, o destaque cobre o parágrafo todo.
"""
import bisect
import difflib
import json
from typing import Any, Callable, Dict, List, Optional, Tuple

import limpeza_v1
import limpeza_v2
import smart_cleaner

# Limpezas congeladas por versão. A atual não entra aqui: é a de smart_cleaner.py.
_LIMPEZAS_ANTIGAS: Dict[int, Callable[..., Tuple[List[str], int]]] = {
    1: limpeza_v1.smart_clean_paragraphs_for_tts,
    2: limpeza_v2.smart_clean_paragraphs_for_tts,
}

# Miolo diferente maior que isto não passa pelo difflib (custo quadrático): vira um bloco "replace".
_LIMITE_MIOLO = 3000
# Abaixo desta semelhança, o parágrafo mudou demais e o destaque cobre o parágrafo novo inteiro.
_SEMELHANCA_MINIMA = 0.5

Operacao = Tuple[str, int, int, int, int]


def _saida_por_paragrafo(paragrafos, formato, idioma, blacklist, limpeza) -> List[Tuple[int, str]]:
    """(índice bruto, texto) de cada parágrafo que sobra depois da limpeza, na ordem."""
    limpos, _ = limpeza(paragrafos, formato, idioma, blacklist)
    return [(indice, texto.strip()) for indice, texto in enumerate(limpos) if texto.strip()]


def _destino(indice_bruto: int, novos_brutos: List[int]) -> int:
    """Índice no texto novo do parágrafo bruto: o próprio, ou o próximo que existe, ou o último."""
    if not novos_brutos:
        return 0
    posicao = bisect.bisect_left(novos_brutos, indice_bruto)
    return posicao if posicao < len(novos_brutos) else len(novos_brutos) - 1


def _unidades_utf16(caractere: str) -> int:
    return 2 if ord(caractere) > 0xFFFF else 1


def _de_utf16_para_codepoint(texto: str, posicao: int) -> int:
    """Offset em unidades UTF-16 (contagem do Kotlin) para o índice de code point do Python."""
    unidades = 0
    for indice, caractere in enumerate(texto):
        if unidades >= posicao:
            return indice
        unidades += _unidades_utf16(caractere)
    return len(texto)


def _de_codepoint_para_utf16(texto: str, indice: int) -> int:
    """O inverso de _de_utf16_para_codepoint: índice de code point para unidades UTF-16."""
    return sum(_unidades_utf16(caractere) for caractere in texto[:indice])


def _prefixo_comum(antigo: str, novo: str) -> int:
    limite = min(len(antigo), len(novo))
    tamanho = 0
    while tamanho < limite and antigo[tamanho] == novo[tamanho]:
        tamanho += 1
    return tamanho


def _sufixo_comum(antigo: str, novo: str) -> int:
    limite = min(len(antigo), len(novo))
    tamanho = 0
    while tamanho < limite and antigo[-1 - tamanho] == novo[-1 - tamanho]:
        tamanho += 1
    return tamanho


def _alinhamento(antigo: str, novo: str) -> List[Operacao]:
    """Operações (tag, i1, i2, j1, j2) entre os dois textos. Prefixo e sufixo iguais saem do difflib."""
    if antigo == novo:
        return [("equal", 0, len(antigo), 0, len(novo))]
    prefixo = _prefixo_comum(antigo, novo)
    sufixo = _sufixo_comum(antigo[prefixo:], novo[prefixo:])
    fim_antigo = len(antigo) - sufixo
    fim_novo = len(novo) - sufixo
    operacoes: List[Operacao] = [("equal", 0, prefixo, 0, prefixo)] if prefixo else []
    miolo_antigo = antigo[prefixo:fim_antigo]
    miolo_novo = novo[prefixo:fim_novo]
    if len(miolo_antigo) > _LIMITE_MIOLO or len(miolo_novo) > _LIMITE_MIOLO:
        operacoes.append(("replace", prefixo, fim_antigo, prefixo, fim_novo))
    else:
        comparador = difflib.SequenceMatcher(None, miolo_antigo, miolo_novo, autojunk=False)
        for tag, i1, i2, j1, j2 in comparador.get_opcodes():
            operacoes.append((tag, i1 + prefixo, i2 + prefixo, j1 + prefixo, j2 + prefixo))
    if sufixo:
        operacoes.append(("equal", fim_antigo, len(antigo), fim_novo, len(novo)))
    return operacoes


def _semelhanca(operacoes: List[Operacao], tamanho_antigo: int, tamanho_novo: int) -> float:
    total = tamanho_antigo + tamanho_novo
    if total == 0:
        return 1.0
    iguais = sum(i2 - i1 for tag, i1, i2, _, _ in operacoes if tag == "equal")
    return 2.0 * iguais / total


def _mapear_borda(operacoes: List[Operacao], posicao: int, fim: bool) -> Tuple[int, bool]:
    """Offset do texto antigo para o novo. Devolve (posição, se a borda caiu num trecho alterado).

    Início usa i1 <= pos < i2; fim usa i1 < pos <= i2. Assim, uma borda encostada num trecho inserido não o engole.
    """
    for tag, i1, i2, j1, j2 in operacoes:
        dentro = (i1 < posicao <= i2) if fim else (i1 <= posicao < i2)
        if dentro:
            if tag == "equal":
                return j1 + (posicao - i1), False
            return (j2 if fim else j1), True
    return (operacoes[-1][4] if operacoes else 0), True


def _span_no_novo(antigo: str, inicio: int, fim: int, novo: str,
                  operacoes: List[Operacao], confiavel: bool) -> Tuple[int, int]:
    """Intervalo (code points) do destaque no texto novo.

    Só alarga até a palavra quando a borda caiu em trecho alterado.
    """
    inicio = min(max(inicio, 0), len(antigo))
    fim = min(max(fim, inicio), len(antigo))
    if not confiavel:
        return 0, len(novo)
    if antigo == novo:
        return inicio, fim
    if fim <= inicio:
        return 0, len(novo)
    ini, borda_ini = _mapear_borda(operacoes, inicio, fim=False)
    fim_novo, borda_fim = _mapear_borda(operacoes, fim, fim=True)
    if borda_ini:
        while ini > 0 and novo[ini - 1].isalnum():
            ini -= 1
    if borda_fim:
        while fim_novo < len(novo) and novo[fim_novo].isalnum():
            fim_novo += 1
    if fim_novo <= ini:
        return 0, len(novo)
    return ini, fim_novo


def _reescalar(posicao: int, total_salvo: int, total_atual: int) -> int:
    """Mesma regra de reescalarPosicaoLeitura (ReescalaPosicaoLeitura.kt): índice a índice, arredondado."""
    if posicao < 0 or total_salvo <= 0 or total_atual <= 0 or total_salvo == total_atual:
        return posicao
    if total_salvo == 1:
        return 0
    maximo_salvo = total_salvo - 1
    maximo_atual = total_atual - 1
    limitada = min(max(posicao, 0), maximo_salvo)
    nova = (limitada * maximo_atual + maximo_salvo // 2) // maximo_salvo
    return min(max(nova, 0), maximo_atual)


def _indice_antigo(indice: int, quantidade_antigos: int, total_salvo: int) -> int:
    """Índice do item no texto antigo. Só reescala quando o total salvo é de outra divisão (total_salvo > 0)."""
    if total_salvo > 0 and total_salvo != quantidade_antigos:
        indice = _reescalar(indice, total_salvo, quantidade_antigos)
    return min(max(indice, 0), quantidade_antigos - 1)


def _alinhamento_do(indice_antigo: int, antigos: List[str], novos: List[str], mapa: List[int],
                    cache: Dict[int, Tuple[List[Operacao], float]]) -> Tuple[List[Operacao], float]:
    """Alinhamento e semelhança do parágrafo, calculados uma vez e reaproveitados entre os destaques."""
    if indice_antigo not in cache:
        antigo = antigos[indice_antigo]
        novo = novos[mapa[indice_antigo]]
        operacoes = _alinhamento(antigo, novo)
        cache[indice_antigo] = (operacoes, _semelhanca(operacoes, len(antigo), len(novo)))
    return cache[indice_antigo]


def _migrar_item(item: Dict[str, Any], antigos: List[str], novos: List[str], mapa: List[int],
                 exatos: List[bool], total_salvo: int,
                 cache: Dict[int, Tuple[List[Operacao], float]]) -> Dict[str, Any]:
    """Um marcador (inicio = fim = 0) ou destaque no texto novo. Sempre devolve o item."""
    identificador = item["id"]
    if not novos or not antigos:
        return {"id": identificador, "indice": 0, "inicio": 0, "fim": 0, "trecho": ""}
    inicio = int(item.get("inicio", 0))
    fim = int(item.get("fim", 0))
    indice_antigo = _indice_antigo(int(item.get("indice", 0)), len(antigos), total_salvo)
    indice_novo = mapa[indice_antigo]
    if inicio == 0 and fim == 0:
        return {"id": identificador, "indice": indice_novo, "inicio": 0, "fim": 0, "trecho": ""}
    antigo = antigos[indice_antigo]
    novo = novos[indice_novo]
    operacoes, semelhanca = _alinhamento_do(indice_antigo, antigos, novos, mapa, cache)
    confiavel = exatos[indice_antigo] and semelhanca >= _SEMELHANCA_MINIMA
    ini, fim_novo = _span_no_novo(
        antigo,
        _de_utf16_para_codepoint(antigo, inicio),
        _de_utf16_para_codepoint(antigo, fim),
        novo,
        operacoes,
        confiavel,
    )
    return {
        "id": identificador,
        "indice": indice_novo,
        "inicio": _de_codepoint_para_utf16(novo, ini),
        "fim": _de_codepoint_para_utf16(novo, fim_novo),
        "trecho": novo[ini:fim_novo],
    }


def migrar(
    paragrafos: List[str],
    formato: str,
    idioma: str,
    blacklist: Any,
    versao_antiga: int,
    itens: List[Dict[str, Any]],
    total_salvo: int = 0,
    limpeza_atual: Optional[Callable[..., Tuple[List[str], int]]] = None,
    limpeza_antiga: Optional[Callable[..., Tuple[List[str], int]]] = None,
) -> Dict[str, Any]:
    """Versão sem JSON (para os testes): ver migrar_json. total_salvo 0 = desconhecido (sem reescalar)."""
    antiga = limpeza_antiga or _LIMPEZAS_ANTIGAS.get(int(versao_antiga))
    if antiga is None:
        raise ValueError(f"Versão de limpeza sem migração: {versao_antiga}")
    atual = limpeza_atual or smart_cleaner.smart_clean_paragraphs_for_tts

    entradas_antigas = _saida_por_paragrafo(paragrafos, formato, idioma, blacklist, antiga)
    entradas_novas = _saida_por_paragrafo(paragrafos, formato, idioma, blacklist, atual)
    antigos = [texto for _, texto in entradas_antigas]
    novos = [texto for _, texto in entradas_novas]
    novos_brutos = [indice for indice, _ in entradas_novas]
    conjunto_novos = set(novos_brutos)
    mapa = [_destino(indice, novos_brutos) for indice, _ in entradas_antigas]
    exatos = [indice in conjunto_novos for indice, _ in entradas_antigas]
    cache: Dict[int, Tuple[List[Operacao], float]] = {}

    return {
        "antigos": antigos,
        "novos": novos,
        "mapa": mapa,
        "exatos": exatos,
        "itens": [_migrar_item(item, antigos, novos, mapa, exatos, total_salvo, cache) for item in itens],
    }


def migrar_json(paragrafos_json: str, formato: str, idioma: str, blacklist_json: str,
                versao_antiga: int, itens_json: str, total_salvo: int = 0) -> str:
    """Ponte com o Kotlin: tudo entra e sai como JSON em texto."""
    paragrafos = json.loads(paragrafos_json)
    blacklist = json.loads(blacklist_json) if blacklist_json else []
    itens = json.loads(itens_json) if itens_json else []
    resultado = migrar(paragrafos, formato, idioma, blacklist, versao_antiga, itens, total_salvo)
    return json.dumps(resultado, ensure_ascii=False)
