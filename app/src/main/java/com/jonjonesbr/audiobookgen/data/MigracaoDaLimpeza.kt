package com.jonjonesbr.audiobookgen.data

import android.content.Context
import android.util.Log
import com.chaquo.python.Python
import com.jonjonesbr.audiobookgen.domain.Capitulo
import com.jonjonesbr.audiobookgen.domain.EntradaDaMigracao
import com.jonjonesbr.audiobookgen.domain.ItemMigrado
import com.jonjonesbr.audiobookgen.domain.LeituraSalva
import com.jonjonesbr.audiobookgen.domain.PREFIXO_ID_DESTAQUE
import com.jonjonesbr.audiobookgen.domain.PREFIXO_ID_MARCADOR
import com.jonjonesbr.audiobookgen.domain.PythonEngineUseCase
import com.jonjonesbr.audiobookgen.domain.SpeakerAiStore
import com.jonjonesbr.audiobookgen.domain.SpeakerAttributionStore
import com.jonjonesbr.audiobookgen.domain.SpeakerEditsStore
import com.jonjonesbr.audiobookgen.domain.TextoExtraido
import com.jonjonesbr.audiobookgen.domain.VERSAO_DA_LIMPEZA
import com.jonjonesbr.audiobookgen.domain.analisarPersonagens
import com.jonjonesbr.audiobookgen.domain.itensComPrefixo
import com.jonjonesbr.audiobookgen.domain.migrarEdicoesDeFalas
import com.jonjonesbr.audiobookgen.domain.migrarEstadoDaIa
import com.jonjonesbr.audiobookgen.domain.migrarProporcional
import com.jonjonesbr.audiobookgen.domain.posicaoMigrada
import com.jonjonesbr.audiobookgen.domain.versoesAMigrar
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Leva a posição, os marcadores, os destaques e os personagens de um livro para a versão atual da limpeza
 * ([VERSAO_DA_LIMPEZA]). Chamada por TextoNarravelDoLivro.limpar, sob Mutex, antes de o texto ir para a tela ou para
 * a fila "Ler tudo". As regras de decisão e de mapeamento são funções puras (domain/).
 *
 * Ordem: itens (marcadores e destaques), personagens, e por último a posição com a versão do livro. Cada item carrega
 * a própria versão e a dos personagens é separada, então uma interrupção no meio é retomada na próxima abertura e
 * chega ao mesmo resultado.
 */
object MigracaoDaLimpeza {

    private const val TENTATIVAS = 3

    /** Textos da migração: o bruto (entrada da limpeza), o formato e a limpeza atual (total e capítulos). */
    internal class Textos(val bruto: TextoExtraido, val formato: String, val limpo: TextoExtraido)

    /** O que a migração lê do livro antes de começar. [versoes] são as versões antigas a percorrer, em ordem. */
    private class Estado(
        val posicao: Int,
        val versaoLivro: Int,
        val versaoPersonagens: Int?,
        val totalSalvo: Int,
        val versaoAtual: Int,
        val versoes: List<Int>,
    ) {
        fun totalSalvoPara(versao: Int): Int = if (versao == versaoLivro) totalSalvo else 0
    }

    suspend fun migrarSeNecessario(
        context: Context,
        caminho: String,
        bruto: TextoExtraido,
        formato: String,
        limpo: TextoExtraido,
    ) {
        migrarComDependencias(context, caminho, Textos(bruto, formato, limpo), dependenciasReais(context))
    }

    /**
     * Mesma lógica com as dependências dadas (os testes trocam o Python). Repete até [TENTATIVAS] vezes quando a
     * posição mudou no meio da migração e a versão dela ainda é a antiga.
     */
    internal suspend fun migrarComDependencias(
        context: Context,
        caminho: String,
        textos: Textos,
        dependencias: Dependencias,
    ) {
        repeat(TENTATIVAS) {
            if (tentarMigrar(context, caminho, textos, dependencias)) return
        }
    }

