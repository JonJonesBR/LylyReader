package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.DocumentRepository
import com.jonjonesbr.audiobookgen.domain.ehFormatoSuportado
import com.jonjonesbr.audiobookgen.service.AudioPlayerService
import com.jonjonesbr.audiobookgen.service.ConversionNotificationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Porta de entrada do app, sem tela própria (a antiga tela de conversão foi aposentada pela Fase P):
 *  - ícone do app e demais aberturas → Biblioteca;
 *  - arquivo compartilhado/aberto de outro app → entra na biblioteca e abre a tela do livro;
 *  - notificação de conversão concluída → toca o audiobook (no app ou em outro player, conforme a preferência);
 *  - pedido para iniciar a fila → tela Conversões.
 * O nome da classe fica porque notificações, widget e atalhos já gravados apontam para ela.
 */
class MainActivity : AppCompatActivity() {

    private val dialogos = DialogosAbertos(this)

    /** Audiobook (caminho e nome) cuja pergunta do player ainda está na tela. */
    private var audiobookPendente: Pair<String, String>? = null
    private fun AlertDialog.Builder.exibir(): AlertDialog = dialogos.mostrar(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        com.jonjonesbr.audiobookgen.util.ThemePrefs.aplicarNaActivity(this)
        super.onCreate(savedInstanceState)
        // Girar a tela recria a activity com a pergunta do player ainda sem resposta: mostra a mesma pergunta de novo
        // (o pedido já saiu do intent na primeira vez).
        val caminhoPendente = savedInstanceState?.getString(ESTADO_AUDIOBOOK_CAMINHO)
        if (caminhoPendente != null) {
            val nome = savedInstanceState?.getString(ESTADO_AUDIOBOOK_NOME)
                ?: File(caminhoPendente).nameWithoutExtension
            if (!abrirAudiobook(caminhoPendente, nome)) finish()
            return
        }
        if (!rotear(intent)) finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        audiobookPendente?.let { (caminho, nome) ->
            outState.putString(ESTADO_AUDIOBOOK_CAMINHO, caminho)
            outState.putString(ESTADO_AUDIOBOOK_NOME, nome)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!rotear(intent)) finish()
    }

    /** Devolve true quando ainda há algo em andamento (diálogo ou importação) e a activity deve esperar para se fechar. */
    private fun rotear(intent: Intent): Boolean {
        intent.getStringExtra(EXTRA_ABRIR_AUDIOBOOK_CAMINHO)?.let { pedido ->
            intent.removeExtra(EXTRA_ABRIR_AUDIOBOOK_CAMINHO)
            // O toque no corpo já apaga a notificação (autoCancel); o botão "Ouvir" não, então ela sai aqui.
            NotificationManagerCompat.from(this).cancel(ConversionNotificationManager.NOTIF_ID_CONCLUIDA)
            // Só áudio: a activity é exportada e o "Abrir com…" dá leitura do arquivo a outro app.
            val arquivo = com.jonjonesbr.audiobookgen.util.audiobookCompartilhavel(pedido)
            if (arquivo == null) {
                Toast.makeText(this, R.string.erro_arquivo_audio_nao_encontrado, Toast.LENGTH_SHORT).show()
                startActivity(Intent(this, MeusLivrosActivity::class.java))
                return false
            }
            val nome = intent.getStringExtra(EXTRA_ABRIR_AUDIOBOOK_NOME) ?: arquivo.nameWithoutExtension
            return abrirAudiobook(arquivo.absolutePath, nome)
        }
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        if (uri != null) {
            importarCompartilhado(uri)
            return true
        }
        if (intent.getBooleanExtra(EXTRA_INICIAR_FILA, false)) {
            intent.removeExtra(EXTRA_INICIAR_FILA)
            startActivity(Intent(this, ConversoesActivity::class.java).putExtra(ConversoesActivity.EXTRA_INICIAR_FILA, true))
            return false
        }
        startActivity(Intent(this, MeusLivrosActivity::class.java))
        return false
    }

    // ── Arquivo compartilhado: vira livro da biblioteca ──────────────────────

