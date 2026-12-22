package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.QueueRepository
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import com.jonjonesbr.audiobookgen.domain.ResultadoAmostra
import com.jonjonesbr.audiobookgen.domain.posicaoDoRitmo
import com.jonjonesbr.audiobookgen.service.ConversionWorker
import com.jonjonesbr.audiobookgen.service.GuidedBookPrefsStore
import com.jonjonesbr.audiobookgen.service.QueueManager
import com.jonjonesbr.audiobookgen.tts.OnnxSynthBridge
import com.jonjonesbr.audiobookgen.tts.SilentWav
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

private const val PRAZO_MS = 60_000L
private const val PASSO_MS = 100L
private const val DURACAO_WAV_MS = 600
private const val RITMO_NOVO = 120
private const val VOZ_ANTIGA = "supertonic-f1"
private const val VOZ_NOVA = "supertonic-m1"

/** "Ouvir trecho do início" com motor falso: respostas antigas descartadas e uma só conversão. */
@RunWith(AndroidJUnit4::class)
class PreviaDoInicioNoAparelhoTest {

    private val instrumentacao = InstrumentationRegistry.getInstrumentation()
    private val contexto: Context = instrumentacao.targetContext

    @Test
    fun trocarVozECancelarDescartamAsRespostasEGeraUmaVezSo() {
        AppPrefs(contexto).apply {
            onboardingDone = true
            dicaBateriaVista = true
            ritmo = AppPrefs.RITMO_DEFAULT
        }
        val selo = System.currentTimeMillis()
        val entrada = File(contexto.cacheDir, "previa_$selo.txt").apply {
            writeText("Este é um teste curto da prévia antes de gerar o audiobook. ".repeat(8))
        }
        val livro = runBlocking {
            BibliotecaStore.importarArquivo(contexto, entrada, entrada.name, OrigemLivro.ARQUIVO, null)
        }
        val caminho = BibliotecaStore.arquivoDo(contexto, livro).absolutePath
        val bytesAntigos = byteArrayOf(1, 2, 3, 4)
        val audiobookAntigo = File(contexto.filesDir, "antigo_$selo.mp3").apply { writeBytes(bytesAntigos) }
        val amostra = File(contexto.cacheDir, "amostra_$selo.wav").apply {
            writeBytes(SilentWav.bytes(DURACAO_WAV_MS))
        }
        usarVoz(caminho, VOZ_ANTIGA)
        limparFilaETrabalhos()

        val pedidos = CopyOnWriteArrayList<PedidoDePreviaDoInicio>()
        val respostas = CopyOnWriteArrayList<CompletableDeferred<ResultadoAmostra>>()
        PreviaDoInicioController.motorParaTestes = { pedido ->
            val resposta = CompletableDeferred<ResultadoAmostra>()
            respostas += resposta
            pedidos += pedido
            resposta.await()
        }
        OnnxSynthBridge.sinteseParaTestes = { _, _, destino ->
            destino.writeBytes(SilentWav.bytes(DURACAO_WAV_MS))
            true
        }
        val monitor = instrumentacao.addMonitor(ConversoesActivity::class.java.name, null, false)
        val cenario = ActivityScenario.launch<LivroActivity>(
            Intent(contexto, LivroActivity::class.java)
                .putExtra(LivroActivity.EXTRA_ID, livro.id)
                .putExtra(LivroActivity.EXTRA_ABRIR_PAINEL_GERAR, true)
        )
        try {
            esperar("painel aberto") { runCatching { noPainel(R.id.btnGerarOuvirInicio) {} }.isSuccess }
            noPainel(R.id.seekGerarRitmo) { (it as SeekBar).progress = posicaoDoRitmo(RITMO_NOVO) }

            // Voz trocada antes da resposta.
            noPainel(R.id.btnGerarOuvirInicio) { it.performClick() }
            esperar("primeiro pedido") { pedidos.size == 1 }
            assertEquals(RITMO_NOVO, pedidos[0].ritmo)
            assertEquals(VOZ_ANTIGA, pedidos[0].voz)
            noPainel(R.id.btnGerarTrocarVoz) { it.performClick() }
            fecharSeletorDeVozes(cenario)
            usarVoz(caminho, VOZ_NOVA)
            responderEConferirDescarte(respostas[0], amostra)

            // Novo pedido com a voz nova, cancelado pelo próprio botão.
            noPainel(R.id.btnGerarOuvirInicio) { it.performClick() }
            esperar("segundo pedido") { pedidos.size == 2 }
            assertEquals(VOZ_NOVA, pedidos[1].voz)
            assertEquals(contexto.getString(R.string.previa_inicio_cancelar), rotuloDoBotao())
            noPainel(R.id.btnGerarOuvirInicio) { it.performClick() }
            responderEConferirDescarte(respostas[1], amostra)

            assertTrue("Fila deveria estar vazia antes da ação explícita", itensDaFila() == 0)
            assertTrue("Nenhuma conversão antes da ação explícita", trabalhos().isEmpty())

            noPainel(R.id.btnGerarAgora) { it.performClick() }
            esperar("conversão concluída") {
                val estados = trabalhos().map { it.state }
                if (WorkInfo.State.FAILED in estados) fail("Conversão falhou")
                estados == listOf(WorkInfo.State.SUCCEEDED)
            }
            assertEquals("Só uma conversão", 1, trabalhos().size)
            assertEquals("Gerar agora não usa a fila", 0, itensDaFila())
            assertArrayEquals(bytesAntigos, audiobookAntigo.readBytes())
        } finally {
            PreviaDoInicioController.motorParaTestes = null
            OnnxSynthBridge.sinteseParaTestes = null
            monitor.lastActivity?.finish()
            instrumentacao.removeMonitor(monitor)
            cenario.close()
            limparFilaETrabalhos()
            File(caminho).parentFile?.deleteRecursively()
            listOf(entrada, amostra, audiobookAntigo).forEach { it.delete() }
        }
    }

