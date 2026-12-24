package com.jonjonesbr.audiobookgen.domain

import org.json.JSONObject

/**
 * Versão da limpeza do texto que gerou os índices de parágrafo (posição, marcadores, destaques e personagens).
 * Tem de bater com VERSAO_LIMPEZA em smart_cleaner.py (teste: VersaoDaLimpezaTest). Ao subir a versão, a migração
 * (MigracaoDaLimpeza) leva para a nova os dados guardados na antiga.
 */
const val VERSAO_DA_LIMPEZA = 1

/** Campo de versão nos JSON de marcador, destaque e backup. Ausente = 1 (dado de antes da versão). */
const val CHAVE_VERSAO_LIMPEZA_JSON = "limpeza"

/** Prefixos dos ids enviados ao Python, para separar marcadores e destaques na mesma chamada. */
const val PREFIXO_ID_MARCADOR = "m:"
const val PREFIXO_ID_DESTAQUE = "d:"

/** Versão gravada num item salvo ou importado de backup; dado sem o campo (ou inválido) vale 1. */
fun versaoDoJson(json: JSONObject): Int = json.optInt(CHAVE_VERSAO_LIMPEZA_JSON, 1).coerceAtLeast(1)

/**
 * Versões antigas (em ordem) que a migração precisa percorrer: a da posição do livro ([versaoDoLivro], null sem
 * posição), a dos personagens ([versaoPersonagens], null sem dados de personagem) e a de cada item. Versão igual ou
 * maior que a atual não entra; por isso um backup antigo restaurado num livro atualizado só move os seus itens.
 */
fun versoesAMigrar(
    versaoDoLivro: Int?,
    versaoPersonagens: Int?,
    versoesDosItens: List<Int>,
    atual: Int = VERSAO_DA_LIMPEZA,
): List<Int> =
    (listOfNotNull(versaoDoLivro, versaoPersonagens) + versoesDosItens).filter { it < atual }.distinct().sorted()

/**
 * Item de marcador ou destaque no texto novo. Marcador: inicio = fim = 0 e trecho vazio. Destaque: offsets exclusivos
 * no fim, dentro do parágrafo [indice].
 */
data class ItemMigrado(val id: String, val indice: Int, val inicio: Int, val fim: Int, val trecho: String)
