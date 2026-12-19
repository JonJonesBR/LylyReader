package com.jonjonesbr.audiobookgen.data

import com.jonjonesbr.audiobookgen.service.QueueManager
import android.content.Context
import android.content.SharedPreferences

class QueueRepository internal constructor(
    private val dao: QueueItemDao,
    private val gravador: GravadorDaFila = GravadorDaFila.compartilhado,
) {
    suspend fun loadItems(legacyPrefs: SharedPreferences): List<QueueItem> {
        val geracaoLeitura = gravador.geracaoConfirmada()
        val entities = dao.getAll()
        val databaseItems = entities.map { it.toQueueItem() }
        if (databaseItems.isNotEmpty()) {
            if (entities.any { it.status == QueueStatus.PROCESSANDO.name }) {
                gravador.normalizarLeitura(geracaoLeitura, databaseItems) { itens ->
                    dao.replaceAll(itens.map { it.toEntity() })
                }
            }
            return databaseItems
        }

        val legacyItems = QueueManager.itemsFromJson(
            legacyPrefs.getString(QueueManager.PREF_KEY, null)
        )
        if (legacyItems.isNotEmpty()) {
            gravador.normalizarLeitura(geracaoLeitura, legacyItems) { itens ->
                dao.replaceAll(itens.map { it.toEntity() })
            }
        }
        return legacyItems
    }

    suspend fun replaceAll(items: List<QueueItem>) {
        replaceAll(items, gravador.novaGeracao())
    }

    suspend fun replaceAll(items: List<QueueItem>, geracao: Long): Boolean =
        gravador.gravar(geracao, items) { selecionados ->
            dao.replaceAll(selecionados.map { it.toEntity() })
        }

    companion object {
        @Volatile private var instance: QueueRepository? = null

        fun get(context: Context): QueueRepository =
            instance ?: synchronized(this) {
                instance ?: QueueRepository(
                    LylyDatabase.get(context).queueItemDao()
                ).also { instance = it }
            }
    }
}
