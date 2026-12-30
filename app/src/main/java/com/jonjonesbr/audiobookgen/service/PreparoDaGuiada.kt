package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.tts.TtsSynthesizer
import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import kotlinx.coroutines.CoroutineScope

/**
 * Preparo do capítulo (pré-renderização) da leitura guiada: junta o [PreparoDeCapitulo] (o trabalho em segundo
 * plano) e as [UnidadesDaGuiada] (as mesmas divisões de play()). Saiu do [GuidedPlayerManager], que só delega.
 */
internal class PreparoDaGuiada(
    private val context: Context,
    private val coroutineScope: CoroutineScope,
    private val appPrefs: AppPrefs,
    private val reproducaoPorFalantes: ReproducaoPorFalantes,
    private val callbacks: Callbacks
) {
    /** Estado e ações do GuidedPlayerManager que o preparo consulta ou dispara. */
    @Suppress("LongParameterList")
    class Callbacks(
        val paragrafos: () -> List<Paragrafo>,
        val vozEMotorAtuais: () -> Pair<String, String>,
        val estadoDaLeitura: () -> GuidedState,
        val leituraPausada: () -> Boolean,
        val leituraSintetizando: () -> Boolean,
        val criarSintetizador: (motor: String) -> TtsSynthesizer,
        val liberarGerenciador: () -> Unit
    )

    private val preparo: PreparoDeCapitulo = PreparoDeCapitulo(
        context,
        coroutineScope,
        PreparoDeCapitulo.Callbacks(
            ritmoAtual = { appPrefs.ritmo },
            vozAtual = { callbacks.vozEMotorAtuais().first },
            estadoDaLeitura = { callbacks.estadoDaLeitura() },
            leituraPausada = { callbacks.leituraPausada() },
            leituraSintetizando = { callbacks.leituraSintetizando() },
            criarSintetizador = { motor -> callbacks.criarSintetizador(motor) },
            liberarGerenciador = { callbacks.liberarGerenciador() }
        )
    )

    /** Montagem das unidades do preparo: parágrafos, voz/motor e as mesmas divisões de play(). */
    private val unidades: UnidadesDaGuiada = UnidadesDaGuiada(
        UnidadesDaGuiada.Callbacks(
            paragrafos = { callbacks.paragrafos() },
            vozEMotorAtual = { callbacks.vozEMotorAtuais() },
            planoMultiVoz = { indice, voz -> reproducaoPorFalantes.planoMultiVoz(indice, voz) },
            vozUnicaDePersonagem = { indice, voz -> reproducaoPorFalantes.vozUnicaDePersonagem(indice, voz) },
            oracoesDoParagrafo = { texto, voz -> oracoesDoParagrafo(texto, voz) }
        )
    )

    /** A tela que iniciou o preparo já foi fechada: libera o gerenciador quando o preparo terminar. */
    var liberarAoFim: Boolean
        get() = preparo.liberarAoFim
        set(valor) { preparo.liberarAoFim = valor }

    fun contarUnidades(desde: Int, ate: Int): Int = unidades.contarUnidadesParaPreparo(desde, ate)

    /** Motor lento: o preparo só anda com a leitura parada. Só para a nota da confirmação (rb-25). */
    fun esperaALeitura(): Boolean = unidades.preparoEsperaALeitura()

    fun ativo(): Boolean = preparo.ativo()

    fun cancelar() {
        preparo.cancelar()
    }

    fun soltarCancelamentoDoBridge() {
        preparo.soltarCancelamentoDoBridge()
    }

    /** Começa a preparar os parágrafos [desde]..[ate]. [titulo] aparece na notificação. */
    fun iniciar(desde: Int, ate: Int, titulo: String) {
        if (preparo.ativo()) return
        val ritmo = appPrefs.ritmo
        val (voz, motor) = callbacks.vozEMotorAtuais()
        val motorEfetivo = VoiceCatalog.effectiveEngine(voz, motor)
        preparo.iniciar(
            unidades.unidadesDoCapitulo(desde, ate, voz, motorEfetivo), voz, ritmo, motorEfetivo, titulo
        )
    }
}
