package com.jonjonesbr.audiobookgen.domain

import java.text.Normalizer

/**
 * Evidências contextuais de gênero (PT / EN / ES) para personagens cujo nome próprio não está
 * em dicionários comuns (ex.: nomes estrangeiros ou de ficção como "Trillian", "Zaphod", "Ford").
 * Combina preposições contraídas, predicativos flexionados, pronomes na frase seguinte (sem outro
 * nome próprio no meio), reflexivos e vocativos com concordância.
 */
internal object InferenciaGeneroContextual {
    private const val PESO_ARTIGO = 3
    private const val PESO_PREDICADO = 3
    private const val PESO_ERA_SUBSTANTIVO = 4
    private const val PESO_PRONOME_SEGUINTE = 2
    private const val PESO_REFLEXIVO = 3
    private const val PESO_VOCATIVO = 3
    private const val PONTUACAO_MINIMA = 3

    private const val PRED_VERBS =
        "(?:era|estava|ficou|ficava|parecia|permaneceu|continuou|mostrou-se|sentiu-se|" +
            "estivera|ficara|tornou-se|se\\s+tornou)"
    private const val ADV_MOD =
        "(?:(?:muito|meio|tão|bem|completamente|totalmente|bastante|ainda|já|apenas|quase|realmente)\\s+)?"
    private const val M_ADJ =
        "[a-zà-ÿ]{2,}(?:ado|ido|oso|ento|udo|eio|rto|sto|ito|nho|lho|lmo|rvo|uco|sco|ivo|eto|uro|" +
            "aro|elo|ico|ato|ogo|oto|imo|ino|uso|eito|bado)"
    private const val F_ADJ =
        "[a-zà-ÿ]{2,}(?:ada|ida|osa|enta|uda|eia|rta|sta|ita|nha|lha|lma|rva|uca|sca|iva|eta|ura|" +
            "ara|ela|ica|ata|oga|ota|ima|ina|usa|eita|bada)"
    private const val M_NOUN =
        "(?:homem|rapaz|garoto|menino|velho|amigo|guerreiro|aventureiro|pesquisador|escritor|" +
            "professor|doutor|senhor|pai|filho|irmão|marido|namorado|esposo|rei|príncipe|maníaco|" +
            "doido|bêbado|louco|gênio|herói|robô|computador|barman|guarda|policial|vogon)"
    private const val F_NOUN =
        "(?:mulher|moça|garota|menina|velha|amiga|guerreira|aventureira|pesquisadora|escritora|" +
            "professora|doutora|senhora|mãe|filha|irmã|esposa|namorada|rainha|princesa|maníaca|" +
            "doida|bêbada|louca|heroína|dama|senhorita)"

    private val palavrasNaoAdjetivos = setOf(
        "tudo", "algo", "muito", "pouco", "outro", "outra", "mesmo", "mesma", "como", "logo",
        "cabo", "lado", "modo", "meio", "jeito", "tempo", "ponto", "resto", "fato", "caso",
        "tipo", "piso", "olho", "rosto", "braco", "dedo", "passo", "mundo", "nada", "cada",
        "para", "fora", "agora", "hora", "cara", "coisa", "porta", "mesa", "sala", "casa",
        "vida", "parte", "tarde", "tanto", "tanta", "quanto", "quanta", "quando", "enquanto",
        "dentro", "baixo", "perto", "junto", "certo", "direito", "exato", "quase", "acima",
        "abaixo", "sobre", "antes", "depois", "porem", "entao", "assim", "ainda", "nunca",
        "sempre", "tambem", "apenas", "menos", "muitos", "muitas", "sendo", "tendo", "vindo", "indo"
    )

