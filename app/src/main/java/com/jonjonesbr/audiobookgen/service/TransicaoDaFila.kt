package com.jonjonesbr.audiobookgen.service

import android.content.Context
import com.jonjonesbr.audiobookgen.data.QueueRepository
import com.jonjonesbr.audiobookgen.data.ERRO_FILA_INTERROMPIDA
import com.jonjonesbr.audiobookgen.data.QueueItem
import com.jonjonesbr.audiobookgen.data.QueueStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Uma única cadeia de conversões. O UUID do worker pai se mantém quando o sistema o reexecuta.
 * Mantemos a última transição até a seguinte, inclusive depois do enqueue, pois o processo pode
 * morrer antes de o WorkManager registrar o sucesso do pai. */
internal object TransicaoDaFila {
    private const val ARQUIVO = "transicao_fila"
    data class Anterior(val saida: String?, val erro: String?)

    fun registrada(app: Context, trabalho: String): Boolean =
        app.getSharedPreferences(ARQUIVO, Context.MODE_PRIVATE).getString("pai", null) == trabalho

    fun gravar(app: Context, trabalho: String, proximo: ParametrosConversao, saida: String?, erro: String?) {
        val salvo = app.getSharedPreferences(ARQUIVO, Context.MODE_PRIVATE).edit()
            .putString("pai", trabalho)
            .putString("proximo", proximo.toJson())
            .putString("saida", saida)
            .putString("erro", erro)
            .commit()
        check(salvo) { "Falha ao persistir a transição da fila" }
    }

    suspend fun persistir(app: Context) {
        QueueManager.salvar(app.getSharedPreferences(FilaDeConversao.PREFS, Context.MODE_PRIVATE))
        val snapshot = QueueManager.items.map { it.copy() }
        withContext(Dispatchers.IO) { QueueRepository.get(app).replaceAll(snapshot) }
    }

    suspend fun recuperar(app: Context, trabalho: String, anteriorId: String): Anterior? =
        withContext(Dispatchers.Main) {
            val registro = app.getSharedPreferences(ARQUIVO, Context.MODE_PRIVATE)
            if (registro.getString("pai", null) != trabalho) return@withContext null
            val proximo = ParametrosConversao.fromJson(registro.getString("proximo", null)) ?: return@withContext null
            val anterior = Anterior(registro.getString("saida", null), registro.getString("erro", null))
            val prefs = app.getSharedPreferences(FilaDeConversao.PREFS, Context.MODE_PRIVATE)
            QueueManager.garantirCarregada(app, prefs)
            val retomar = reconciliar(QueueManager.items, anteriorId, anterior.erro, proximo)
            persistir(app)
            if (retomar) FilaDeConversao.agendar(app, proximo)
            anterior
        }

    fun reconciliar(
        itens: MutableList<QueueItem>,
        anteriorId: String,
        erro: String?,
        proximo: ParametrosConversao
    ): Boolean {
        val anterior = itens.firstOrNull { it.id == anteriorId }
        if (anterior != null && anterior.emTransicao()) {
            if (erro == null) itens.remove(anterior) else {
                anterior.status = QueueStatus.ERRO
                anterior.erro = erro
            }
        }
        val item = itens.firstOrNull { it.id == proximo.filaItemId } ?: return false
        val mesmaExecucao = item.runToken == null || item.runToken == proximo.runToken
        val retomavel = item.status == QueueStatus.PENDENTE || item.emTransicao()
        val retomar = mesmaExecucao && retomavel
        if (retomar) {
            item.status = QueueStatus.PROCESSANDO
            item.erro = null
            item.motor = proximo.motor
            item.runToken = proximo.runToken
        }
        return retomar
    }

    private fun QueueItem.emTransicao() = status == QueueStatus.PROCESSANDO ||
        (status == QueueStatus.ERRO && erro == ERRO_FILA_INTERROMPIDA)
}
