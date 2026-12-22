package com.jonjonesbr.audiobookgen.util

/** Letras, acentos (também decompostos) e dígitos; hífen e apóstrofo só valem entre eles. */
private val PALAVRA = Regex("[\\p{L}\\p{M}\\p{N}]+(?:['’\\-‐][\\p{L}\\p{M}\\p{N}]+)*")

/**
 * Palavras de [texto] na ordem em que aparecem, sem repetir (ignorando caixa; fica a primeira grafia),
 * sem pontuação e sem números puros.
 */
fun palavrasDoTexto(texto: String): List<String> = PALAVRA.findAll(texto)
    .map { it.value }
    .filter { palavra -> palavra.any(Char::isLetter) }
    .distinctBy { it.lowercase() }
    .toList()
