package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.LivroBiblioteca
import com.jonjonesbr.audiobookgen.domain.OrigemLivro
import com.jonjonesbr.audiobookgen.ui.LeitorTesteApplication
import com.jonjonesbr.audiobookgen.ui.MAX_NOME_COLECAO
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = LeitorTesteApplication::class)
class BackupOrganizacaoTest {

    private lateinit var ctx: Context

    @Before
    fun limpar() {
        ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences(AppPrefs.NAME, Context.MODE_PRIVATE).edit().clear().commit()
        BibliotecaStore.dir(ctx).deleteRecursively()
    }

    private fun livro(id: String, favorito: Boolean = false, colecao: String? = null) = LivroBiblioteca(
        id = id,
        titulo = "Titulo",
        autor = "Autor",
        origem = OrigemLivro.ARQUIVO,
        chaveOrigem = null,
        formato = "txt",
        nomeArquivo = "livro.txt",
        tamanhoBytes = 10L,
        adicionadoEm = 1L,
        abertoEm = null,
        temCapa = false,
        favorito = favorito,
        colecao = colecao
    )

    @Test
    fun validaContratoAceitaCamposEsperadosERejeitaInvalidos() {
        val valido = """[{"id":"abc123","favorito":true,"colecao":"Ficção"},{"id":"def456","favorito":false}]"""
        assertTrue(BackupOrganizacao.valido(valido))

        val nomeLongo = "a".repeat(MAX_NOME_COLECAO + 1)
        val invalidos = listOf(
            """{}""",
            """[{"id":"../x","favorito":true}]""",
            """[{"id":"","favorito":true}]""",
            """[{"id":"dup","favorito":true},{"id":"dup","favorito":false}]""",
            """[{"id":"a","favorito":"true"}]""",
            """[{"id":"a","favorito":1}]""",
            """[{"id":"a"}]""",
            """[{"id":"a","favorito":true,"colecao":""}]""",
            """[{"id":"a","favorito":true,"colecao":"   "}]""",
            """[{"id":"a","favorito":true,"colecao":"$nomeLongo"}]""",
            """[{"id":"a","favorito":true,"colecao":123}]""",
            """[{"id":"a","favorito":true,"caminho":"/tmp/x"}]""",
            """[{"id":"a","favorito":true,"autor":"Fulano"}]"""
        )
        invalidos.forEach { json ->
            assertFalse("Deveria rejeitar: $json", BackupOrganizacao.valido(json))
        }
    }

    @Test
    fun mergeConservadorNuncaDesmarcaNemSubstituiOrganizacaoLocal() {
        val backupVazio = BackupOrganizacao.OrganizacaoLivro("a", favorito = false, colecao = null)
        val backupComOrg = BackupOrganizacao.OrganizacaoLivro("a", favorito = true, colecao = "Backup")

        val favoritoLocal = livro("a", favorito = true, colecao = null)
        assertEquals(
            favoritoLocal,
            BackupOrganizacao.aplicarSeConservador(favoritoLocal, backupVazio, confirmadoSemOrganizacao = true)
        )
        assertEquals(
            favoritoLocal,
            BackupOrganizacao.aplicarSeConservador(favoritoLocal, backupComOrg, confirmadoSemOrganizacao = true)
        )

        val colecaoLocal = livro("a", favorito = false, colecao = "Local")
        assertEquals(
            colecaoLocal,
            BackupOrganizacao.aplicarSeConservador(colecaoLocal, backupComOrg, confirmadoSemOrganizacao = true)
        )

        val semOrgLocal = livro("a", favorito = false, colecao = null)
        assertEquals(
            semOrgLocal,
            BackupOrganizacao.aplicarSeConservador(semOrgLocal, backupComOrg, confirmadoSemOrganizacao = false)
        )
        assertEquals(
            semOrgLocal,
            BackupOrganizacao.aplicarSeConservador(semOrgLocal, backupVazio, confirmadoSemOrganizacao = true)
        )
        assertEquals(
            semOrgLocal.copy(favorito = true, colecao = "Backup"),
            BackupOrganizacao.aplicarSeConservador(semOrgLocal, backupComOrg, confirmadoSemOrganizacao = true)
        )
    }

    @Test
    fun exportaLivroNuncaAbertoSemDadosSensiveisEPreservaPendentes() = runBlocking {
        val tmp = File(ctx.cacheDir, "sintetico.txt").apply { writeText("conteudo sintetico") }
        val importado = BibliotecaStore.importarDeUri(ctx, Uri.fromFile(tmp), "sintetico.txt")
        BibliotecaStore.organizar(ctx, importado.id) { it.copy(favorito = true, colecao = "Estante") }

        val pendente = BackupOrganizacao.OrganizacaoLivro("ausente01", favorito = true, colecao = "Pendentes")
        assertEquals(1, BackupOrganizacao.gravarPendentes(ctx, listOf(pendente)))

        val array = JSONArray(BackupOrganizacao.exportar(ctx))
        assertEquals(2, array.length())

        val ids = (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            assertFalse(obj.has("caminho"))
            assertFalse(obj.has("nomeArquivo"))
            assertFalse(obj.has("autor"))
            assertFalse(obj.has("temCapa"))
            obj.getString("id")
        }.toSet()
        assertEquals(setOf(importado.id, "ausente01"), ids)
    }

    @Test
    fun planejaImportacaoGuardaPendentesEExigeConfirmacaoParaPresentesSemOrganizacao() = runBlocking {
        val tmp = File(ctx.cacheDir, "presente.txt").apply { writeText("texto livro presente") }
        val presente = BibliotecaStore.importarDeUri(ctx, Uri.fromFile(tmp), "presente.txt")
        val json = JSONArray()
            .put(JSONObject().put("id", presente.id).put("favorito", true).put("colecao", "Nova"))
            .put(JSONObject().put("id", "futuro01").put("favorito", true).put("colecao", "Depois"))
            .put(JSONObject().put("id", "neutro01").put("favorito", false))
            .toString()

        val semConfirmacao = BackupOrganizacao.planejarImportacao(ctx, json, confirmadoSemOrganizacao = false)
        assertTrue(semConfirmacao.aplicarNosLivros.isEmpty())
        assertEquals(listOf("futuro01"), semConfirmacao.pendentes.map { it.id })

        val comConfirmacao = BackupOrganizacao.planejarImportacao(ctx, json, confirmadoSemOrganizacao = true)
        assertEquals(listOf(presente.id), comConfirmacao.aplicarNosLivros.map { it.id })
        assertEquals(1, BackupOrganizacao.gravarPendentes(ctx, comConfirmacao.pendentes))
        assertEquals("Depois", BackupOrganizacao.pendente(ctx, "futuro01")?.colecao)

        val repetido = BackupOrganizacao.planejarImportacao(ctx, json, confirmadoSemOrganizacao = false)
        assertTrue(repetido.pendentes.isEmpty())

        BackupOrganizacao.removerPendente(ctx, "futuro01")
        assertNull(BackupOrganizacao.pendente(ctx, "futuro01"))
    }
}
