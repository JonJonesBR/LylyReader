package com.jonjonesbr.audiobookgen.ui

import android.app.ActivityOptions
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.text.format.Formatter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.LinkedBookStore
import com.jonjonesbr.audiobookgen.data.ResultadoExclusao
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ações de um livro da biblioteca, usadas pela Biblioteca e pela tela do livro (um só comportamento). */
object AcoesDoLivro {

    /**
     * Abre o livro no leitor. [continuar] retoma a leitura guiada de onde parou; [acaoInicial] (uma das
     * `ReaderActivity.ACAO_INICIAL_*`) abre direto um painel do leitor assim que o texto carrega.
     * [somenteLeitura] abre o leitor sem nenhuma parte de áudio (ver `ReaderActivity.EXTRA_SOMENTE_LEITURA`).
     * [comFade] troca a transição padrão por um fade curto (aberturas a partir de Meus livros).
     */
    /**
     * MP3 já gerado deste livro (vínculo gravado ao fim da conversão), se ainda estiver no aparelho; senão null.
     * Com ele, ouvir o livro toca o arquivo pronto em vez de sintetizar a voz de novo.
     */
    fun audiobookPronto(ctx: android.content.Context, livro: LivroBiblioteca): String? {
        val mp3 = com.jonjonesbr.audiobookgen.data.LinkedBookStore
            .mp3Vinculado(ctx, BibliotecaStore.arquivoDo(ctx, livro).absolutePath) ?: return null
        val existe = if (mp3.startsWith("content://")) {
            runCatching {
                ctx.contentResolver.openFileDescriptor(android.net.Uri.parse(mp3), "r")?.use { true } ?: false
            }.getOrDefault(false)
        } else {
            java.io.File(mp3).isFile
        }
        return mp3.takeIf { existe }
    }

    /**
     * Toca o audiobook pronto [mp3] (continua de onde parou nele). A leitura guiada aberta é encerrada: um player por vez.
     * Com [abrirTexto], abre o leitor sem leitura guiada, com o texto acompanhando o áudio.
     */
    fun ouvirAudiobookPronto(activity: AppCompatActivity, livro: LivroBiblioteca, mp3: String, abrirTexto: Boolean) {
        com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge.manager?.stop()
        val servico = Intent(activity, com.jonjonesbr.audiobookgen.service.AudioPlayerService::class.java).apply {
            action = com.jonjonesbr.audiobookgen.service.AudioPlayerService.ACTION_INICIAR
            putExtra(com.jonjonesbr.audiobookgen.service.AudioPlayerService.EXTRA_CAMINHO, mp3)
            putExtra(com.jonjonesbr.audiobookgen.service.AudioPlayerService.EXTRA_NOME, livro.titulo)
        }
        androidx.core.content.ContextCompat.startForegroundService(activity, servico)
        if (abrirTexto) abrirNoLeitor(activity, livro, continuar = false)
    }

    /**
     * Quando o audiobook vinculado não pode ser acessado ou sumiu, oferece escolha explícita:
     * selecionar o arquivo novamente ou usar leitura guiada, sem iniciar síntese online sozinho.
     */
    fun mostrarDialogoAudioIndisponivel(
        activity: AppCompatActivity,
        acessoPerdido: Boolean,
        aoSelecionarNovamente: () -> Unit,
        aoUsarGuiada: () -> Unit,
    ) {
        val msgRes = if (acessoPerdido) R.string.audio_acesso_perdido_msg else R.string.audio_ausente_msg
        activity.mostrarDialogo(
            AlertDialog.Builder(activity)
                .setTitle(R.string.audio_indisponivel_titulo)
                .setMessage(msgRes)
                .setPositiveButton(R.string.audio_selecionar_novamente) { _, _ -> aoSelecionarNovamente() }
                .setNeutralButton(R.string.audio_usar_guiada) { _, _ -> aoUsarGuiada() }
                .setNegativeButton(android.R.string.cancel, null)
        )
    }