    private class RegrasNome(nomeEscapado: String) {
        val artM = Regex("(?<![\\p{L}])(?:o|do|no|ao|pelo|el|del)\\s+$nomeEscapado(?![\\p{L}])")
        val artF = Regex("(?<![\\p{L}])(?:da|na|à|pela|la)\\s+$nomeEscapado(?![\\p{L}])")
        val predM = Regex(
            "\\b$nomeEscapado\\b(?:,\\s+[^.!?]{1,45},)?\\s+$PRED_VERBS\\s+" +
                "(?:um\\s+$M_NOUN\\b|$ADV_MOD($M_ADJ)\\b|$M_NOUN\\b)"
        )
        val predF = Regex(
            "\\b$nomeEscapado\\b(?:,\\s+[^.!?]{1,45},)?\\s+$PRED_VERBS\\s+" +
                "(?:uma\\s+$F_NOUN\\b|$ADV_MOD($F_ADJ)\\b|$F_NOUN\\b)"
        )
        val eraM = Regex("\\b$nomeEscapado\\b[^.!?]{0,50}[.!?]\\s+Era\\s+um\\s+$M_NOUN\\b")
        val eraF = Regex("\\b$nomeEscapado\\b[^.!?]{0,50}[.!?]\\s+Era\\s+uma\\s+$F_NOUN\\b")
        val proM = Regex("\\b$nomeEscapado\\b[^.!?\\p{Lu}]{0,120}[.!?]\\s+(?:Ele|He|Él)\\b")
        val proF = Regex("\\b$nomeEscapado\\b[^.!?\\p{Lu}]{0,120}[.!?]\\s+(?:Ela|She|Ella)\\b")
        val refM = Regex(
            "\\b$nomeEscapado\\b[^.!?]{0,80}\\b(?:consigo\\s+mesmo|a\\s+si\\s+mesmo|ele\\s+mesmo|himself)\\b",
            RegexOption.IGNORE_CASE
        )
        val refF = Regex(
            "\\b$nomeEscapado\\b[^.!?]{0,80}\\b(?:consigo\\s+mesma|a\\s+si\\s+mesma|ela\\s+mesma|herself)\\b",
            RegexOption.IGNORE_CASE
        )
        val vocM = Regex(
            "\\b(?:meu\\s+caro|meu\\s+querido|caro|querido|velho\\s+amigo|senhor)\\s+$nomeEscapado\\b",
            RegexOption.IGNORE_CASE
        )
        val vocF = Regex(
            "\\b(?:minha\\s+cara|minha\\s+querida|cara|querida|senhora|senhorita)\\s+$nomeEscapado\\b",
            RegexOption.IGNORE_CASE
        )
    }

    /**
     * Infere gênero pelo contexto do livro quando há evidência clara (pelo menos [PONTUACAO_MINIMA]
     * pontos e o dobro do gênero oposto). Retorna null em caso de empate ou pouca evidência.
     */
    fun inferirPorContexto(nomeChave: String, paragraphs: List<String>): SpeakerGender? {
        if (nomeChave.length < 2 || paragraphs.isEmpty()) return null
        val regras = RegrasNome(Regex.escape(nomeChave))
        var m = 0
        var f = 0
        for (texto in paragraphs) {
            if (!texto.contains(nomeChave)) continue
            m += pontuarMasculino(texto, regras)
            f += pontuarFeminino(texto, regras)
        }
        return when {
            m >= PONTUACAO_MINIMA && m >= 2 * f -> SpeakerGender.MALE
            f >= PONTUACAO_MINIMA && f >= 2 * m -> SpeakerGender.FEMALE
            else -> null
        }
    }

    private fun pontuarMasculino(texto: String, r: RegrasNome): Int =
        PESO_ARTIGO * r.artM.findAll(texto).count() +
            PESO_PREDICADO * contarPredicativos(r.predM, texto) +
            PESO_ERA_SUBSTANTIVO * r.eraM.findAll(texto).count() +
            PESO_PRONOME_SEGUINTE * r.proM.findAll(texto).count() +
            PESO_REFLEXIVO * r.refM.findAll(texto).count() +
            PESO_VOCATIVO * r.vocM.findAll(texto).count()

    private fun pontuarFeminino(texto: String, r: RegrasNome): Int =
        PESO_ARTIGO * r.artF.findAll(texto).count() +
            PESO_PREDICADO * contarPredicativos(r.predF, texto) +
            PESO_ERA_SUBSTANTIVO * r.eraF.findAll(texto).count() +
            PESO_PRONOME_SEGUINTE * r.proF.findAll(texto).count() +
            PESO_REFLEXIVO * r.refF.findAll(texto).count() +
            PESO_VOCATIVO * r.vocF.findAll(texto).count()

    private fun contarPredicativos(regex: Regex, texto: String): Int =
        regex.findAll(texto).count { match ->
            val adj = match.groupValues.getOrNull(1)
            adj.isNullOrEmpty() || normalizar(adj) !in palavrasNaoAdjetivos
        }

    private fun normalizar(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
}
