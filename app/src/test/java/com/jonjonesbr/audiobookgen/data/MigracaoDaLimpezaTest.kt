package com.jonjonesbr.audiobookgen.data

import android.content.Context
import com.jonjonesbr.audiobookgen.domain.Paragrafo
import com.jonjonesbr.audiobookgen.domain.ItemMigrado
import com.jonjonesbr.audiobookgen.domain.OfflineSpeakerAttributor
import com.jonjonesbr.audiobookgen.domain.SpeakerAiStore
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionStore
import com.jonjonesbr.audiobookgen.domain.SpeakerEdits
import com.jonjonesbr.audiobookgen.domain.SpeakerEditsStore
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.domain.VERSAO_DA_LIMPEZA
import com.jonjonesbr.audiobookgen.domain.analisarPersonagens
import com.jonjonesbr.audiobookgen.domain.posicaoMigrada
import com.jonjonesbr.audiobookgen.domain.versoesAMigrar
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Migração da limpeza: cada item carrega a própria versão, só os itens da versão antiga são mexidos, e uma
 * interrupção no meio dá o mesmo resultado quando roda de novo. O Python é trocado por um falso (ver [Dependencias]).
 */
class MigracaoDaLimpezaTest {

    private lateinit var raiz: File
    private lateinit var ctx: Context
    private val caminho = "/livro"

    @Before
    fun setUp() {
        raiz = Files.createTempDirectory("migracao_limpeza").toFile()
        ctx = PrefsEmMemoria.contexto(raiz)
    }

    @After
    fun tearDown() {
        raiz.deleteRecursively()
    }

    private fun texto(paragrafos: List<String>): TextoExtraido = TextoExtraido(
        capitulos = emptyList(),
        paragrafos = paragrafos.map { Paragrafo(it, 0, 0) },
        totalChars = paragrafos.sumOf { it.length },
    )

    private fun textos(antigos: List<String>, novos: List<String>) =
        MigracaoDaLimpeza.Textos(bruto = texto(antigos), formato = "epub", limpo = texto(novos))

    /** Python de mentira: o parágrafo antigo i vai para mapa[i]; cada item vai para o índice do seu parágrafo. */
    private fun pythonFalso(mapa: List<Int>, antigos: List<String>, novos: List<String>) =
        MigradorDaLimpeza { _, _, _, entradas ->
            Saida(
                antigos = antigos,
                novos = novos,
                mapa = mapa,
                exatos = mapa.map { true },
                itens = entradas.associate { entrada ->
                    entrada.id to ItemMigrado(
                        entrada.id, mapa[entrada.indice], entrada.inicio, entrada.fim, entrada.trecho,
                    )
                },
            )
        }

    private fun dependencias(migrador: MigradorDaLimpeza, aposGravarItens: () -> Unit = {}) = Dependencias(
        versaoAtual = 2,
        pythonPronto = { true },
        blacklist = { emptyList() },
        migrador = migrador,
        aposGravarItens = aposGravarItens,
    )

    private fun prefs() = AppPrefs(ctx)

    private fun livroComItensDaVersao1() {
        // Posição 2 de 3, gravada pela versão 1. Um marcador e um destaque também da versão 1.
        prefs().restaurarLeitura(caminho, 2, 3, 1)
        val marcador = """[{"id":"m","caminhoLivro":"$caminho","nome":"M","indiceParagrafo":1,"ts":1}]"""
        BookmarkStore.importarMerge(ctx, marcador)
        val destaque = listOf(
            "\"id\":\"d\"", "\"caminhoLivro\":\"$caminho\"", "\"indiceParagrafo\":2", "\"inicio\":0", "\"fim\":1",
            "\"nota\":\"\"", "\"ts\":1", "\"trecho\":\"C\"",
        ).joinToString(",", prefix = "[{", postfix = "}]")
        HighlightStore.importarMerge(ctx, destaque)
    }

