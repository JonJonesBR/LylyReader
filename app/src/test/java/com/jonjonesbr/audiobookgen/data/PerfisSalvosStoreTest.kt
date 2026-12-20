package com.jonjonesbr.audiobookgen.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.domain.PerfilAudioLivro
import com.jonjonesbr.audiobookgen.domain.PerfilNarracao
import com.jonjonesbr.audiobookgen.domain.ReaderUiState
import com.jonjonesbr.audiobookgen.domain.TemaLeitura
import com.jonjonesbr.audiobookgen.domain.comAparencia
import com.jonjonesbr.audiobookgen.domain.salvarAparencia
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PerfisSalvosStoreTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun lePerfisGravadosNaVersaoAnteriorEExportaMesmoNomeNosDoisGrupos() {
        val leitura = ReaderUiState(tema = TemaLeitura.SEPIA, tamanhoFonte = 18f, margemNivel = 1).salvarAparencia()
        val audio = PerfilNarracao(PerfilAudioLivro(tomMeiosTons = 2, agudosDb = 4), 1.25f).salvar()
        ctx.getSharedPreferences("perfis_leitura", Context.MODE_PRIVATE).edit().putString("Noite", leitura).apply()
        ctx.getSharedPreferences("perfis_audio", Context.MODE_PRIVATE).edit().putString("Noite", audio).apply()

        assertEquals(listOf("Noite"), PerfisSalvosStore.nomes(ctx, GrupoPerfil.LEITURA))
        assertEquals(listOf("Noite"), PerfisSalvosStore.nomes(ctx, GrupoPerfil.AUDIO))

        val exportado = PerfisSalvosStore.exportar(ctx)
        assertTrue(PerfisSalvosStore.valido(exportado))
        assertEquals(1, JSONObject(exportado).getJSONArray("leitura").length())
        assertEquals(1, JSONObject(exportado).getJSONArray("audio").length())
    }

    @Test
    fun rejeitaGrupoOuCampoDesconhecidoInvalidoDuplicadoENomeLongo() {
        val leituraValida = """{"tema":"CLARO","fonte":"SERIFADA","tamanho":16,"linhas":1.5,""" +
            """"letras":0,"paragrafos":1,"margem":1,"alinhamento":"ESQUERDA"}"""
        val audioValido =
            """{"tom":0,"agudos":8,"tomFalas":0,"pausa":500,"buffer":-1,"velocidade":1.0}"""
        val nomeLongo = "a".repeat(MAX_NOME_PERFIL + 1)

        val invalidos = listOf(
            """{"outro":[]}""",
            """{"leitura":[{"nome":"A","dados":$leituraValida},{"nome":"A","dados":$leituraValida}]}""",
            """{"leitura":[{"nome":" ","dados":$leituraValida}]}""",
            """{"leitura":[{"nome":"$nomeLongo","dados":$leituraValida}]}""",
            """{"leitura":[{"nome":"A","extra":1,"dados":$leituraValida}]}""",
            """{"leitura":[{"nome":"A","dados":${leituraValida.replace("CLARO", "ROXO")}}]}""",
            """{"leitura":[{"nome":"A","dados":${leituraValida.replace("16", "99")}}]}""",
            """{"leitura":[{"nome":"A","dados":${leituraValida.replace("}", ""","estilo":"x"}""")}}]}""",
            """{"audio":[{"nome":"A","dados":${audioValido.replace("1.0", "5.0")}}]}""",
            """{"audio":[{"nome":"A","dados":${audioValido.replace("8", "20")}}]}""",
            """{"audio":[{"nome":"A","dados":${audioValido.replace("-1", "0")}}]}""",
            """{"audio":[{"nome":"A","dados":${audioValido.replace("}", ""","vozArquivo":"/a.wav"}""")}}]}"""
        )

        invalidos.forEach { assertFalse(it, PerfisSalvosStore.valido(it)) }
    }

    @Test
    fun mergePreservaConflitoLocalERepeticaoEIdempotenteEAparenciaPreservaPosicao() {
        val local = ReaderUiState(tema = TemaLeitura.ESCURO, tamanhoFonte = 20f).salvarAparencia()
        assertTrue(PerfisSalvosStore.salvar(ctx, GrupoPerfil.LEITURA, "Favorito", local))

        val favDados = """{"tema":"SEPIA","fonte":"SERIFADA","tamanho":14,"linhas":1.2,""" +
            """"letras":0,"paragrafos":0,"margem":0,"alinhamento":"ESQUERDA"}"""
        val novoDados = """{"tema":"SEPIA","fonte":"SERIFADA","tamanho":18,"linhas":1.5,""" +
            """"letras":1,"paragrafos":1,"margem":2,"alinhamento":"JUSTIFICADO"}"""
        val backup = """
            {
              "leitura": [
                {"nome":"Favorito","dados":$favDados},
                {"nome":"Novo","dados":$novoDados}
              ],
              "audio": [
                {"nome":"Favorito","dados":{"tom":2,"agudos":6,"tomFalas":-1,"pausa":400,"buffer":2,"velocidade":1.2}}
              ]
            }
        """.trimIndent()

        val primeira = PerfisSalvosStore.importarMerge(ctx, backup)
        assertEquals(ResultadoImportacaoPerfis(importados = 2, ignorados = 1), primeira)
        assertEquals(local, PerfisSalvosStore.ler(ctx, GrupoPerfil.LEITURA, "Favorito"))

        val segunda = PerfisSalvosStore.importarMerge(ctx, backup)
        assertEquals(ResultadoImportacaoPerfis(importados = 0, ignorados = 3), segunda)

        val estadoLivro = ReaderUiState(progressPct = 55f, selecaoInicio = 4)
        val aplicado = estadoLivro.comAparencia(requireNotNull(PerfisSalvosStore.ler(ctx, GrupoPerfil.LEITURA, "Novo")))
        assertEquals(55f, aplicado.progressPct)
        assertEquals(4, aplicado.selecaoInicio)
        assertEquals(TemaLeitura.SEPIA, aplicado.tema)
    }
}
