package com.jonjonesbr.audiobookgen.ui

import android.content.Context
import android.content.Intent
import android.graphics.PointF
import android.graphics.Rect
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.service.GuidedPlaybackBridge
import com.jonjonesbr.audiobookgen.ui.apoio.Gestos
import com.jonjonesbr.audiobookgen.ui.apoio.LivroNoAparelho
import com.jonjonesbr.audiobookgen.ui.apoio.RegrasDoLeitor
import com.jonjonesbr.audiobookgen.ui.apoio.TEMPO_LIMITE_ESPERA_MS
import com.jonjonesbr.audiobookgen.ui.apoio.VozFalsa
import com.jonjonesbr.audiobookgen.ui.apoio.esperarAte
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Continuidade entre modos (L01) com toques reais: toque no parágrafo no "Ler sem áudio", "Ouvir daqui" na folha e
 * volta ao modo silencioso pelo menu da guiada, na rolagem e no modo páginas.
 */
@RunWith(AndroidJUnit4::class)
class ContinuidadeNoAparelhoTest {

    @get:Rule
    val regras = RegrasDoLeitor()

    private val instrumentacao = InstrumentationRegistry.getInstrumentation()

    @Test
    fun rolagemVaiEVoltaDoMesmoParagrafo() = idaEVolta(paginado = false)

    @Test
    fun paginasVaiEVoltaDoMesmoParagrafo() = idaEVolta(paginado = true)

    private fun idaEVolta(paginado: Boolean) {
        val contexto = instrumentacao.targetContext
        AppPrefs(contexto).readerRolagemHorizontal = paginado
        regras.usarVoz(VozFalsa.longa(contexto))
        // Com a guiada tocando o app nunca fica ocioso: o UiAutomator não pode esperar o tempo cheio.
        val configurador = Configurator.getInstance()
        val ociosidadeAntes = configurador.getWaitForIdleTimeout()
        configurador.setWaitForIdleTimeout(ESPERA_OCIOSA_MS)
        try {
            val arquivo = abrirSilencioso(contexto)

            tocarNoItem(contexto, "itemParagrafoOuvir")
            esperar("guiada tocando o parágrafo tocado") {
                GuidedPlaybackBridge.manager?.state?.value?.let { it.isPlaying && it.index == ALVO } == true &&
                    leitorUnico(somenteLeitura = false) != null
            }

            tocarNaView(R.id.btnReaderOpcoes)
            tocarNoItem(contexto, "itemAcaoIniciarGuiada")
            esperar("volta ao modo silencioso, com uma só tela e sem narração") {
                val leitor = leitorUnico(somenteLeitura = true)
                leitor != null && Gestos.textoDoParagrafoOuNulo(leitor, ALVO)?.isShown == true &&
                    GuidedPlaybackBridge.manager?.state?.value?.isPlaying != true
            }
            assertEquals(ALVO, AppPrefs(contexto).posicaoLeitura(arquivo, -1))
        } finally {
            configurador.setWaitForIdleTimeout(ociosidadeAntes)
            // As telas abertas pela troca não são do cenário da regra.
            instrumentacao.runOnMainSync { leitoresVivos().forEach { it.finish() } }
        }
    }

    /** Abre o "Ler sem áudio" e dá um toque real numa palavra do parágrafo [ALVO]. Devolve o caminho do livro. */
    private fun abrirSilencioso(contexto: Context): String {
        val arquivo = LivroNoAparelho.gravarLivroNoCache()
        val intent = Intent(contexto, ReaderActivity::class.java)
            .putExtra(ReaderActivity.EXTRA_CAMINHO, arquivo.absolutePath)
            .putExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, true)
        val scenario = regras.abrir(intent)
        var ponto: PointF? = null
        esperarAte(scenario, "parágrafo pronto para o toque") { a ->
            val texto = Gestos.textoDoParagrafoOuNulo(a, ALVO)
            if (texto?.isShown == true && texto.layout != null && !texto.isLayoutRequested) {
                ponto = Gestos.pontoDaPalavraNoTexto(texto, ALVO, PALAVRA)
            }
            ponto != null
        }
        regras.fecharDialogosDoSistema()
        val alvo = checkNotNull(ponto)
        Gestos.toqueCurto(alvo.x, alvo.y)
        return arquivo.absolutePath
    }

    private fun tocarNaView(id: Int) {
        var centro: PointF? = null
        esperar("botão à vista") {
            val view = leitorUnico(somenteLeitura = false)?.findViewById<View>(id)
            if (view?.isShown == true && view.width > 0) {
                val posicao = IntArray(2)
                view.getLocationOnScreen(posicao)
                centro = PointF(posicao[0] + view.width / 2f, posicao[1] + view.height / 2f)
            }
            centro != null
        }
        val alvo = checkNotNull(centro)
        Gestos.toqueCurto(alvo.x, alvo.y)
    }

    /** Toque real num item de folha inferior, só depois que ele para de se mover (a folha sobe animada). */
    private fun tocarNoItem(contexto: Context, nome: String) {
        val device = UiDevice.getInstance(instrumentacao)
        val fim = System.currentTimeMillis() + TEMPO_LIMITE_ESPERA_MS
        var anterior: Rect? = null
        while (System.currentTimeMillis() < fim) {
            val atual = try {
                device.findObject(By.res(contexto.packageName, nome))?.visibleBounds
            } catch (_: StaleObjectException) {
                null
            }
            if (atual != null && atual == anterior) {
                Gestos.toqueCurto(atual.exactCenterX(), atual.exactCenterY())
                return
            }
            anterior = atual
            Thread.sleep(INTERVALO_MS)
        }
        fail("Item '$nome' não apareceu parado na tela")
    }

    /** Como [esperarAte], mas sem cenário: depois da troca de modo, a tela é outra instância. */
    private fun esperar(descricao: String, condicao: () -> Boolean) {
        val fim = System.currentTimeMillis() + TEMPO_LIMITE_ESPERA_MS
        while (System.currentTimeMillis() < fim) {
            var pronto = false
            instrumentacao.runOnMainSync { pronto = condicao() }
            if (pronto) return
            Thread.sleep(INTERVALO_MS)
        }
        fail("Tempo esgotado: $descricao")
    }

    /** Só na thread principal. */
    private fun leitoresVivos(): List<ReaderActivity> =
        Stage.values().filter { it != Stage.DESTROYED }
            .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }
            .filterIsInstance<ReaderActivity>()

    /** O único Leitor vivo, se está em primeiro plano e no modo pedido. Só na thread principal. */
    private fun leitorUnico(somenteLeitura: Boolean): ReaderActivity? {
        val leitor = leitoresVivos().singleOrNull() ?: return null
        val naFrente = leitor in ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        val modo = leitor.intent.getBooleanExtra(ReaderActivity.EXTRA_SOMENTE_LEITURA, false)
        return leitor.takeIf { naFrente && modo == somenteLeitura }
    }

    private companion object {
        /** Índice tocado (o segundo parágrafo, à vista sem rolar) e uma palavra dele. */
        const val ALVO = 1
        const val PALAVRA = "cozinha"
        const val INTERVALO_MS = 100L
        const val ESPERA_OCIOSA_MS = 500L
    }
}
