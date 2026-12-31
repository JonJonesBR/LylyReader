package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.AtalhoDoIcone
import com.jonjonesbr.audiobookgen.domain.atalhoDoId
import com.jonjonesbr.audiobookgen.domain.chaveDosAtalhos
import java.util.concurrent.atomic.AtomicReference

/**
 * Atalhos do ícone do app (ao pressionar o ícone). São atalhos dinâmicos, publicados em código: o `shortcuts.xml`
 * exige um pacote fixo, e o app tem três ids (publicada, teste e loja).
 */
object AtalhosDoIcone {
    /** Ação própria dos atalhos, para a MainActivity separá-los da entrada de compartilhamento. */
    const val ACAO = "com.jonjonesbr.audiobookgen.action.ATALHO"
    private const val EXTRA_ATALHO = "extra_atalho"

    /**
     * Idioma já publicado (ou em publicação) neste processo: girar a tela não cria outra thread, mas trocar o idioma
     * do sistema com o app aberto publica de novo. Volta a null quando o sistema recusa, para tentar outra vez.
     */
    private val idiomaPublicado = AtomicReference<String?>(null)

    /** Publica numa thread própria (não na principal) e só quando a versão ou o idioma mudou desde a última vez. */
    fun publicarSePreciso(context: Context) {
        val app = context.applicationContext
        val idioma = idiomaDe(app)
        if (idiomaPublicado.getAndSet(idioma) == idioma) return
        Thread({
            var concluido = false
            try {
                concluido = publicar(app)
            } finally {
                if (!concluido) idiomaPublicado.compareAndSet(idioma, null)
            }
        }, "atalhos-do-icone").start()
    }

    /** Devolve false quando o sistema recusou, para liberar uma nova tentativa. */
    private fun publicar(context: Context): Boolean {
        val prefs = AppPrefs(context)
        val chave = chaveDosAtalhos(versaoDoApp(context), idiomaDe(context))
        if (prefs.atalhosPublicados == chave) return true
        val atalhos = AtalhoDoIcone.entries.mapIndexed { posicao, atalho -> montar(context, atalho, posicao) }
        // Sem gravar a chave quando o sistema recusa: a próxima abertura tenta de novo.
        val publicou = publicarNoSistema(context, atalhos)
        if (publicou) prefs.atalhosPublicados = chave
        return publicou
    }

    private fun idiomaDe(context: Context): String = context.resources.configuration.locales[0].toLanguageTag()

    /** Devolve false quando o sistema recusa (limite de atalhos, usuário bloqueado) em vez de lançar exceção. */
    private fun publicarNoSistema(context: Context, atalhos: List<ShortcutInfoCompat>): Boolean =
        try {
            ShortcutManagerCompat.setDynamicShortcuts(context, atalhos)
        } catch (_: IllegalStateException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }

    private fun montar(context: Context, atalho: AtalhoDoIcone, posicao: Int): ShortcutInfoCompat {
        // Os extras não contam na comparação de intents: sem limpar a tarefa, o segundo atalho só traria à frente
        // a tela do primeiro. É o que o Android já faz com os atalhos do shortcuts.xml.
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACAO)
            .putExtra(EXTRA_ATALHO, atalho.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return ShortcutInfoCompat.Builder(context, atalho.id)
            .setShortLabel(context.getString(rotuloCurto(atalho)))
            .setLongLabel(context.getString(rotuloLongo(atalho)))
            .setIcon(IconCompat.createWithResource(context, icone(atalho)))
            .setIntent(intent)
            .setRank(posicao)
            .build()
    }

    /**
     * Lê o atalho do intent. O pedido fica no intent: se a tela girar antes de a MainActivity se fechar, a nova
     * instância o refaz. O intent vindo do histórico de recentes é ignorado (como o compartilhamento já faz).
     */
    fun atalhoDo(intent: Intent): AtalhoDoIcone? {
        val id = if (intent.action == ACAO) intent.getStringExtra(EXTRA_ATALHO) else null
        val deHistorico = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        return if (deHistorico) null else atalhoDoId(id)
    }

    /** Versão do app para a chave de publicação; se a consulta falhar, vale 0 (publica de novo na próxima vez). */
    private fun versaoDoApp(context: Context): Int =
        try {
            PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)).toInt()
        } catch (_: PackageManager.NameNotFoundException) {
            0
        }

    @StringRes
    private fun rotuloCurto(atalho: AtalhoDoIcone): Int = when (atalho) {
        AtalhoDoIcone.CONTINUAR -> R.string.atalho_continuar_curto
        AtalhoDoIcone.AUDIOBOOKS -> R.string.atalho_audiobooks_curto
        AtalhoDoIcone.BUSCAR -> R.string.atalho_buscar_curto
    }

    @StringRes
    private fun rotuloLongo(atalho: AtalhoDoIcone): Int = when (atalho) {
        AtalhoDoIcone.CONTINUAR -> R.string.atalho_continuar_longo
        AtalhoDoIcone.AUDIOBOOKS -> R.string.atalho_audiobooks_longo
        AtalhoDoIcone.BUSCAR -> R.string.atalho_buscar_longo
    }

    @DrawableRes
    private fun icone(atalho: AtalhoDoIcone): Int = when (atalho) {
        AtalhoDoIcone.CONTINUAR -> R.drawable.ic_atalho_continuar
        AtalhoDoIcone.AUDIOBOOKS -> R.drawable.ic_atalho_audiobooks
        AtalhoDoIcone.BUSCAR -> R.drawable.ic_atalho_buscar
    }
}