    private fun usarVoz(caminho: String, voz: String) =
        GuidedBookPrefsStore.save(contexto, caminho, voz, "onnx", 1f)

    /** Age na view do painel (um diálogo) direto na thread principal, sem depender de ela estar visível. */
    private fun noPainel(id: Int, acao: (View) -> Unit) {
        onView(withId(id)).inRoot(isDialog()).check { view, ausente ->
            if (view == null) throw ausente
            acao(view)
        }
    }

    private fun rotuloDoBotao(): String {
        var texto = ""
        noPainel(R.id.btnGerarOuvirInicio) { texto = (it as Button).text.toString() }
        return texto
    }

    private fun fecharSeletorDeVozes(cenario: ActivityScenario<LivroActivity>) {
        esperar("seletor de vozes fechado") {
            var fechado = false
            cenario.onActivity { activity ->
                val seletor = activity.supportFragmentManager.fragments.filterIsInstance<VoiceBottomSheet>()
                    .firstOrNull { it.dialog != null }
                seletor?.dismiss()
                fechado = seletor != null
            }
            fechado
        }
        instrumentacao.waitForIdleSync()
    }

    private fun responderEConferirDescarte(resposta: CompletableDeferred<ResultadoAmostra>, amostra: File) {
        resposta.complete(ResultadoAmostra.Pronta(amostra.absolutePath))
        instrumentacao.waitForIdleSync()
        assertEquals(contexto.getString(R.string.previa_inicio_ouvir), rotuloDoBotao())
    }

    private fun trabalhos(): List<WorkInfo> =
        WorkManager.getInstance(contexto).getWorkInfosForUniqueWork(ConversionWorker.WORK_NAME).get()

    private fun itensDaFila(): Int {
        val prefs = contexto.getSharedPreferences("audiobookgen_prefs", Context.MODE_PRIVATE)
        return QueueManager.items.size + runBlocking { QueueRepository.get(contexto).loadItems(prefs) }.size
    }

    private fun limparFilaETrabalhos() {
        QueueManager.replaceAll(emptyList())
        runBlocking { QueueRepository.get(contexto).replaceAll(emptyList()) }
        WorkManager.getInstance(contexto).apply {
            cancelUniqueWork(ConversionWorker.WORK_NAME).result.get()
            pruneWork().result.get()
        }
    }

    private fun esperar(oQue: String, condicao: () -> Boolean) {
        val prazo = SystemClock.uptimeMillis() + PRAZO_MS
        while (!condicao()) {
            if (SystemClock.uptimeMillis() > prazo) fail("Esgotou o tempo esperando: $oQue")
            SystemClock.sleep(PASSO_MS)
        }
    }
}