    private fun importarCompartilhado(uri: Uri) {
        lifecycleScope.launch {
            val meta = withContext(Dispatchers.IO) {
                DocumentRepository(applicationContext).extrairMetadadosArquivo(uri)
            }
            val nome = meta.nome
            val biblioteca = Intent(this@MainActivity, MeusLivrosActivity::class.java)
            if (!ehFormatoSuportado(nome)) {
                val ext = nome.substringAfterLast('.', "")
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.status_unsupported_format, ext),
                    Toast.LENGTH_LONG
                ).show()
                startActivity(biblioteca)
            } else if (meta.tamanhoBytes > BibliotecaStore.LIMITE_BYTES) {
                Toast.makeText(this@MainActivity, R.string.extracao_arquivo_grande, Toast.LENGTH_LONG).show()
                startActivity(biblioteca)
            } else {
                Toast.makeText(this@MainActivity, R.string.bib_importando, Toast.LENGTH_SHORT).show()
                val livro = runCatching {
                    BibliotecaStore.importarDeUri(applicationContext, uri, nome)
                }.getOrNull()
                if (livro == null) {
                    Toast.makeText(
                        this@MainActivity,
                        R.string.status_file_read_error_detail,
                        Toast.LENGTH_LONG
                    ).show()
                    startActivity(biblioteca)
                } else {
                    val abrirLivro = Intent(this@MainActivity, LivroActivity::class.java)
                        .putExtra(LivroActivity.EXTRA_ID, livro.id)
                    startActivities(arrayOf(biblioteca, abrirLivro))
                }
            }
            finish()
        }
    }

    // ── Notificação de conversão concluída ───────────────────────────────────

    private fun abrirAudiobook(caminho: String, nome: String): Boolean {
        val appPrefs = AppPrefs(this)
        return when (appPrefs.playerConversaoConcluida) {
            "app" -> { tocarNoApp(caminho, nome); false }
            "sistema" -> { abrirComAppExterno(caminho); false }
            else -> {
                audiobookPendente = caminho to nome
                AlertDialog.Builder(this)
                    .setTitle(R.string.dialog_escolher_player_title)
                    .setMessage(R.string.dialog_escolher_player_msg)
                    .setPositiveButton(R.string.dialog_escolher_player_app) { _, _ ->
                        appPrefs.playerConversaoConcluida = "app"
                        tocarNoApp(caminho, nome)
                    }
                    .setNegativeButton(R.string.dialog_escolher_player_outro) { _, _ ->
                        appPrefs.playerConversaoConcluida = "sistema"
                        abrirComAppExterno(caminho)
                    }
                    .setCancelable(false)
                    .setOnDismissListener {
                        // Na rotação o diálogo é fechado junto com a activity antiga; a nova pergunta de novo.
                        if (!isChangingConfigurations) {
                            audiobookPendente = null
                            finish()
                        }
                    }
                    .exibir()
                true
            }
        }
    }

    private fun tocarNoApp(caminho: String, nome: String) {
        val servico = Intent(this, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_INICIAR
            putExtra(AudioPlayerService.EXTRA_CAMINHO, caminho)
            putExtra(AudioPlayerService.EXTRA_NOME, nome)
        }
        androidx.core.content.ContextCompat.startForegroundService(this, servico)
        startActivity(Intent(this, LibraryActivity::class.java))
    }

    private fun abrirComAppExterno(caminho: String) {
        // Fora dos caminhos liberados ao FileProvider ele lança exceção: sem o try, o app fechava.
        val uri = try {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", File(caminho))
        } catch (_: IllegalArgumentException) {
            Toast.makeText(this, R.string.toast_erro_abrir_externo, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                uri,
                com.jonjonesbr.audiobookgen.domain.mimeParaCompartilhar(this@MainActivity, uri, File(caminho)),
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.chooser_abrir_audiobook)))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, R.string.toast_nenhum_player_instalado, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val ESTADO_AUDIOBOOK_CAMINHO = "estado_audiobook_caminho"
        private const val ESTADO_AUDIOBOOK_NOME = "estado_audiobook_nome"

        /** Pedido para iniciar a fila de conversão (o processamento roda na tela Conversões). */
        const val EXTRA_INICIAR_FILA = "extra_iniciar_fila"

        const val EXTRA_ABRIR_AUDIOBOOK_CAMINHO = "extra_abrir_audiobook_caminho"
        const val EXTRA_ABRIR_AUDIOBOOK_NOME = "extra_abrir_audiobook_nome"
    }
}
