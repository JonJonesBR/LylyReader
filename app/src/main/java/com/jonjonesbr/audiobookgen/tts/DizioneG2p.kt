// Porte fiel do dizione-ptbr (tabelas de regras do Python): estruturar diferente arriscaria divergir do original.
// A fidelidade é garantida pelo DizionePtbrTest contra as saídas de referência.
@file:Suppress(
    "ComplexCondition",
    "CyclomaticComplexMethod",
    "LongMethod",
    "LoopWithTooManyJumpStatements",
    "MagicNumber",
    "NestedBlockDepth",
    "ReturnCount",
)

package com.jonjonesbr.audiobookgen.tts

import java.text.Normalizer

/**
 * Grafema → fone por regras, para o português brasileiro (sem léxico). Porte de `g2p.py` do dizione-ptbr
 * (Apache-2.0). Fases: letras viram unidades (núcleos vocálicos e consoantes), depois tonicidade, fones,
 * epêntese entre oclusiva e consoante e palatalização de t/d antes de i. Os fones com combinação ficam como literais
 * (̃ é o til combinante, ɡ é o g "ɡ"), em NFC, conferidos pelo teste contra o golden.
 */
internal class DizioneG2p(private val tabelaAbertura: Map<String, String>) {

    private class Unidade(val vogal: Boolean, val g: String, val inicio: Int)

    /** Fone colocado, com a tonicidade (0 ou 1) e o índice da unidade de origem. */
    private class Ponto(val fone: String, val tonica: Int, val unidade: Int)

    fun fonemizarPalavra(palavra: String): List<Fone> {
        val w = Normalizer.normalize(PyTexto.strip(palavra.lowercase()), Normalizer.Form.NFC)
        if (w.contains('-')) return w.split('-').filter { it.isNotEmpty() }.flatMap { fonemizarPalavra(it) }
        val unidades = unidadesDe(w)
        val nucleos = unidades.indices.filter { unidades[it].vogal }
        if (nucleos.isEmpty()) return w.map { Fone(it.toString(), 0) }
        return Fonetizacao(w, unidades, nucleos).executar()
    }

    /** Letras → unidades: núcleos vocálicos (um por sílaba) e consoantes (dígrafos e grupos como `que`, `qua`). */
    private fun unidadesDe(w: String): List<Unidade> {
        val n = w.length
        var i = 0
        val out = mutableListOf<Unidade>()
        while (i < n) {
            val c = w[i]
            if (c == 'ü') {
                out.add(Unidade(false, "uw", i))
                i++
                continue
            }
            if (c in VOGAIS) {
                var j = i
                while (j < n && w[j] in VOGAIS && w[j] != 'ü') j++
                var pos = i
                for (pedaco in dividirNucleos(w.substring(i, j))) {
                    out.add(Unidade(true, pedaco, pos))
                    pos += pedaco.length
                }
                i = j
                continue
            }
            val dois = w.substring(i, minOf(i + 2, n))
            if (dois in DIGRAFOS) {
                out.add(Unidade(false, dois, i))
                i += 2
                continue
            }
            if (dois == "sc" && i + 2 < n && w[i + 2] in FRONTAIS) {
                out.add(Unidade(false, "sc", i))
                i += 2
                continue
            }
            if ((c == 'q' || c == 'g') && i + 1 < n && w[i + 1] == 'u' && i + 2 < n) {
                val nxt = w[i + 2]
                if (nxt in FRONTAIS) {                          // que, qui, gue, gui: o u é mudo
                    out.add(Unidade(false, "$c" + "_", i))
                    i += 2
                    continue
                }
                if (nxt in "aáâãoóôõ") {                        // qua, quo, gua, guo: o u é ditongo
                    out.add(Unidade(false, c.toString(), i))
                    out.add(Unidade(false, "uw", i + 1))
                    i += 2
                    continue
                }
            }
            out.add(Unidade(false, c.toString(), i))
            i++
        }
        return out
    }

