package com.jonjonesbr.audiobookgen.tts

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import java.io.File

/** Limite de espera de cada síntese de teste, para nunca pendurar. */
internal const val TIMEOUT_DE_TESTE_MS = 10_000L

/** Texto e voz usados nas sínteses de teste; os serviços falsos não leem nada disso. */
internal const val TEXTO_DE_TESTE = "Um texto curto para o teste."
internal const val VOZ_DE_TESTE = "voz-de-teste"

/** Respostas roteirizadas dos serviços falsos; cada teste ajusta antes de sintetizar. */
internal class ServicoFalso {
    /** Resposta de synthesize (o que o processo devolveria ao cliente). */
    @Volatile var resposta: () -> String = { "" }

    /** Resposta de createVoice (só o NeuTTS usa). */
    @Volatile var respostaVoz: () -> String = { "" }
}

/**
 * Contexto que simula bindService/unbindService para os clientes de processo isolado.
 * Fica no lugar da Application: tudo o que não é vínculo passa para ela (SharedPreferences, pacote).
 */
internal class ContextoDeVozFalso(
    base: Application,
    private val fabricas: Map<String, () -> IBinder>
) : ContextWrapper(base) {
    private val vinculos = LinkedHashMap<ServiceConnection, ComponentName>()

    /** Quando true, bindService recusa o vínculo (devolve false), como o sistema faz em caso de falha. */
    var recusarBind = false

    /** Quantos vínculos foram aceitos desde a criação deste contexto. */
    var vinculosFeitos = 0
        private set

    /** Vínculos que ainda não foram desfeitos com unbindService. */
    val vivos: Int get() = vinculos.size

    fun vivosDe(classe: Class<*>): Int = vinculos.values.count { it.className == classe.name }

    /** Simula a queda do processo: avisa as conexões da classe sem desfazer o vínculo (quem desfaz é o cliente). */
    fun simularQueda(classe: Class<*>, morrendoVinculo: Boolean) {
        val alvos = vinculos.filterValues { it.className == classe.name }.toList()
        for ((conexao, componente) in alvos) {
            if (morrendoVinculo) conexao.onBindingDied(componente) else conexao.onServiceDisconnected(componente)
        }
    }

    override fun getApplicationContext(): Context = this

    override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
        val componente = service.component
        val fabrica = componente?.let { fabricas[it.className] }
        if (recusarBind || componente == null || fabrica == null) return false
        vinculos[conn] = componente
        vinculosFeitos++
        conn.onServiceConnected(componente, fabrica())
        return true
    }

    override fun unbindService(conn: ServiceConnection) {
        vinculos.remove(conn)
    }
}

/** Um motor de voz da tabela: classe do serviço, cliente, binder falso e a síntese em si. */
internal class MotorDeTeste(
    val nome: String,
    val classe: Class<*>,
    val cliente: ClienteDeProcessoIsolado,
    val mensagemMorte: String,
    val criarBinder: (ServicoFalso) -> IBinder,
    val sintetizar: suspend (Context, File) -> String?
)

/** Arquivo de saída fictício: os clientes só repassam o caminho ao serviço. */
internal val ARQUIVO_DE_TESTE = File("saida-de-teste.wav")

/** Tabela dos sete motores com síntese pela API pública do cliente. */
internal fun motoresDeTeste(): List<MotorDeTeste> =
    motoresComVelocidade() + motoresSemVelocidade() + motoresComProtocoloProprio()

private fun motoresComVelocidade(): List<MotorDeTeste> = listOf(
    MotorDeTeste(
        nome = "Paradee",
        classe = ParadeeSynthService::class.java,
        cliente = ParadeeProcessClient,
        mensagemMorte = "o processo isolado do Paradee foi encerrado durante a síntese",
        criarBinder = { s ->
            object : IParadeeSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, speed: Float, paraReproducao: Boolean
                ): String = s.resposta()

                override fun preAquecer(voiceId: String): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> ParadeeProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida, 1f) }
    ),
    MotorDeTeste(
        nome = "TinyVoca",
        classe = TinyVocaSynthService::class.java,
        cliente = TinyVocaProcessClient,
        mensagemMorte = "o processo isolado do TinyVoca foi encerrado durante a síntese",
        criarBinder = { s ->
            object : ITinyVocaSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, speed: Float, paraReproducao: Boolean
                ): String = s.resposta()

                override fun preAquecer(voiceId: String): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> TinyVocaProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida, 1f) }
    ),
    MotorDeTeste(
        nome = "Kitten",
        classe = KittenSynthService::class.java,
        cliente = KittenProcessClient,
        mensagemMorte = "processo :kitten encerrado durante a síntese",
        criarBinder = { s ->
            object : IKittenSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, speed: Float, paraReproducao: Boolean
                ): String = s.resposta()

                override fun preAquecer(voiceId: String): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> KittenProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida, 1f) }
    )
)