    private suspend fun tentarMigrar(context: Context, caminho: String, textos: Textos, dep: Dependencias): Boolean {
        val estado = lerEstado(context, caminho, dep.versaoAtual)
        if (estado.versoes.isEmpty()) return true
        val prefs = AppPrefs(context)
        val contexto = ContextoDaLimpeza(
            paragrafos = textos.bruto.paragrafos.map { it.texto },
            formato = textos.formato,
            idioma = Locale.getDefault().language,
            blacklist = dep.blacklist(),
        )
        val pythonPronto = dep.pythonPronto()
        val totalNovo = textos.limpo.paragrafos.size
        var saidaDoLivro: Saida? = null
        for (versao in estado.versoes) {
            val entradas = entradasDaVersao(context, caminho, versao)
            val saida = if (pythonPronto) {
                dep.migrador.migrar(contexto, versao, estado.totalSalvoPara(versao), entradas)
            } else {
                null
            }
            if (versao == estado.versaoLivro) saidaDoLivro = saida
            val migrados = saida?.itens ?: migrarProporcional(
                entradas,
                estado.totalSalvoPara(versao),
                totalNovo,
                reescalar = versao == estado.versaoLivro,
            )
            gravarItens(context, caminho, versao, migrados, estado.versaoAtual)
            dep.aposGravarItens()
            // Os personagens só migram com a saída do Python (a análise é do texto antigo); sem ela, a versão fica.
            if (versao == estado.versaoPersonagens && saida != null &&
                migrarPersonagens(context, caminho, saida, textos.limpo.capitulos)
            ) {
                prefs.salvarVersaoPersonagens(caminho, estado.versaoAtual)
            }
        }
        return gravarPosicao(context, caminho, estado, saidaDoLivro, totalNovo)
    }

    /** Dependências reais: Python, blacklist e a versão atual. Os testes montam as suas com [Dependencias]. */
    private fun dependenciasReais(context: Context): Dependencias {
        val python = PythonEngineUseCase(context)
        return Dependencias(
            versaoAtual = VERSAO_DA_LIMPEZA,
            pythonPronto = { python.inicializarMotorSeNecessario() },
            blacklist = { BlacklistStore(context).load() },
            migrador = MigradorDaLimpeza { contexto, versao, totalSalvo, entradas ->
                PythonDaMigracao.migrar(contexto, versao, totalSalvo, entradas)
            },
        )
    }

    private fun lerEstado(context: Context, caminho: String, versaoAtual: Int): Estado {
        val prefs = AppPrefs(context)
        val posicao = prefs.posicaoLeitura(caminho, -1)
        val versaoLivro = prefs.versaoLimpeza(caminho)
        val versaoPersonagens =
            if (PersonagensDoLivro.temDados(context, caminho)) prefs.versaoPersonagens(caminho) else null
        val versoesDosItens = BookmarkStore.listarPara(context, caminho).map { it.versaoLimpeza } +
            HighlightStore.listarPara(context, caminho).map { it.versaoLimpeza }
        val versoes = versoesAMigrar(
            versaoDoLivro = if (posicao >= 0) versaoLivro else null,
            versaoPersonagens = versaoPersonagens,
            versoesDosItens = versoesDosItens,
            atual = versaoAtual,
        )
        return Estado(
            posicao = posicao,
            versaoLivro = versaoLivro,
            versaoPersonagens = versaoPersonagens,
            totalSalvo = prefs.totalParagrafosLeitura(caminho),
            versaoAtual = versaoAtual,
            versoes = versoes,
        )
    }

    /** Marcadores e destaques ainda na [versao] antiga. Os marcadores não têm offsets nem trecho (inicio = fim = 0). */
    private fun entradasDaVersao(context: Context, caminho: String, versao: Int): List<EntradaDaMigracao> {
        val marcadores = BookmarkStore.listarPara(context, caminho).filter { it.versaoLimpeza == versao }
            .map { EntradaDaMigracao(PREFIXO_ID_MARCADOR + it.id, it.indiceParagrafo, 0, 0, "") }
        val destaques = HighlightStore.listarPara(context, caminho).filter { it.versaoLimpeza == versao }
            .map { EntradaDaMigracao(PREFIXO_ID_DESTAQUE + it.id, it.indiceParagrafo, it.inicio, it.fim, it.trecho) }
        return marcadores + destaques
    }

