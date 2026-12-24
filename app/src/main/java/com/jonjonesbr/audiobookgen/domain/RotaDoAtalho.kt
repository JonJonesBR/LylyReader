package com.jonjonesbr.audiobookgen.domain

/** Atalhos publicados no ícone do app. O [id] é o que vai no intent e no id do atalho. */
enum class AtalhoDoIcone(val id: String) {
    CONTINUAR("continuar"),
    AUDIOBOOKS("audiobooks"),
    BUSCAR("buscar"),
}

/** Destino de um toque no atalho. A pilha de volta (biblioteca embaixo) é montada pela MainActivity. */
enum class RotaDoAtalho { LEITOR_DO_RECENTE, BIBLIOTECA_AUDIOBOOKS, BUSCAR_LIVROS, BIBLIOTECA }

fun atalhoDoId(id: String?): AtalhoDoIcone? = AtalhoDoIcone.entries.firstOrNull { it.id == id }

/**
 * Decide para onde vai o atalho. Sem onboarding feito, tudo cai na biblioteca: ela é quem mostra o onboarding.
 * "Continuar" sem livro recente (ou com o livro apagado, que o chamador não conta) também abre a biblioteca.
 */
fun rotaDoAtalho(atalho: AtalhoDoIcone?, temLivroRecente: Boolean, onboardingFeito: Boolean): RotaDoAtalho {
    if (atalho == null || !onboardingFeito) return RotaDoAtalho.BIBLIOTECA
    return when (atalho) {
        AtalhoDoIcone.CONTINUAR -> if (temLivroRecente) RotaDoAtalho.LEITOR_DO_RECENTE else RotaDoAtalho.BIBLIOTECA
        AtalhoDoIcone.AUDIOBOOKS -> RotaDoAtalho.BIBLIOTECA_AUDIOBOOKS
        AtalhoDoIcone.BUSCAR -> RotaDoAtalho.BUSCAR_LIVROS
    }
}

/**
 * Chave gravada quando os atalhos são publicados. Muda com a versão ou o idioma do app, então os atalhos
 * (com rótulos traduzidos) são publicados de novo só nessas horas, e não a cada abertura.
 */
fun chaveDosAtalhos(versao: Int, idioma: String): String = "$versao:$idioma"
