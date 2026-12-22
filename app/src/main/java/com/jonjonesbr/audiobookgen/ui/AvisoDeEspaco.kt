package com.jonjonesbr.audiobookgen.ui

import android.content.Intent
import android.text.format.Formatter
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.ExtractTextUseCase
import com.jonjonesbr.audiobookgen.domain.ExtractionResult
import com.jonjonesbr.audiobookgen.domain.SituacaoDeEspaco
import com.jonjonesbr.audiobookgen.domain.bytesPorSegundoDoBloco
import com.jonjonesbr.audiobookgen.domain.classificarEspaco
import com.jonjonesbr.audiobookgen.domain.contarPalavras
import com.jonjonesbr.audiobookgen.domain.copiasNoPico
import com.jonjonesbr.audiobookgen.domain.estimarDuracaoDoAudio
import com.jonjonesbr.audiobookgen.domain.picoDaConversao
import com.jonjonesbr.audiobookgen.service.AjustesDoLivro
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.time.Duration

/**
 * Aviso de pouco espaço para converter, no painel Gerar audiobook e antes de iniciar a fila. Só alerta: a
 * previsão é estimativa e não bloqueia nem apaga nada.
 */
class AvisoDeEspaco(private val activity: AppCompatActivity) {

    private var texto: TextView? = null
    private var botao: View? = null
    private var pico: Long? = null
    private var consulta: Job? = null
    private var verificandoFila = false

    fun ligar(vista: View) {
        texto = vista.findViewById(R.id.tvGerarEspaco)
        botao = vista.findViewById<View>(R.id.btnGerarEspaco).apply { setOnClickListener { abrirArmazenamento() } }
    }

    fun desligar() {
        consulta?.cancel()
        texto = null
        botao = null
        pico = null
    }

    fun mostrar(duracao: Duration, voz: String, motor: String) {
        pico = picoDaConversao(duracao.inWholeSeconds, bytesPorSegundoDoBloco(voz, motor), copiasNoPico(motor))
        reavaliar()
    }

    /** Consulta o espaço livre de novo (ao voltar para a tela, por exemplo). */
    fun reavaliar() {
        val linha = texto ?: return
        consulta?.cancel()
        consulta = activity.lifecycleScope.launch {
            val previsto = pico
            val livre = espacoLivre()
            val risco = classificarEspaco(livre, previsto) == SituacaoDeEspaco.RISCO
            if (risco) linha.text = mensagem(previsto ?: 0L, livre)
            linha.visibility = if (risco) View.VISIBLE else View.GONE
            botao?.visibility = linha.visibility
        }
    }

    /**
     * Antes de iniciar o item da fila: true segue. Sem previsão (texto ilegível) segue sem perguntar. Um segundo
     * toque durante a verificação devolve false.
     */
    suspend fun podeIniciarDaFila(caminho: String): Boolean {
        if (verificandoFila) return false
        verificandoFila = true
        try {
            val resultado = ExtractTextUseCase(activity).invoke(caminho) as? ExtractionResult.Success
            val previsto = resultado?.let { extraido ->
                val ajustes = AjustesDoLivro.resolver(activity, caminho)
                val motor = VoiceCatalog.effectiveEngine(ajustes.voz, ajustes.motor)
                val palavras = withContext(Dispatchers.Default) {
                    contarPalavras(extraido.texto.paragrafos.map { it.texto })
                }
                val duracao = estimarDuracaoDoAudio(palavras, ajustes.ritmo)
                val taxa = bytesPorSegundoDoBloco(ajustes.voz, motor)
                picoDaConversao(duracao.inWholeSeconds, taxa, copiasNoPico(motor))
            }
            val livre = espacoLivre()
            val risco = classificarEspaco(livre, previsto) == SituacaoDeEspaco.RISCO
            return !risco || perguntar(mensagem(previsto ?: 0L, livre))
        } finally {
            verificandoFila = false
        }
    }

    private suspend fun espacoLivre(): Long = withContext(Dispatchers.IO) { activity.filesDir.usableSpace }

    private fun mensagem(previsto: Long, livre: Long): String = activity.getString(
        R.string.espaco_conversao_risco,
        Formatter.formatShortFileSize(activity, previsto),
        Formatter.formatShortFileSize(activity, livre)
    )

    private suspend fun perguntar(mensagem: String): Boolean = suspendCancellableCoroutine { continuacao ->
        var seguir = false
        val dialogo = AlertDialog.Builder(activity)
            .setTitle(R.string.espaco_conversao_titulo)
            .setMessage(mensagem)
            .setPositiveButton(R.string.espaco_conversao_iniciar) { _, _ -> seguir = true }
            .setNeutralButton(R.string.espaco_conversao_liberar) { _, _ -> abrirArmazenamento() }
            .setNegativeButton(R.string.btn_cancelar, null)
            .setOnDismissListener { if (continuacao.isActive) continuacao.resume(seguir) }
            .show()
        continuacao.invokeOnCancellation { dialogo.dismiss() }
    }

    private fun abrirArmazenamento() {
        val ajustes = Intent(activity, SettingsActivity::class.java)
        activity.startActivity(ajustes.putExtra(SettingsActivity.EXTRA_ABA, SettingsActivity.ABA_DADOS))
    }
}