    /** Persiste a permissão de leitura (quando suportada) e revincula [uri] ao texto de [livro] em IO. */
    suspend fun vincularAudioSelecionado(activity: AppCompatActivity, livro: LivroBiblioteca, uri: Uri) {
        withContext(Dispatchers.IO) {
            runCatching {
                activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val caminhoTexto = BibliotecaStore.arquivoDo(activity.applicationContext, livro).absolutePath
            LinkedBookStore.vincular(activity.applicationContext, caminhoTexto, uri.toString())
        }
    }

    fun abrirNoLeitor(
        activity: AppCompatActivity,
        livro: LivroBiblioteca,
        continuar: Boolean,
        acaoInicial: String? = null,
        somenteLeitura: Boolean = false,
        comFade: Boolean = false,
    ) {
        val arquivo = BibliotecaStore.arquivoDo(activity, livro)
        if (!arquivo.isFile) {
            Toast.makeText(activity, R.string.bib_erro_abrir, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(activity, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_CONTINUAR_GUIADA, continuar)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, somenteLeitura)
            .apply { acaoInicial?.let { putExtra(ReaderActivity.EXTRA_ACAO_INICIAL, it) } }
        if (comFade) {
            activity.startActivity(intent, ActivityOptions.makeCustomAnimation(activity, android.R.anim.fade_in, android.R.anim.fade_out).toBundle())
        } else {
            activity.startActivity(intent)
        }
    }

    /**
     * Gera o audiobook do livro inteiro direto na tela "Conversões" (sem a tela antiga). [direto] traz o que foi escolhido na
     * hora (voz/motor/ritmo); o que faltar vem do perfil do livro e, por fim, das preferências globais.
     */
    fun gerarAudiobookDireto(activity: AppCompatActivity, livro: LivroBiblioteca, direto: OpcoesConversao) {
        val arquivo = BibliotecaStore.arquivoDo(activity, livro)
        if (!arquivo.isFile) {
            Toast.makeText(activity, R.string.bib_erro_abrir, Toast.LENGTH_SHORT).show()
            return
        }
        activity.startActivity(
            Intent(activity, ConversoesActivity::class.java)
                .putExtra(ConversoesActivity.EXTRA_LIVRO_CAMINHO, arquivo.absolutePath)
                .putExtra(ConversoesActivity.EXTRA_TITULO, livro.titulo)
                .apply {
                    direto.voz?.let { putExtra(ConversoesActivity.EXTRA_VOZ, it) }
                    direto.motor?.let { putExtra(ConversoesActivity.EXTRA_MOTOR, it) }
                    direto.ritmo?.let { putExtra(ConversoesActivity.EXTRA_RITMO, it) }
                    direto.estilo?.let { putExtra(ConversoesActivity.EXTRA_ESTILO, it) }
                }
        )
    }

    /**
     * Põe o livro na fila de processamento (voz/velocidade/tom são os do livro; a fila roda na tela Conversões).
     * Carrega a fila salva antes de mexer: persistir sem isso apagaria a que já estava guardada.
     */
    fun adicionarAFila(activity: AppCompatActivity, livro: LivroBiblioteca) {
        val arquivo = BibliotecaStore.arquivoDo(activity, livro)
        if (!arquivo.isFile) {
            Toast.makeText(activity, R.string.bib_erro_abrir, Toast.LENGTH_SHORT).show()
            return
        }
        val prefs = activity.getSharedPreferences("audiobookgen_prefs", android.content.Context.MODE_PRIVATE)
        activity.lifecycleScope.launch {
            val app = activity.applicationContext
            com.jonjonesbr.audiobookgen.service.QueueManager.garantirCarregada(app, prefs)
            val ativo = com.jonjonesbr.audiobookgen.service.QueueManager.items.any {
                it.caminhoLocal == arquivo.absolutePath &&
                    (it.status == com.jonjonesbr.audiobookgen.data.QueueStatus.PENDENTE ||
                        it.status == com.jonjonesbr.audiobookgen.data.QueueStatus.PROCESSANDO ||
                        it.status == com.jonjonesbr.audiobookgen.data.QueueStatus.PAUSADO)
            }
            if (ativo) {
                Toast.makeText(activity, R.string.gerar_fila_ja, Toast.LENGTH_SHORT).show()
                return@launch
            }
            com.jonjonesbr.audiobookgen.service.QueueManager.adicionar(arquivo.name, arquivo.absolutePath)
            com.jonjonesbr.audiobookgen.service.QueueManager.persistir(app, prefs)
            Toast.makeText(
                activity,
                activity.getString(R.string.gerar_fila_ok, com.jonjonesbr.audiobookgen.service.QueueManager.contarPendentes()),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * Janela de detalhes (autor, formato, tamanho, origem, data de entrada): a mesma na Biblioteca e na tela do livro.
     */
    fun mostrarDetalhes(activity: AppCompatActivity, livro: LivroBiblioteca) {
        val origem = when (livro.origem) {
            OrigemLivro.ARQUIVO -> R.string.bib_origem_arquivo
            OrigemLivro.GUTENBERG -> R.string.bib_origem_gutenberg
            OrigemLivro.WIKISOURCE -> R.string.bib_origem_wikisource
            OrigemLivro.ARCHIVE -> R.string.bib_origem_archive
        }
        val tamanho = Formatter.formatShortFileSize(activity, livro.tamanhoBytes)
        val adicionado = DateFormat.getMediumDateFormat(activity).format(Date(livro.adicionadoEm))
        val linhas = buildList {
            livro.autor?.let { add("${activity.getString(R.string.bib_det_autor)}: $it") }
            add("${activity.getString(R.string.bib_det_formato)}: ${livro.formato.uppercase()}")
            add("${activity.getString(R.string.bib_det_tamanho)}: $tamanho")
            add("${activity.getString(R.string.bib_det_origem)}: ${activity.getString(origem)}")
            add("${activity.getString(R.string.bib_det_adicionado)}: $adicionado")
        }
        activity.mostrarDialogo(
            AlertDialog.Builder(activity).setTitle(livro.titulo).setMessage(linhas.joinToString("\n"))
                .setPositiveButton(android.R.string.ok, null)
        )
    }

    /** Confirma e apaga o livro (o audiobook gerado continua em Audiobooks). [aoApagar] roda se o livro saiu. */
    fun confirmarApagar(activity: AppCompatActivity, livro: LivroBiblioteca, aoApagar: () -> Unit) {
        val liberado = Formatter.formatShortFileSize(activity, livro.tamanhoBytes)
        activity.mostrarDialogo(AlertDialog.Builder(activity)
            .setTitle(R.string.bib_apagar_titulo)
            .setMessage(activity.getString(R.string.bib_apagar_msg, livro.titulo, liberado))
            .setPositiveButton(R.string.bib_acao_apagar) { _, _ ->
                executarExclusao(activity, livro, aoApagar)
            }
            .setNegativeButton(android.R.string.cancel, null))
    }

    private fun executarExclusao(activity: AppCompatActivity, livro: LivroBiblioteca, aoApagar: () -> Unit) {
        activity.lifecycleScope.launch {
            val resultado = BibliotecaStore.apagar(activity.applicationContext, livro)
            if (activity.isFinishing || activity.isDestroyed) return@launch
            tratarResultadoExclusao(activity, livro, resultado, aoApagar)
        }
    }

    private fun tratarResultadoExclusao(
        activity: AppCompatActivity,
        livro: LivroBiblioteca,
        resultado: ResultadoExclusao,
        aoApagar: () -> Unit
    ) {
        when (resultado) {
            ResultadoExclusao.Removido -> {
                Toast.makeText(activity, R.string.bib_apagado, Toast.LENGTH_SHORT).show()
                aoApagar()
            }
            ResultadoExclusao.Ausente -> {
                Toast.makeText(activity, R.string.bib_apagar_ausente, Toast.LENGTH_SHORT).show()
                aoApagar()
            }
            ResultadoExclusao.LimpezaPendente -> {
                Toast.makeText(activity, R.string.bib_apagar_limpeza_pendente, Toast.LENGTH_LONG).show()
                aoApagar()
            }
            ResultadoExclusao.FalhaAntesDeMover -> {
                activity.mostrarDialogo(AlertDialog.Builder(activity)
                    .setTitle(R.string.bib_apagar_falha_titulo)
                    .setMessage(activity.getString(R.string.bib_apagar_falha_msg, livro.titulo))
                    .setPositiveButton(R.string.bib_apagar_tentar_novamente) { _, _ ->
                        executarExclusao(activity, livro, aoApagar)
                    }
                    .setNegativeButton(android.R.string.cancel, null))
            }
        }
    }
}