    /** Divide uma corrida de vogais em núcleos (um por sílaba): hiato entre vogais fortes, ou com í/ú. */
    private fun dividirNucleos(corrida: String): List<String> {
        val out = mutableListOf<String>()
        var cur = corrida[0].toString()
        for (c in corrida.substring(1)) {
            val p = cur.last()
            val hiato = (p in FORTES && c in FORTES && !(p in "ãõ" && (c == 'o' || c == 'e'))) ||
                c in "íú" || p in "íú"
            if (hiato) {
                out.add(cur)
                cur = c.toString()
            } else {
                cur += c
            }
        }
        out.add(cur)
        return out
    }

    /** Índice (entre os núcleos) da sílaba tônica. */
    private fun tonicaDoNucleo(nucleos: List<String>, palavra: String): Int {
        if (nucleos.size == 1) return 0
        val acentuado = nucleos.indexOfFirst { nu -> nu.any { it in ACENTO } }
        if (acentuado >= 0) return acentuado
        // comia, tio, alegria, rua: -ia/-io/-ie/-ua/-ue/-uo átonos finais levam a tônica no i/u
        if (nucleos.last() in FINAIS_EM_IO_UO && REGEX_FIM_IA.containsMatchIn(palavra) &&
            palavra.none { it == 'ã' || it == 'õ' }
        ) {
            return nucleos.size - 1
        }
        val til = nucleos.indexOfFirst { nu -> nu.any { it == 'ã' || it == 'õ' } }
        if (til >= 0) return til
        if (REGEX_FIM_AE.containsMatchIn(palavra)) return nucleos.size - 2
        return nucleos.size - 1
    }

    /** Posição da letra tônica dentro de um núcleo (acento ou til); 0 se não houver. */
    private fun letraTonica(nu: String): Int {
        val k = nu.indexOfFirst { it in ACENTO || it == 'ã' || it == 'õ' }
        return if (k < 0) 0 else k
    }

    /** Abertura da vogal e/o pela tabela aprendida do dicionário (`"e|rt"` -> open/close), com tamanho 3 a 0. */
    private fun abertura(vogal: Char, palavra: String, depois: Int): String {
        val cauda = palavra.substring(minOf(depois, palavra.length))
        for (tamanho in 3 downTo 0) {
            tabelaAbertura["$vogal|${cauda.take(tamanho)}"]?.let { return it }
        }
        return "close"
    }

