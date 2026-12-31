package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.ParteDaMensagem
import com.jonjonesbr.audiobookgen.domain.ProgressoDaConversao
import com.jonjonesbr.audiobookgen.domain.ProgressoEstruturado
import com.jonjonesbr.audiobookgen.domain.TempoRestante
import com.jonjonesbr.audiobookgen.util.formatarDuracao
import com.jonjonesbr.audiobookgen.util.tamanhoMbParaExibir

/**
 * Frase de progresso no idioma do app ("18% · faltam cerca de 2 min"), montada a partir dos números que o Python manda.
 * Usada pelo cartão de Conversões e pela notificação, para as duas mostrarem o mesmo texto.
 */
object TextoDeProgresso {

    private const val MS_POR_SEGUNDO = 1000L

    /**
     * Troca a linha "@progresso" pela frase e a "@etapa" pelo texto no idioma do app.
     * Linha que não é de nenhum dos dois (texto comum) passa como está.
     */
    fun montar(context: Context, mensagem: String): String =
        ProgressoDaConversao.partes(mensagem).joinToString("\n") { parte ->
            when (parte) {
                is ParteDaMensagem.Texto -> parte.texto
                is ParteDaMensagem.Progresso -> frase(context, parte.progresso)
                is ParteDaMensagem.Etapa -> textoDaEtapa(context, parte)
            }
        }

    /** Etapa que o app não conhece vira "Preparando…", nunca o nome cru. */
    private fun textoDaEtapa(context: Context, etapa: ParteDaMensagem.Etapa): String {
        val valores = etapa.valores
        fun inteiro(chave: String): Int = valores[chave]?.toIntOrNull() ?: 0
        return when (etapa.nome) {
            "retomando" -> context.getString(R.string.conv_etapa_retomando, inteiro("prontos"), inteiro("total"))
            "capitulo" -> context.getString(R.string.conv_etapa_capitulo, inteiro("n"), inteiro("total"))
            "pronto" -> context.getString(
                R.string.conv_etapa_pronto,
                formatarDuracao(inteiro("duracao_s") * MS_POR_SEGUNDO),
                tamanhoMbParaExibir(valores["tamanho_mb"].orEmpty(), context.resources.configuration.locales[0]),
            )
            "resumo" -> resumo(context, valores)
            else -> textoSemValores(context, etapa.nome)
        }
    }

    private fun textoSemValores(context: Context, nome: String): String {
        val recurso = when (nome) {
            "extraindo" -> R.string.conv_etapa_extraindo
            "testando_voz" -> R.string.conv_etapa_testando_voz
            "personagens_indisponiveis" -> R.string.conv_etapa_personagens_indisponiveis
            "preparando_voz" -> R.string.conv_etapa_preparando_voz
            "juntando" -> R.string.conv_etapa_juntando
            "metadados" -> R.string.conv_etapa_metadados
            "finalizando" -> R.string.conv_etapa_finalizando
            else -> R.string.conv_etapa_generica
        }
        return context.getString(recurso)
    }

    /** Ex.: "MP3 · 3 capítulos · 1200 palavras"; sem capítulos (PDF, TXT, DOCX), só formato e palavras. */
    private fun resumo(context: Context, valores: Map<String, String>): String {
        val formato = valores["formato"].orEmpty()
        val palavras = valores["palavras"]?.toIntOrNull() ?: 0
        val textoPalavras = context.resources.getQuantityString(R.plurals.conv_etapa_palavras, palavras, palavras)
        val capitulos = valores["capitulos"]?.toIntOrNull()
        return if (capitulos == null) {
            context.getString(R.string.conv_etapa_resumo_sem_capitulos, formato, textoPalavras)
        } else {
            val textoCapitulos = context.resources.getQuantityString(
                R.plurals.conv_etapa_capitulos, capitulos, capitulos
            )
            context.getString(R.string.conv_etapa_resumo, formato, textoCapitulos, textoPalavras)
        }
    }

    /**
     * Ex.: "18% · faltam cerca de 2 min"; com falhas na 1ª passada, "· 1 trecho será refeito automaticamente".
     * Nas rodadas de retry, "18% · Refazendo 1 trecho (tentativa 1 de 3), aguarde…" (sem tempo nem falhas).
     * Conexão lenta: uma 2ª linha com o aviso.
     */
    fun frase(context: Context, progresso: ProgressoEstruturado): String {
        val linha = if (progresso.refazendo > 0) {
            fraseDeRefazer(context, progresso)
        } else {
            fraseDeAndamento(context, progresso)
        }
        return if (progresso.lenta) {
            "$linha\n" + context.getString(R.string.conv_cartao_conexao_lenta)
        } else {
            linha
        }
    }

    private fun fraseDeRefazer(context: Context, progresso: ProgressoEstruturado): String {
        val pct = context.getString(R.string.conv_cartao_pct_simples, progresso.pct)
        val refazendo = context.resources.getQuantityString(
            R.plurals.conv_cartao_refazendo,
            progresso.refazendo,
            progresso.refazendo,
            progresso.rodada,
            progresso.rodadas,
        )
        return context.getString(R.string.conv_cartao_com_falhas, pct, refazendo)
    }

    private fun fraseDeAndamento(context: Context, progresso: ProgressoEstruturado): String {
        val pct = progresso.pct
        val principal = when (val tempo = ProgressoDaConversao.tempoRestante(progresso.etaSegundos)) {
            TempoRestante.Calculando -> context.getString(R.string.conv_cartao_pct_calculando, pct)
            TempoRestante.MenosDeUmMinuto -> context.getString(R.string.conv_cartao_pct_menos_de_um_min, pct)
            is TempoRestante.Minutos -> context.getString(R.string.conv_cartao_pct_min, pct, tempo.minutos)
            is TempoRestante.HorasEMinutos -> if (tempo.minutos == 0) {
                context.getString(R.string.conv_cartao_pct_h, pct, tempo.horas)
            } else {
                context.getString(R.string.conv_cartao_pct_h_min, pct, tempo.horas, tempo.minutos)
            }
        }
        if (progresso.falhas == 0) return principal
        val falhas = context.resources.getQuantityString(
            R.plurals.conv_cartao_falhas, progresso.falhas, progresso.falhas
        )
        return context.getString(R.string.conv_cartao_com_falhas, principal, falhas)
    }
}