@Suppress("LongMethod") // uma entrada por motor
private fun motoresSemVelocidade(): List<MotorDeTeste> = listOf(
    MotorDeTeste(
        nome = "Phonon",
        classe = PhononSynthService::class.java,
        cliente = PhononProcessClient,
        mensagemMorte = "o processo isolado do Phonon foi encerrado durante a síntese",
        criarBinder = { s ->
            object : IPhononSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, paraReproducao: Boolean
                ): String =
                    s.resposta()

                override fun preAquecer(voiceId: String): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> PhononProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida) }
    ),
    MotorDeTeste(
        nome = "Moss",
        classe = MossSynthService::class.java,
        cliente = MossProcessClient,
        mensagemMorte = "o processo isolado do Moss foi encerrado durante a síntese",
        criarBinder = { s ->
            object : IMossSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, paraReproducao: Boolean
                ): String =
                    s.resposta()

                override fun preAquecer(voiceId: String): String = s.resposta()

                override fun converter(pasta: String): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> MossProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida) }
    ),
    MotorDeTeste(
        nome = "Zonos",
        classe = ZonosSynthService::class.java,
        cliente = ZonosProcessClient,
        mensagemMorte = "o processo isolado do ZONOS3-Mini foi encerrado durante a síntese",
        criarBinder = { s ->
            object : IZonosSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, paraReproducao: Boolean
                ): String =
                    s.resposta()

                override fun preAquecer(voiceId: String): String = s.resposta()

                override fun converter(origem: String, destino: String): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> ZonosProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida) }
    ),
    MotorDeTeste(
        nome = "Pokka",
        classe = PokkaSynthService::class.java,
        cliente = PokkaProcessClient,
        mensagemMorte = "o processo isolado do Pokka foi encerrado durante a síntese",
        criarBinder = { s ->
            object : IPokkaSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, paraReproducao: Boolean
                ): String =
                    s.resposta()

                override fun preAquecer(voiceId: String): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> PokkaProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida) }
    )
)

/** NeuTTS (prefixos e criação de voz) e Pocket (passos, temperatura e threads). */
private fun motoresComProtocoloProprio(): List<MotorDeTeste> = listOf(
    MotorDeTeste(
        nome = "NeuTTS",
        classe = NeuTtsSynthService::class.java,
        cliente = NeuTtsProcessClient,
        mensagemMorte = "o processo isolado do NeuTTS foi encerrado durante a síntese",
        criarBinder = { s ->
            object : INeuTtsSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, paraReproducao: Boolean
                ): String =
                    s.resposta()

                override fun createVoice(
                    wav24kPath: String, transcript: String, language: String, outMtvPath: String,
                    paraReproducao: Boolean
                ): String = s.respostaVoz()

                override fun preAquecer(voiceId: String): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> NeuTtsProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida) }
    ),
    MotorDeTeste(
        nome = "Pocket",
        classe = PocketSynthService::class.java,
        cliente = PocketProcessClient,
        mensagemMorte = "o processo isolado do Pocket TTS foi encerrado durante a síntese",
        criarBinder = { s ->
            object : IPocketSynthService.Stub() {
                override fun synthesize(
                    text: String, voiceId: String, outPath: String, lsdSteps: Int, temperature: Float,
                    threads: Int, paraReproducao: Boolean
                ): String = s.resposta()

                override fun preAquecer(
                    voiceId: String, lsdSteps: Int, temperature: Float, threads: Int
                ): String = s.resposta()
            }
        },
        sintetizar = { ctx, saida -> PocketProcessClient.synthesize(ctx, TEXTO_DE_TESTE, VOZ_DE_TESTE, saida) }
    )
)

/** Fábricas de binder de todos os motores, ligadas ao mesmo [ServicoFalso]. */
internal fun fabricasDeTodosOsMotores(servico: ServicoFalso): Map<String, () -> IBinder> =
    motoresDeTeste().associate { motor -> motor.classe.name to { motor.criarBinder(servico) } }

/** Morte do processo: o binder falso lança DeadObjectException, como o IPC real faz. */
internal fun morrerNoMeio(): String = throw DeadObjectException()

/** Sintetiza no motor com o contexto falso, com limite de espera. */
internal fun sintetizarNoTeste(contexto: ContextoDeVozFalso, motor: MotorDeTeste): String? = runBlocking {
    withTimeout(TIMEOUT_DE_TESTE_MS) { motor.sintetizar(contexto, ARQUIVO_DE_TESTE) }
}

/** Solta o motor e confere que nenhum vínculo dele ficou vivo. */
internal fun soltarNoTeste(contexto: ContextoDeVozFalso, motor: MotorDeTeste) {
    motor.cliente.desconectarSeOcioso(contexto)
    assertEquals("[${motor.nome}] vínculo sobrou depois de soltar", 0, contexto.vivosDe(motor.classe))
}

/** Prefixo que o serviço põe antes de um erro (só o NeuTTS usa); os outros devolvem o texto puro. */
internal fun prefixoDeErroDo(motor: MotorDeTeste): String =
    if (motor.nome == "NeuTTS") NeuTtsSynthService.PREFIXO_ERRO else ""