    /** Uma palavra já separada em unidades: tonicidade, fones, epêntese e palatalização. */
    private inner class Fonetizacao(
        private val w: String,
        private val us: List<Unidade>,
        private val nucleos: List<Int>,
    ) {
        private val indiceTonica = tonicaDoNucleo(nucleos.map { us[it].g }, w)
        private val unidadeTonica = nucleos[indiceTonica]
        private val ultimoNucleo = nucleos.last()
        private val ph = mutableListOf<Ponto>()

        fun executar(): List<Fone> {
            var k = 0
            while (k < us.size) {
                k = if (us[k].vogal) vogal(k) else consoante(k)
            }
            return palatalizar(comEpentese())
        }

        private fun put(fone: String, tonica: Int, unidade: Int) {
            ph.add(Ponto(fone, tonica, unidade))
        }

        private fun vogal(k: Int): Int {
            val u = us[k]
            val letras = u.g
            val ehTonica = k == unidadeTonica
            val cauda = us.subList(k + 1, us.size)
            val finalDePalavra = k == ultimoNucleo && cauda.all { !it.vogal && it.g == "s" }
            val antesDeNucleo = nucleos.indexOf(k) < indiceTonica
            if (letras in DITONGOS_NASAIS) {
                put(if (letras == "õe") "õ" else NASAL_A, if (ehTonica) 1 else 0, k)
                put(if (letras == "ão") W_NASAL else J_NASAL, 0, k)
                return k + 1
            }
            val prox = cauda.firstOrNull()
            val depois2 = us.getOrNull(k + 2)
            val nasalNh = prox != null && !prox.vogal && prox.g == "nh"
            val mOuN = prox != null && !prox.vogal && (prox.g == "m" || prox.g == "n")
            val antesVogalNasal = mOuN && depois2 != null && depois2.vogal
            val nasal = (mOuN && (depois2 == null || !depois2.vogal)) || nasalNh
            val esInicial = k == 0 && prox != null && !prox.vogal && (prox.g == "s" || prox.g == "x") &&
                depois2 != null && !depois2.vogal
            val sl = letraTonica(letras)
            for ((ci, c) in letras.withIndex()) {
                val ultimaLetra = ci == letras.length - 1
                if (ci > 0 && (c == 'i' || c == 'u')) {          // ai, ei, oi, au, eu, ou, ui, iu
                    put(if (c == 'i') "j" else "w", 0, k)
                    continue
                }
                if (ci == 0 && c == 'i' && letras.length == 2 && letras[1] in "aeo" && !ehTonica && !antesDeNucleo) {
                    put("j", 0, k)                                 // pós-tônico: história, vário -> j
                    continue
                }
                val s = if (ehTonica && ci == sl) 1 else 0
                val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0]
                val fin = finalDePalavra && ultimaLetra
                val pos = u.inicio + ci + 1
                var p = when {
                    c == 'ã' -> NASAL_A
                    c == 'õ' -> "õ"
                    base == 'a' -> if ((fin && s == 0) || (s == 1 && antesVogalNasal && ultimaLetra)) "ɐ" else "a"
                    base == 'e' -> when {
                        c == 'é' -> "ɛ"
                        c == 'ê' -> "e"
                        s == 1 -> if (abertura('e', w, pos) == "open") "ɛ" else "e"
                        fin || esInicial -> "i"
                        else -> "e"
                    }
                    base == 'o' -> when {
                        c == 'ó' -> "ɔ"
                        c == 'ô' -> "o"
                        s == 1 -> if (abertura('o', w, pos) == "open") "ɔ" else "o"
                        fin -> "u"
                        else -> "o"
                    }
                    else -> base.toString()
                }
                if (nasal && ultimaLetra && base in NASAL_DE && c != 'ã' && c != 'õ') p = NASAL_DE.getValue(base)
                put(p, s, k)
            }
            if (nasalNh) {
                put(J_NASAL, 0, k)
                return k + 2
            }
            if (nasal) {
                val depoisTxt = us.drop(k + 2).joinToString("") { it.g }
                if (letras.endsWith("e") && (depoisTxt == "" || depoisTxt == "s")) {
                    put(J_NASAL, 0, k)
                } else if (letras.endsWith("a") && depoisTxt == "" && !ehTonica) {
                    put(W_NASAL, 0, k)
                }
                return k + 2
            }
            return k + 1
        }

        private fun consoante(k: Int): Int {
            fonesConsoante(us[k].g, us.getOrNull(k - 1), us.getOrNull(k + 1), k).forEach { put(it, 0, k) }
            return k + 1
        }

        private fun fonesConsoante(c: String, antes: Unidade?, depois: Unidade?, k: Int): List<String> {
            val antesVogal = antes != null && antes.vogal
            val depoisVogal = depois != null && depois.vogal
            val nl = depois?.g?.firstOrNull()
            val nlFrontal = nl != null && nl in FRONTAIS
            return when (c) {
                "uw" -> listOf("w")
                "h" -> emptyList()
                "ch" -> listOf("ʃ")
                "lh" -> listOf("ʎ")
                "nh" -> listOf("ɲ")
                "rr" -> listOf("x")
                "ss", "sç", "ç", "sc", "xc" -> listOf("s")
                "q", "q_" -> listOf("k")
                "g_" -> listOf(GAMA)
                "c" -> listOf(if (depoisVogal && nlFrontal) "s" else "k")
                "g" -> listOf(if (depoisVogal && nlFrontal) "ʒ" else GAMA)
                "j" -> listOf("ʒ")
                "l" -> listOf(if (depoisVogal) "l" else "w")
                "r" -> listOf(fonesR(antes, depoisVogal))
                "s" -> {
                    val sonoro = depois != null && !depois.vogal && nl != null && nl in "bdgvzjlmnr" &&
                        depois.g != "nh" && depois.g != "lh"
                    listOf(if ((antesVogal && depoisVogal) || sonoro) "z" else "s")
                }
                "z" -> listOf(if (depois == null) "s" else "z")
                "x" -> fonesX(antes, depoisVogal, k)
                "y" -> listOf("i")
                else -> listOf(c)
            }
        }