    @Test
    fun itemNaVersaoAtualNaoEMexido() {
        // "a" traz outra versão (2): a migração da versão 1 não pode mudar o parágrafo dele.
        val json = """[
            {"id":"a","caminhoLivro":"/livro","nome":"A","indiceParagrafo":3,"ts":1,"limpeza":2},
            {"id":"b","caminhoLivro":"/livro","nome":"B","indiceParagrafo":5,"ts":2,"limpeza":1}
        ]"""
        BookmarkStore.importarMerge(ctx, json)
        BookmarkStore.aplicarMigracaoDaLimpeza(
            ctx,
            "/livro",
            1,
            mapOf(
                "a" to ItemMigrado("a", 9, 0, 0, ""),
                "b" to ItemMigrado("b", 7, 0, 0, ""),
            ),
        )
        val porId = BookmarkStore.listarPara(ctx, "/livro").associateBy { it.id }
        assertEquals(3, porId.getValue("a").indiceParagrafo)
        assertEquals(2, porId.getValue("a").versaoLimpeza)
        assertEquals(7, porId.getValue("b").indiceParagrafo)
        assertEquals(VERSAO_DA_LIMPEZA, porId.getValue("b").versaoLimpeza)
    }

    @Test
    fun backupAntigoRestauradoDepoisDaMigracaoMigraSoOsItensAntigos() {
        // Livro já na versão 2 recebe, por backup, um item da versão 1: só a versão 1 entra na migração.
        assertEquals(listOf(1), versoesAMigrar(2, null, listOf(1, 2), atual = 2))
        assertEquals(emptyList<Int>(), versoesAMigrar(2, null, listOf(2), atual = 2))
    }

    @Test
    fun posicaoSemMapaUsaAProporcional() {
        // Sem mapa (o Python falhou), a posição segue a regra proporcional que já existia: 50 de 100 vira 25 de 50.
        assertEquals(25, posicaoMigrada(50, null, totalSalvo = 100, totalAntigo = 0, totalNovo = 50))
        assertEquals(25, posicaoMigrada(50, emptyList(), totalSalvo = 100, totalAntigo = 0, totalNovo = 50))
        assertEquals(-1, posicaoMigrada(-1, null, totalSalvo = 100, totalAntigo = 0, totalNovo = 50))
    }

    @Test
    fun marcadorDaVersaoAntigaRecebeIndiceNovoEVersaoAtual() {
        BookmarkStore.importarMerge(
            ctx,
            """[{"id":"m","caminhoLivro":"/livro","nome":"M","indiceParagrafo":4,"ts":1}]""",
        )
        BookmarkStore.aplicarMigracaoDaLimpeza(ctx, "/livro", 1, mapOf("m" to ItemMigrado("m", 6, 0, 0, "")))
        val marcador = BookmarkStore.listarPara(ctx, "/livro").single()
        assertEquals(6, marcador.indiceParagrafo)
        assertEquals(VERSAO_DA_LIMPEZA, marcador.versaoLimpeza)
    }

    @Test
    fun falhaDoPythonUsaProporcionalEGravaVersao() = runBlocking {
        livroComItensDaVersao1()
        val antigos = listOf("A.", "B.", "C.")
        val falha = MigradorDaLimpeza { _, _, _, _ -> null }

        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(antigos, antigos), dependencias(falha))