    private fun gravarItens(
        context: Context,
        caminho: String,
        versao: Int,
        migrados: Map<String, ItemMigrado>,
        versaoNova: Int,
    ) {
        val marcadores = itensComPrefixo(migrados, PREFIXO_ID_MARCADOR)
        val destaques = itensComPrefixo(migrados, PREFIXO_ID_DESTAQUE)
        BookmarkStore.aplicarMigracaoDaLimpeza(context, caminho, versao, marcadores, versaoNova)
        HighlightStore.aplicarMigracaoDaLimpeza(context, caminho, versao, destaques, versaoNova)
    }

    /**
     * Por último: a posição e a versão do livro, gravadas juntas e só se a posição ainda for a lida no início. Devolve
     * false quando a posição mudou e a versão ainda é a antiga (a migração é refeita com o valor novo).
     */
    private fun gravarPosicao(
        context: Context,
        caminho: String,
        estado: Estado,
        saida: Saida?,
        totalNovo: Int,
    ): Boolean {
        if (estado.posicao < 0 || estado.versaoLivro >= estado.versaoAtual) return true
        val prefs = AppPrefs(context)
        val posicao =
            posicaoMigrada(estado.posicao, saida?.mapa, estado.totalSalvo, saida?.antigos?.size ?: 0, totalNovo)
        val nova = LeituraSalva(posicao, totalNovo, estado.versaoAtual)
        val gravou = prefs.migrarPosicaoLeitura(caminho, estado.posicao, estado.versaoLivro, nova)
        return gravou || prefs.versaoLimpeza(caminho) >= estado.versaoAtual
    }

    /**
     * Personagens: correções do usuário e da IA e as vozes escolhidas passam para o texto novo, e a análise é salva de
     * novo. Só migra o que está gravado para o texto antigo. Devolve false se algum save falhou (a versão dos
     * personagens fica para a próxima abertura). Nunca derruba a limpeza.
     */
    @Suppress("TooGenericExceptionCaught") // a migração dos personagens não pode derrubar a limpeza do texto
    private fun migrarPersonagens(context: Context, caminho: String, saida: Saida, capitulos: List<Capitulo>): Boolean =
        try {
            val pasta = PersonagensDoLivro.pasta(context)
            val attr = SpeakerAttributionStore(pasta)
            val ai = SpeakerAiStore(pasta)
            val edits = SpeakerEditsStore(pasta)
            val antigas = edits.load(caminho, saida.antigos)
            val estadoIa = ai.load(caminho, saida.antigos)
            val semIa = estadoIa.labels.isEmpty() && estadoIa.doneParagraphs.isEmpty()
            // Correção ou estado de IA migrado nesta passada: a análise do texto novo precisa refletir isso.
            val corrigiu = !antigas.isEmpty() || !semIa
            val temAnalise = attr.load(caminho, saida.antigos) != null ||
                (corrigiu && attr.load(caminho, saida.novos) != null)
            // As do texto novo só existem se o usuário escolheu vozes enquanto a migração estava pendente.
            val vozes = attr.previousVoices(caminho, saida.antigos) + attr.previousVoices(caminho, saida.novos)
            val editsOk = antigas.isEmpty() || edits.save(
                caminho,
                saida.novos,
                migrarEdicoesDeFalas(antigas, saida.antigos, saida.novos, saida.mapa, saida.exatos),
            )
            val iaOk = semIa || ai.save(
                caminho,
                saida.novos,
                migrarEstadoDaIa(estadoIa, saida.antigos, saida.novos, saida.mapa, saida.exatos),
            )
            // Análise nova se havia uma para o texto antigo ou vozes escolhidas: as vozes não podem se perder.
            // Só grava o mapa novo quando as correções e a IA também foram gravadas no texto novo.
            val analisar = temAnalise || vozes.isNotEmpty()
            val analiseOk = !analisar || (editsOk && iaOk && attr.save(
                caminho,
                saida.novos,
                analisarPersonagens(pasta, caminho, saida.novos, vozes),
                capitulos,
            ))
            editsOk && iaOk && analiseOk
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Migração dos personagens falhou; a versão deles fica para a próxima abertura", e)
            false
        }

