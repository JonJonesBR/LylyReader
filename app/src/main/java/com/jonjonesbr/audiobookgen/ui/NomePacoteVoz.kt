package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import com.jonjonesbr.audiobookgen.R

/**
 * Nome exibido de um pacote de voz. O catálogo guarda um nome fixo (português); pacotes que têm
 * nome traduzido usam o recurso do idioma atual. Os demais (BYOM, clonadas, Piper) mantêm o nome do catálogo.
 */
@Suppress("CyclomaticComplexMethod")
internal fun nomeExibidoDoPacote(context: Context, id: String, nomePadrao: String): String {
    val res = when (id) {
        "phonon-40m" -> R.string.pacote_nome_phonon_40m
        "phonon-40m-pt" -> R.string.pacote_nome_phonon_40m_pt
        "pokka-mini" -> R.string.pacote_nome_pokka_mini
        "pokka-421m" -> R.string.pacote_nome_pokka_421m
        "zonos3-mini" -> R.string.pacote_nome_zonos3_mini
        "neutts-mini-1" -> R.string.pacote_nome_neutts_mini_1
        "moss-ptbr" -> R.string.pacote_nome_moss_ptbr_4
        "moss-ptbr-iasmin" -> R.string.pacote_nome_moss_ptbr_iasmin
        "supertonic-m1" -> R.string.pacote_nome_supertonic_m1
        "supertonic-v3" -> R.string.pacote_nome_supertonic_v3
        "supertonic-v1" -> R.string.pacote_nome_supertonic_ingles
        "paradee-ptbr" -> R.string.pacote_nome_paradee_ptbr
        "paradee-v13" -> R.string.pacote_nome_paradee_v13
        "tinyvoca-haple" -> R.string.pacote_nome_tinyvoca_haple
        "tinyvoca-semfence" -> R.string.pacote_nome_tinyvoca_semfence
        "kitten-pico-pt" -> R.string.pacote_nome_kitten_pico_pt
        "kitten-pico-en" -> R.string.pacote_nome_kitten_pico_en
        "kitten-pico-es" -> R.string.pacote_nome_kitten_pico_es
        "kitten-nano-pt" -> R.string.pacote_nome_kitten_nano_pt
        "kitten-nano-en" -> R.string.pacote_nome_kitten_nano_en
        "kitten-nano-es" -> R.string.pacote_nome_kitten_nano_es
        "mms-por" -> R.string.pacote_nome_mms_por
        "pocket-ptbr-int8" -> R.string.pacote_nome_pocket_ptbr
        "pocket-en-int8" -> R.string.pacote_nome_pocket_en
        "pocket-es-int8" -> R.string.pacote_nome_pocket_es
        else -> null
    }
    return res?.let { context.getString(it) } ?: nomePadrao
}