        // Sem o Python, a posição e os índices seguem a regra proporcional (mesmo total: nada muda), e a versão vai.
        assertEquals(2, prefs().versaoLimpeza(caminho))
        assertEquals(2, prefs().posicaoLeitura(caminho, -1))
        assertEquals(2, BookmarkStore.listarPara(ctx, caminho).single().versaoLimpeza)
        // O trecho do destaque fica como estava quando o Python falha.
        val destaque = HighlightStore.listarPara(ctx, caminho).single()
        assertEquals("C" to 2, destaque.trecho to destaque.indiceParagrafo)
        assertEquals(2, destaque.versaoLimpeza)
    }

    @Test
    fun fluxoCompletoMigraItensPosicaoEVersao() = runBlocking {
        livroComItensDaVersao1()
        val antigos = listOf("A.", "B.", "C.")
        val novos = listOf("A.", "X.", "B.", "C.")
        val python = pythonFalso(mapa = listOf(0, 2, 3), antigos = antigos, novos = novos)

        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(antigos, novos), dependencias(python))

        assertEquals(2, BookmarkStore.listarPara(ctx, caminho).single().indiceParagrafo)
        val destaque = HighlightStore.listarPara(ctx, caminho).single()
        assertEquals(3 to 2, destaque.indiceParagrafo to destaque.versaoLimpeza)
        assertEquals(3, prefs().posicaoLeitura(caminho, -1))
        assertEquals(4, prefs().totalParagrafosLeitura(caminho))
        assertEquals(2, prefs().versaoLimpeza(caminho))
    }

    @Test
    fun interrupcaoNoMeioRodaDeNovoComOMesmoResultado() = runBlocking {
        livroComItensDaVersao1()
        val antigos = listOf("A.", "B.", "C.")
        val novos = listOf("A.", "X.", "B.", "C.")
        val python = pythonFalso(mapa = listOf(0, 2, 3), antigos = antigos, novos = novos)

        // Primeira tentativa: os itens são gravados e o app cai antes da posição.
        val interrompida = runCatching {
            MigracaoDaLimpeza.migrarComDependencias(
                ctx, caminho, textos(antigos, novos),
                dependencias(python, aposGravarItens = { throw IllegalStateException("interrompido") }),
            )
        }
        assertTrue(interrompida.isFailure)
        assertEquals(1, prefs().versaoLimpeza(caminho))

        // Nova abertura: o que já está na versão atual não é mexido de novo; o resultado é o mesmo.
        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(antigos, novos), dependencias(python))

        assertEquals(2, BookmarkStore.listarPara(ctx, caminho).single().indiceParagrafo)
        assertEquals(3, HighlightStore.listarPara(ctx, caminho).single().indiceParagrafo)
        assertEquals(3, prefs().posicaoLeitura(caminho, -1))
        assertEquals(2, prefs().versaoLimpeza(caminho))
    }

    @Test
    fun backupAntigoNumLivroJaAtualMigraSoOsItensAntigos() = runBlocking {
        // Livro já na versão 2 (posição 2); o backup trouxe um marcador da versão 1 no índice 1.
        prefs().restaurarLeitura(caminho, 2, 3, 2)
        BookmarkStore.importarMerge(
            ctx,
            """[{"id":"m","caminhoLivro":"$caminho","nome":"M","indiceParagrafo":1,"ts":1,"limpeza":1}]""",
        )
        val antigos = listOf("A.", "B.", "C.")
        val novos = listOf("A.", "X.", "B.", "C.")
        val python = pythonFalso(mapa = listOf(0, 2, 3), antigos = antigos, novos = novos)

        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(antigos, novos), dependencias(python))

        assertEquals(2, BookmarkStore.listarPara(ctx, caminho).single().indiceParagrafo)
        assertEquals(2, prefs().posicaoLeitura(caminho, -1))
        assertEquals(2, prefs().versaoLimpeza(caminho))
    }

    @Test
    fun itensDeDuasVersoesAntigasVaoDiretoParaAAtual() = runBlocking {
        // Livro na versão 2, com um marcador da 1 (restaurado de backup) e outro da 2: cada versão tem o seu mapa.
        prefs().restaurarLeitura(caminho, 1, 2, 2)
        BookmarkStore.importarMerge(
            ctx,
            """[
                {"id":"v1","caminhoLivro":"$caminho","nome":"A","indiceParagrafo":0,"ts":1,"limpeza":1},
                {"id":"v2","caminhoLivro":"$caminho","nome":"B","indiceParagrafo":1,"ts":2,"limpeza":2}
            ]""",
        )
        val novos = listOf("X.", "Y.", "B.", "C.")
        val daVersao1 = pythonFalso(mapa = listOf(3), antigos = listOf("C."), novos = novos)
        val daVersao2 = pythonFalso(mapa = listOf(0, 2), antigos = listOf("X.", "B."), novos = novos)
        val python = MigradorDaLimpeza { contexto, versao, total, entradas ->
            (if (versao == 1) daVersao1 else daVersao2).migrar(contexto, versao, total, entradas)
        }
        val dependencias = Dependencias(
            versaoAtual = 3, pythonPronto = { true }, blacklist = { emptyList() }, migrador = python,
        )

        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(novos, novos), dependencias)

        val porId = BookmarkStore.listarPara(ctx, caminho).associateBy { it.id }
        assertEquals(3 to 3, porId.getValue("v1").let { it.indiceParagrafo to it.versaoLimpeza })
        assertEquals(2 to 3, porId.getValue("v2").let { it.indiceParagrafo to it.versaoLimpeza })
        assertEquals(2, prefs().posicaoLeitura(caminho, -1))
        assertEquals(3, prefs().versaoLimpeza(caminho))
    }

    @Test
    fun personagensTemVersaoPropriaEMigramComAsFalas() = runBlocking {
        val pasta = File(ctx.filesDir, "speaker_attribution")
        val antigos = listOf("Ana disse “oi”.", "Sem fala aqui.")
        SpeakerEditsStore(pasta).save(caminho, antigos, SpeakerEdits(lines = mapOf((0 to 1) to "Ana")))
        val python = pythonFalso(mapa = listOf(0, 1), antigos = antigos, novos = antigos)

        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(antigos, antigos), dependencias(python))

        assertEquals(2, prefs().versaoPersonagens(caminho))
        assertEquals("Ana", SpeakerEditsStore(pasta).load(caminho, antigos).lines[0 to 1])
    }

    @Test
    fun falhaDoPythonNaoGravaAVersaoDosPersonagens() = runBlocking {
        val pasta = File(ctx.filesDir, "speaker_attribution")
        val antigos = listOf("Ana disse “oi”.", "Sem fala aqui.")
        SpeakerEditsStore(pasta).save(caminho, antigos, SpeakerEdits(lines = mapOf((0 to 1) to "Ana")))
        val falha = MigradorDaLimpeza { _, _, _, _ -> null }

        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(antigos, antigos), dependencias(falha))

        // Os dados continuam na versão antiga: a próxima abertura tenta de novo.
        assertEquals(1, prefs().versaoPersonagens(caminho))
    }

    @Test
    fun correcaoDaVersao1EntraNaAnaliseDoTextoNovo() = runBlocking {
        val pasta = PersonagensDoLivro.pasta(ctx)
        // Correção da fala 1 do parágrafo antigo 0 ("Eu volto amanhã", Marina), gravada na versão 1.
        val correcao = SpeakerEdits(lines = mapOf((0 to 1) to OfflineSpeakerAttributor.AI_NARRATOR))
        SpeakerEditsStore(pasta).save(caminho, falas, correcao)
        // Análise do texto novo já feita, sem a correção.
        val semCorrecao = analisarPersonagens(pasta, caminho, falasNoTextoNovo, emptyMap())
        assertTrue(SpeakerAttributionStore(pasta).save(caminho, falasNoTextoNovo, semCorrecao))
        val python = pythonFalso(mapa = listOf(1, 2), antigos = falas, novos = falasNoTextoNovo)

        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(falas, falasNoTextoNovo), dependencias(python))

        // A correção vai para o parágrafo novo 1, e a análise gravada passa a refletir essa correção.
        val esperado = OfflineSpeakerAttributor.analyze(
            falasNoTextoNovo,
            aiOverrides = emptyMap(),
            edits = SpeakerEdits(lines = mapOf((1 to 1) to OfflineSpeakerAttributor.AI_NARRATOR)),
        ).paragraphs.map { it.segments }
        val gravado = SpeakerAttributionStore(pasta).load(caminho, falasNoTextoNovo)?.paragraphs?.map { it.segments }
        assertEquals(esperado, gravado)
        assertNotEquals(semCorrecao.paragraphs.map { it.segments }, esperado)
        assertEquals(2, prefs().versaoPersonagens(caminho))
    }

    private val falas = listOf("“Eu volto amanhã”, disse Marina.", "Sem fala aqui.")
    private val falasNoTextoNovo = listOf("Parágrafo que voltou.") + falas

    /** Mapa gravado para [falas], com uma voz escolhida para cada personagem. Devolve as vozes por id. */
    private fun livroComVozesEscolhidas(): Map<String, String> {
        val pasta = PersonagensDoLivro.pasta(ctx)
        val vozes = analisarPersonagens(pasta, caminho, falas, emptyMap()).speakers
            .associate { it.id to "voz-${it.id}" }
        assertTrue("O texto de exemplo precisa ter personagem", vozes.isNotEmpty())
        val mapa = analisarPersonagens(pasta, caminho, falas, vozes)
        assertTrue(SpeakerAttributionStore(pasta).save(caminho, falas, mapa))
        return vozes
    }

    @Test
    fun vozesEscolhidasEAnaliseDaIaSeguemParaOTextoNovo() = runBlocking {
        val pasta = PersonagensDoLivro.pasta(ctx)
        val vozes = livroComVozesEscolhidas()
        SpeakerAiStore(pasta).save(caminho, falas, SpeakerAiStore.State(mapOf((0 to 1) to "Marina"), setOf(0)))
        val python = pythonFalso(mapa = listOf(1, 2), antigos = falas, novos = falasNoTextoNovo)

        MigracaoDaLimpeza.migrarComDependencias(ctx, caminho, textos(falas, falasNoTextoNovo), dependencias(python))

        assertEquals(vozes, SpeakerAttributionStore(pasta).previousVoices(caminho, falasNoTextoNovo))
        val ia = SpeakerAiStore(pasta).load(caminho, falasNoTextoNovo)
        assertEquals(mapOf((1 to 1) to "Marina"), ia.labels)
        assertEquals(setOf(1), ia.doneParagraphs)
        assertEquals(2, prefs().versaoPersonagens(caminho))
    }

    @Test
    fun leitorAbertoComMigracaoPendenteNaoApagaAsVozes() = runBlocking {
        val pasta = PersonagensDoLivro.pasta(ctx)
        val vozes = livroComVozesEscolhidas()
        // Versão 0: anterior à atual em qualquer versão da limpeza, ou seja, a migração ficou pendente.
        prefs().salvarVersaoPersonagens(caminho, 0)

        val analise = PersonagensDoLivro.carregarOuAnalisar(ctx, caminho, falasNoTextoNovo, emptyList(), true)

        assertTrue(analise.speakers.isNotEmpty())
        assertEquals(vozes, SpeakerAttributionStore(pasta).previousVoices(caminho, falas))
        assertEquals(0, prefs().versaoPersonagens(caminho))
    }

    @Test
    fun analiseDoTextoSemLimpezaNaoEGravada() = runBlocking {
        val pasta = PersonagensDoLivro.pasta(ctx)
        val vozes = livroComVozesEscolhidas()

        PersonagensDoLivro.carregarOuAnalisar(ctx, caminho, falasNoTextoNovo, emptyList(), textoLimpo = false)

        assertEquals(vozes, SpeakerAttributionStore(pasta).previousVoices(caminho, falas))
    }

    @Test
    fun analiseDoTextoLimpoEGravadaComAVersaoAtual() = runBlocking {
        val pasta = PersonagensDoLivro.pasta(ctx)

        PersonagensDoLivro.carregarOuAnalisar(ctx, caminho, falas, emptyList(), textoLimpo = true)

        assertTrue(SpeakerAttributionStore(pasta).load(caminho, falas) != null)
        assertEquals(VERSAO_DA_LIMPEZA, prefs().versaoPersonagens(caminho))
    }
}