    private const val TAG = "MigracaoDaLimpeza"
}

/** Saída do Python para uma versão antiga da limpeza: textos antigo e novo, mapa, exatos e os itens migrados. */
internal class Saida(
    val antigos: List<String>,
    val novos: List<String>,
    val mapa: List<Int>,
    val exatos: List<Boolean>,
    val itens: Map<String, ItemMigrado>,
)

/** O que o Python precisa para migrar uma versão: os parágrafos brutos, o formato, o idioma e a blacklist. */
internal class ContextoDaLimpeza(
    val paragrafos: List<String>,
    val formato: String,
    val idioma: String,
    val blacklist: List<String>,
)

/** Ponte com o Python (trocável nos testes). Devolve null quando a migração daquela versão falhou. */
internal fun interface MigradorDaLimpeza {
    fun migrar(contexto: ContextoDaLimpeza, versao: Int, totalSalvo: Int, entradas: List<EntradaDaMigracao>): Saida?
}

/**
 * Dependências de fora da migração. O padrão é o real; os testes trocam. [aposGravarItens] existe para simular uma
 * interrupção entre a gravação dos itens e o resto.
 */
internal class Dependencias(
    val pythonPronto: suspend () -> Boolean,
    val blacklist: () -> List<String>,
    val migrador: MigradorDaLimpeza,
    val versaoAtual: Int = VERSAO_DA_LIMPEZA,
    val aposGravarItens: () -> Unit = {},
)

/** Fronteira com o Python (migracao_limpeza.py via Chaquopy). Qualquer falha vira null: a regra proporcional assume. */
internal object PythonDaMigracao {

    @Suppress("TooGenericExceptionCaught") // fronteira com o Python: qualquer falha vira a regra proporcional
    fun migrar(contexto: ContextoDaLimpeza, versao: Int, totalSalvo: Int, entradas: List<EntradaDaMigracao>): Saida? =
        try {
            val itens = JSONArray(entradas.map {
                JSONObject().put("id", it.id).put("indice", it.indice).put("inicio", it.inicio).put("fim", it.fim)
            }).toString()
            val saida = Python.getInstance().getModule("migracao_limpeza").callAttr(
                "migrar_json",
                JSONArray(contexto.paragrafos).toString(),
                contexto.formato,
                contexto.idioma,
                JSONArray(contexto.blacklist).toString(),
                versao,
                itens,
                totalSalvo,
            ).toString()
            lerSaida(JSONObject(saida))
        } catch (e: Exception) {
            Log.w("MigracaoDaLimpeza", "Migração da limpeza pelo Python falhou (versão $versao)", e)
            null
        }

    private fun lerSaida(json: JSONObject): Saida {
        val arrItens = json.getJSONArray("itens")
        val itens = (0 until arrItens.length()).associate { indice ->
            val item = arrItens.getJSONObject(indice)
            val id = item.getString("id")
            id to ItemMigrado(
                id = id,
                indice = item.getInt("indice"),
                inicio = item.getInt("inicio"),
                fim = item.getInt("fim"),
                trecho = item.optString("trecho", ""),
            )
        }
        val arrMapa = json.getJSONArray("mapa")
        val arrExatos = json.getJSONArray("exatos")
        return Saida(
            antigos = json.getJSONArray("antigos").textos(),
            novos = json.getJSONArray("novos").textos(),
            mapa = (0 until arrMapa.length()).map { arrMapa.getInt(it) },
            exatos = (0 until arrExatos.length()).map { arrExatos.getBoolean(it) },
            itens = itens,
        )
    }

    private fun JSONArray.textos(): List<String> = (0 until length()).map { getString(it) }
}
