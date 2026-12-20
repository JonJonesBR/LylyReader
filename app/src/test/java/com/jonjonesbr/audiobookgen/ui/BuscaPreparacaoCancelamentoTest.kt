package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.ReaderUiState
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.util.prepararParaBusca
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BuscaPreparacaoCancelamentoTest {

    @Test
    fun cancelaPreparacaoNoIntervaloEmLivroGrande() {
        val total = 10_000
        val paragrafos = List(total) { i ->
            Paragrafo(texto = "Parágrafo número $i com conteúdo de teste", charOffset = i * 40, indiceCapitulo = 0)
        }
        var chamadas = 0
        var cancelado = false

        try {
            prepararParagrafosParaBusca(
                paragrafos = paragrafos,
                conferirCancelamento = {
                    if (cancelado) throw CancellationException("cancelado no teste")
                },
                preparar = { texto ->
                    chamadas++
                    if (chamadas == BUSCA_CONFERE_CANCELAMENTO_A_CADA) {
                        cancelado = true
                    }
                    prepararParaBusca(texto)
                }
            )
            fail("Esperava CancellationException após o primeiro intervalo")
        } catch (_: CancellationException) {
            // Deve parar na verificação seguinte: até no máximo um intervalo além do primeiro.
            val limite = BUSCA_CONFERE_CANCELAMENTO_A_CADA * 2
            assertTrue("Esperava <= $limite chamadas, obteve $chamadas", chamadas <= limite)
            assertTrue("Esperava >= $BUSCA_CONFERE_CANCELAMENTO_A_CADA chamadas, obteve $chamadas", chamadas >= 200)
        }
    }

    @Test
    fun preparaComAcentosEEspacosSemPerderOrdem() {
        val paragrafos = listOf(
            Paragrafo("Primeiro coração aberto", 0, 0),
            Paragrafo("Segundo   capítulo", 24, 0),
            Paragrafo("Terceiro trecho normal", 44, 0)
        )
        val preparados = prepararParagrafosParaBusca(paragrafos)
        assertEquals(3, preparados.size)
        assertEquals("primeiro coracao aberto", preparados[0].normal)
        assertEquals("segundo capitulo", preparados[1].normal)
        assertEquals("terceiro trecho normal", preparados[2].normal)
    }

    @Test
    fun buscaACanceladaPorBFecharReabrirTrocarAcentosBrancoENavegar() {
        val vm = criarViewModel()
        val livroA = textoDe(
            "Início alfa",
            "Coração partido aqui",
            "Meio alfa",
            "Fim alfa"
        )
        definirTexto(vm, livroA)
        vm.toggleBusca()

        // A cancelada por B durante o debounce: só B é publicado.
        vm.buscarTexto("alfa")
        vm.buscarTexto("coracao")
        aguardar { vm.uiState.value.buscaResultados == listOf(1) }
        assertEquals(listOf(1), vm.uiState.value.buscaResultados)
        assertEquals(0, vm.uiState.value.buscaIndiceAtual)

        // Consulta em branco limpa resultados.
        vm.buscarTexto("   ")
        assertTrue(vm.uiState.value.buscaResultados.isEmpty())
        assertEquals(-1, vm.uiState.value.buscaIndiceAtual)

        // Fechar busca cancela consulta pendente.
        vm.buscarTexto("alfa")
        vm.toggleBusca()
        avancarDebounce()
        assertTrue(vm.uiState.value.buscaResultados.isEmpty())
        assertEquals(-1, vm.uiState.value.buscaIndiceAtual)

        // Reabrir no mesmo livro encontra e navega circularmente.
        vm.toggleBusca()
        vm.buscarTexto("alfa")
        aguardar { vm.uiState.value.buscaResultados == listOf(0, 2, 3) }
        assertEquals(0, vm.uiState.value.buscaIndiceAtual)
        vm.navegarBusca(-1)
        assertEquals(2, vm.uiState.value.buscaIndiceAtual)
        vm.navegarBusca(1)
        assertEquals(0, vm.uiState.value.buscaIndiceAtual)

        // Troca de livro não reaproveita cache nem resultados do anterior.
        val livroB = textoDe("Outro texto", "Beta exclusivo", "Último beta")
        definirTexto(vm, livroB)
        vm.buscarTexto("alfa")
        aguardar { vm.uiState.value.buscaResultados.isEmpty() }
        vm.buscarTexto("beta")
        aguardar { vm.uiState.value.buscaResultados == listOf(1, 2) }
        assertEquals(listOf(1, 2), vm.uiState.value.buscaResultados)
    }

    private fun criarViewModel(): ReaderViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        return ReaderViewModel(app)
    }

    @Suppress("UNCHECKED_CAST")
    private fun definirTexto(vm: ReaderViewModel, texto: TextoExtraido) {
        val campo = ReaderViewModel::class.java.getDeclaredField("_uiState")
        campo.isAccessible = true
        val flow = campo.get(vm) as MutableStateFlow<ReaderUiState>
        flow.update { it.copy(texto = texto, textoLimpo = null) }
    }

    private fun textoDe(vararg linhas: String): TextoExtraido {
        var offset = 0
        val paragrafos = linhas.map { linha ->
            val p = Paragrafo(linha, offset, 0)
            offset += linha.length + 1
            p
        }
        return TextoExtraido(emptyList(), paragrafos, offset)
    }

    private fun avancarDebounce() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun aguardar(timeoutMs: Long = 3_000L, condicao: () -> Boolean) {
        avancarDebounce()
        val inicio = System.currentTimeMillis()
        while (System.currentTimeMillis() - inicio < timeoutMs) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condicao()) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condição não satisfeita em ${timeoutMs}ms", condicao())
    }
}