        private fun fonesR(antes: Unidade?, depoisVogal: Boolean): String {
            if (antes == null || (!antes.vogal && antes.g in listOf("n", "l", "s"))) return "x"
            return if (depoisVogal) "ɾ" else "x"
        }

        private fun fonesX(antes: Unidade?, depoisVogal: Boolean, k: Int): List<String> {
            if (antes == null) return listOf("ʃ")
            if (antes.vogal && antes.g == "e") {                    // ex-
                return when {
                    !depoisVogal -> listOf("s")
                    k == 1 || w.startsWith("inex") || w.startsWith("hex") -> listOf("z")  // exame, inexistente
                    else -> listOf("k", "s")                       // sexo, anexo, reflexo
                }
            }
            return listOf("ʃ")
        }

        /** Epêntese de [i] entre oclusiva e consoante não líquida: "advogado" -> a dʒ i v o ɡ a d u. */
        private fun comEpentese(): List<Ponto> {
            val out = mutableListOf<Ponto>()
            ph.forEachIndexed { idx, f ->
                out.add(f)
                val prox = ph.getOrNull(idx + 1)
                if (prox != null && f.fone in OCLUSIVAS && prox.unidade != f.unidade &&
                    prox.fone !in NAO_APOS_OCLUSIVA && us[prox.unidade].g != "x"
                ) {
                    out.add(Ponto("i", 0, f.unidade))
                }
            }
            return out
        }

        /** t e d diante de i (ou ĩ) viram tʃ e dʒ. */
        private fun palatalizar(out: List<Ponto>): List<Fone> {
            return out.mapIndexed { idx, f ->
                val prox = out.getOrNull(idx + 1)?.fone ?: ""
                val diante = prox == "i" || prox == "ĩ"
                val fone = when {
                    f.fone == "t" && diante -> "tʃ"
                    f.fone == "d" && diante -> "dʒ"
                    else -> f.fone
                }
                Fone(fone, f.tonica)
            }
        }
    }

    private companion object {
        const val GAMA = "ɡ"
        const val NASAL_A = "ɐ̃"
        const val W_NASAL = "w̃"
        const val J_NASAL = "j̃"

        const val VOGAIS = "aeiouáàâãéêíóôõúü"
        const val FRONTAIS = "eéêií"
        const val FORTES = "aeoáàâãéêóôõ"
        const val ACENTO = "áàâéêíóôú"
        val DIGRAFOS = setOf("ch", "lh", "nh", "rr", "ss", "sç", "xc")
        val DITONGOS_NASAIS = setOf("ão", "ãe", "õe", "ãi")
        val FINAIS_EM_IO_UO = setOf("ia", "io", "ie", "ua", "ue", "uo")
        val OCLUSIVAS = setOf("p", "b", "d", GAMA, "t", "k")
        val NAO_APOS_OCLUSIVA = setOf(
            "l", "ɾ", "w", "j", "a", "e", "i", "o", "u", "ɐ", "ɛ", "ɔ",
            NASAL_A, "ẽ", "ĩ", "õ", "ũ", W_NASAL, J_NASAL,
        )
        val NASAL_DE = mapOf('a' to NASAL_A, 'e' to "ẽ", 'i' to "ĩ", 'o' to "õ", 'u' to "ũ")
        val REGEX_FIM_IA = Regex("(ia|io|ie|ua|ue|uo)(s|m)?$")
        val REGEX_FIM_AE = Regex("(a|e|o|as|es|os|am|em|ens)$")
    }
}
