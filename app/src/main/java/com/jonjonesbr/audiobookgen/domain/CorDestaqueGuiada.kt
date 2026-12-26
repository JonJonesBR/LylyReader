package com.jonjonesbr.audiobookgen.domain

/**
 * Cor do destaque da leitura guiada (Issue #276): padrão do tema (`0`), cores predefinidas
 * (roxo, amarelo, verde, azul, rosa, laranja) ou qualquer cor RGB escolhida livremente.
 *
 * Arquivo puro (sem classes Android) para testes unitários diretos na JVM.
 */
const val COR_DESTAQUE_PADRAO = 0

private const val MASCARA_RGB = 0x00FFFFFF
private const val MASCARA_CANAL = 0xFF
private const val ALFA_OPACO = 0xFF000000.toInt()
private const val SHIFT_VERMELHO = 16
private const val SHIFT_VERDE = 8
private const val SHIFT_ALFA = 24
private const val ALFA_MAX = 255

private const val ALFA_TRECHO_LIDO = 0xB3
private const val ALFA_PALAVRA_ATUAL = 0xDD

// Pesos de mistura sobre o fundo do tema: preservam conforto visual e legibilidade do texto
// mesmo se o usuário escolher uma cor livre muito clara ou muito saturada.
private const val MISTURA_FUNDO_CLARO = 0.22f
private const val MISTURA_TRECHO_CLARO = 0.38f
private const val MISTURA_PALAVRA_CLARO = 0.52f
private const val MISTURA_BARRA_ESCURA = 0.22f

private const val MISTURA_FUNDO_ESCURO = 0.20f
private const val MISTURA_TRECHO_ESCURO = 0.36f
private const val MISTURA_PALAVRA_ESCURO = 0.50f
private const val MISTURA_BARRA_CLARA = 0.28f

private const val COR_FUNDO_CLARO = 0xFFF8F8F8.toInt()
private const val COR_FUNDO_ESCURO = 0xFF1A1A1A.toInt()
private const val COR_FUNDO_SEPIA = 0xFFF5ECD7.toInt()
private const val COR_FUNDO_OLED = 0xFF000000.toInt()
private const val COR_PRETO = 0xFF000000.toInt()
private const val COR_BRANCO = 0xFFFFFFFF.toInt()

/** Cores predefinidas confortáveis oferecidas na paleta rápida (0 = padrão do tema). */
enum class CorDestaquePredefinida(val corArgb: Int) {
    PADRAO(COR_DESTAQUE_PADRAO),
    ROXO(0xFF7C5CE6.toInt()),
    AMARELO(0xFFE5B422.toInt()),
    VERDE(0xFF3AA76D.toInt()),
    AZUL(0xFF3B82F6.toInt()),
    ROSA(0xFFE65C9C.toInt()),
    LARANJA(0xFFE67E22.toInt());

    companion object {
        fun porCor(corArgb: Int): CorDestaquePredefinida? {
            if (corArgb == COR_DESTAQUE_PADRAO) return PADRAO
            val normalizada = normalizarCorDestaque(corArgb)
            return entries.firstOrNull { it != PADRAO && it.corArgb == normalizada }
        }
    }
}

/** As 4 camadas do destaque da leitura guiada harmonizadas para um tema específico. */
data class CoresDestaqueGuiada(
    val fundoParagrafo: Int,
    val barraLateral: Int,
    val trechoLido: Int,
    val palavraAtual: Int
)

/** Normaliza uma cor salva: 0 continua 0 (padrão); qualquer outra fica opaca (0xFFRRGGBB). */
fun normalizarCorDestaque(corArgb: Int): Int =
    if (corArgb == COR_DESTAQUE_PADRAO) COR_DESTAQUE_PADRAO else (corArgb and MASCARA_RGB) or ALFA_OPACO

/**
 * Deriva fundo do parágrafo, barra lateral, trecho já lido e palavra atual a partir de [corBase]
 * adaptados ao [tema] (Claro, Sépia, Escuro ou OLED). Devolve null quando [corBase] é o padrão.
 */
fun derivarCoresDestaque(corBase: Int, tema: TemaLeitura): CoresDestaqueGuiada? {
    val cor = normalizarCorDestaque(corBase)
    if (cor == COR_DESTAQUE_PADRAO) return null
    val fundoTema = when (tema) {
        TemaLeitura.CLARO -> COR_FUNDO_CLARO
        TemaLeitura.SEPIA -> COR_FUNDO_SEPIA
        TemaLeitura.ESCURO -> COR_FUNDO_ESCURO
        TemaLeitura.OLED -> COR_FUNDO_OLED
    }
    val temaClaro = tema == TemaLeitura.CLARO || tema == TemaLeitura.SEPIA
    return if (temaClaro) {
        CoresDestaqueGuiada(
            fundoParagrafo = misturarCor(fundoTema, cor, MISTURA_FUNDO_CLARO),
            barraLateral = misturarCor(cor, COR_PRETO, MISTURA_BARRA_ESCURA),
            trechoLido = aplicarAlfaCor(misturarCor(fundoTema, cor, MISTURA_TRECHO_CLARO), ALFA_TRECHO_LIDO),
            palavraAtual = aplicarAlfaCor(misturarCor(fundoTema, cor, MISTURA_PALAVRA_CLARO), ALFA_PALAVRA_ATUAL)
        )
    } else {
        CoresDestaqueGuiada(
            fundoParagrafo = misturarCor(fundoTema, cor, MISTURA_FUNDO_ESCURO),
            barraLateral = misturarCor(cor, COR_BRANCO, MISTURA_BARRA_CLARA),
            trechoLido = aplicarAlfaCor(misturarCor(fundoTema, cor, MISTURA_TRECHO_ESCURO), ALFA_TRECHO_LIDO),
            palavraAtual = aplicarAlfaCor(misturarCor(fundoTema, cor, MISTURA_PALAVRA_ESCURO), ALFA_PALAVRA_ATUAL)
        )
    }
}

/** Mistura linear RGB entre [base] e [alvo] com peso [pesoAlvo] em 0..1, devolvendo cor opaca. */
internal fun misturarCor(base: Int, alvo: Int, pesoAlvo: Float): Int {
    val t = pesoAlvo.coerceIn(0f, 1f)
    val inv = 1f - t
    val r = (((base ushr SHIFT_VERMELHO) and MASCARA_CANAL) * inv +
        ((alvo ushr SHIFT_VERMELHO) and MASCARA_CANAL) * t).toInt().coerceIn(0, ALFA_MAX)
    val g = (((base ushr SHIFT_VERDE) and MASCARA_CANAL) * inv +
        ((alvo ushr SHIFT_VERDE) and MASCARA_CANAL) * t).toInt().coerceIn(0, ALFA_MAX)
    val b = ((base and MASCARA_CANAL) * inv +
        (alvo and MASCARA_CANAL) * t).toInt().coerceIn(0, ALFA_MAX)
    return ALFA_OPACO or (r shl SHIFT_VERMELHO) or (g shl SHIFT_VERDE) or b
}

private fun aplicarAlfaCor(cor: Int, alfa: Int): Int =
    (cor and MASCARA_RGB) or (alfa.coerceIn(0, ALFA_MAX) shl SHIFT_ALFA)
