package com.jonjonesbr.audiobookgen.domain

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jonjonesbr.audiobookgen.data.AppPrefs
import com.jonjonesbr.audiobookgen.data.BackupOrganizacao
import com.jonjonesbr.audiobookgen.data.BibliotecaStore
import com.jonjonesbr.audiobookgen.data.GrupoPerfil
import com.jonjonesbr.audiobookgen.data.PerfisSalvosStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * O .zip de backup feito pelo app volta a ser lido pelo app: exportar, mudar os ajustes e importar o arquivo
 * restaura o que estava salvo. Cobre no CI o passo "importar um .zip" do teste manual.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupZipIdaEVoltaTest {

    @get:Rule
    val pasta = TemporaryFolder()

    private val contexto: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `exportar e importar o zip de backup restaura os ajustes`() {
        val prefs = AppPrefs(contexto).apply {
            ritmo = RITMO
            motorTts = "onnx"
            estiloDeRitmo = EstiloDeRitmo.NATURAL
            readerTema = TEMA
        }
        val arquivo = pasta.newFile("lylyreader-backup.zip")
        val uri = Uri.fromFile(arquivo)

        BackupUseCase(contexto).exportar(uri).getOrThrow()
        val entradas = ZipFile(arquivo).use { zip -> zip.entries().toList().map { it.name } }
        assertTrue(entradas.toString(), "config.json" in entradas && "versao.json" in entradas)

        prefs.ritmo = AppPrefs.RITMO_DEFAULT
        prefs.motorTts = "edge"
        prefs.estiloDeRitmo = EstiloDeRitmo.CALMA
        prefs.readerTema = 0

        val resumo = runBlocking { BackupUseCase(contexto).importar(uri).getOrThrow() }

        assertTrue(resumo.configImportado)
        val restaurado = AppPrefs(contexto)
        assertEquals(RITMO, restaurado.ritmo)
        assertEquals("onnx", restaurado.motorTts)
        assertEquals(EstiloDeRitmo.NATURAL, restaurado.estiloDeRitmo)
        assertEquals(TEMA, restaurado.readerTema)
    }

    @Test
    fun `arquivo que nao e zip de backup e recusado sem mexer nos ajustes`() {
        AppPrefs(contexto).ritmo = RITMO
        val falso = pasta.newFile("nao-e-backup.zip").apply { writeText("isto não é um zip") }

        val resultado = runBlocking { BackupUseCase(contexto).importar(Uri.fromFile(falso)) }

        assertTrue(resultado.isFailure)
        assertEquals(RITMO, AppPrefs(contexto).ritmo)
    }

    @Test
    fun restauracaoParcialExigeConfirmacaoAntesDeAlterarAjustes() {
        val arquivo = pasta.newFile("parcial.zip")
        ZipOutputStream(arquivo.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("config.json"))
            zip.write("""{"ritmo":$RITMO}""".toByteArray())
            zip.putNextEntry(ZipEntry("progresso.json"))
            zip.write("invalido".toByteArray())
        }
        val uri = Uri.fromFile(arquivo)
        val backup = BackupUseCase(contexto)
        AppPrefs(contexto).ritmo = AppPrefs.RITMO_DEFAULT
        val aviso = runBlocking { backup.importar(uri).exceptionOrNull() } as BackupParcial
        assertEquals(setOf("progresso.json"), aviso.invalidas)
        assertEquals(AppPrefs.RITMO_DEFAULT, AppPrefs(contexto).ritmo)
        runBlocking { backup.importar(uri, aviso.invalidas).getOrThrow() }
        assertEquals(RITMO, AppPrefs(contexto).ritmo)
    }

    @Test
    fun progressoSegueConteudoMesmoComNomeDiferenteESemSobrescreverLocal() = runBlocking {
        val arquivo = pasta.newFile("texto.txt").apply { writeText("Um livro de teste.") }
        suspend fun importar(nome: String) = BibliotecaStore.importarArquivo(
            contexto, arquivo, nome, OrigemLivro.ARQUIVO, null
        )
        val livro = importar("original.txt")
        val app = AppPrefs(contexto)
        app.salvarPosicaoLeitura(BibliotecaStore.arquivoDo(contexto, livro).absolutePath, 5, 20)
        val backup = BackupUseCase(contexto)
        val uri = Uri.fromFile(pasta.newFile("livros.zip"))
        backup.exportar(uri).getOrThrow()
        BibliotecaStore.apagar(contexto, livro)
        arquivo.writeText("Outra obra.")
        val outro = importar("original.txt")
        arquivo.writeText("Um livro de teste.")
        val novo = importar("novo.txt")
        val caminho = BibliotecaStore.arquivoDo(contexto, novo).absolutePath
        assertEquals(1, backup.importar(uri).getOrThrow().progresso)
        assertEquals(5, app.posicaoLeitura(caminho, -1))
        assertEquals(20, app.totalParagrafosLeitura(caminho))
        assertEquals(-1, app.posicaoLeitura(BibliotecaStore.arquivoDo(contexto, outro).absolutePath, -1))
        app.salvarPosicaoLeitura(caminho, 0, 19)
        assertEquals(0, backup.importar(uri).getOrThrow().progresso)
        assertEquals(0, app.posicaoLeitura(caminho, -1))
        assertEquals(19, app.totalParagrafosLeitura(caminho))

        BibliotecaStore.apagar(contexto, novo)
        assertEquals(1, backup.importar(uri).getOrThrow().progresso)
        assertEquals(0, backup.importar(uri).getOrThrow().progresso)
        val terceira = importar("terceira.txt")
        assertEquals(5, app.posicaoLeitura(BibliotecaStore.arquivoDo(contexto, terceira).absolutePath, -1))
    }

    @Test
    fun rejeitaLeituraComIdInseguroPosicaoInvalidaOuDuplicada() {
        val item = """{"id":"0123456789abcdef","posicao":0,"total":1}"""
        val invalidas = listOf(
            "[$item,$item]", "[${item.replace("0123456789abcdef", "../outro")}]",
            "[${item.replace(":0", ":1")}]", "[${item.replace(":0", ":0.2")}]"
        )
        invalidas.forEach {
            assertEquals(setOf("leitura.json"), secoesInvalidas(mapOf("leitura.json" to it)))
        }
    }

    @Test
    fun zipDeBackupNaoExportaNemSobrescreveDestinoDeIaLocal() {
        val prefs = AppPrefs(contexto).apply {
            iaProvedor = "custom"
            iaPersonalizadaUrl = "https://local.example.invalid/v1"
            iaPersonalizadaModelo = "modelo-local"
            geminiModeloAnalise = "gemini-2.5-flash"
        }
        val exportado = pasta.newFile("ia-export.zip")
        val backup = BackupUseCase(contexto)
        backup.exportar(Uri.fromFile(exportado)).getOrThrow()

        val configExportado = ZipFile(exportado).use { zip ->
            val entrada = zip.getEntry("config.json")
            JSONObject(zip.getInputStream(entrada).bufferedReader().readText())
        }
        assertFalse(configExportado.has("ia_provedor"))
        assertFalse(configExportado.has("ia_personalizada_url"))
        assertFalse(configExportado.has("ia_personalizada_modelo"))
        assertEquals("gemini-2.5-flash", configExportado.getString("gemini_modelo_analise"))

        val legado = pasta.newFile("ia-legado.zip")
        val configLegado = JSONObject()
            .put("ia_provedor", "pollinations")
            .put("ia_personalizada_url", "https://externo.example.invalid/v1")
            .put("ia_personalizada_modelo", "modelo-externo")
            .put("gemini_modelo_analise", "gemini-2.5-pro")
            .put("ritmo", RITMO)
        ZipOutputStream(legado.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("config.json"))
            zip.write(configLegado.toString().toByteArray(Charsets.UTF_8))
        }

        val resumo = runBlocking { backup.importar(Uri.fromFile(legado)).getOrThrow() }

        assertTrue(resumo.configImportado)
        assertEquals("custom", prefs.iaProvedor)
        assertEquals("https://local.example.invalid/v1", prefs.iaPersonalizadaUrl)
        assertEquals("modelo-local", prefs.iaPersonalizadaModelo)
        assertEquals("gemini-2.5-pro", prefs.geminiModeloAnalise)
        assertEquals(RITMO, prefs.ritmo)
    }

    @Test
    fun organizacaoSobreviveARestauracaoAntesEDepoisDeImportarRenomeado() = runBlocking {
        val arquivo = pasta.newFile("org.txt").apply { writeText("Livro de organização.") }
        suspend fun importar(nome: String) = BibliotecaStore.importarArquivo(
            contexto, arquivo, nome, OrigemLivro.ARQUIVO, null
        )
        val original = importar("um.txt")
        BibliotecaStore.organizar(contexto, original.id) { it.copy(favorito = true, colecao = "Ficção") }
        val backup = BackupUseCase(contexto)
        val zipUri = Uri.fromFile(pasta.newFile("org.zip"))
        backup.exportar(zipUri).getOrThrow()
        assertEquals("1", lerEntradaZip(zipUri, "versao.json"))
        assertTrue(lerEntradaZip(zipUri, "organizacao.json") != null)

        BibliotecaStore.apagar(contexto, original)
        val antes = backup.importar(zipUri).getOrThrow()
        assertEquals(1, antes.organizacao)
        assertEquals(0, antes.progresso)
        assertTrue(BibliotecaStore.listar(contexto).isEmpty())
        assertEquals(0, backup.importar(zipUri).getOrThrow().organizacao)

        val novoBackupUri = Uri.fromFile(pasta.newFile("org-pendente.zip"))
        backup.exportar(novoBackupUri).getOrThrow()
        assertTrue(lerEntradaZip(novoBackupUri, "organizacao.json")!!.contains(original.id))

        val reimportado = importar("renomeado.txt")
        assertTrue(reimportado.favorito)
        assertEquals("Ficção", reimportado.colecao)
        assertEquals(null, BackupOrganizacao.pendente(contexto, original.id))
    }

    @Test
    fun organizacaoExigeConfirmacaoPreservaLocalEResolvePendenciaDuplicada() = runBlocking {
        val arquivo = pasta.newFile("dup.txt").apply { writeText("Conteúdo duplicado.") }
        val livro = BibliotecaStore.importarArquivo(contexto, arquivo, "a.txt", OrigemLivro.ARQUIVO, null)
        BibliotecaStore.organizar(contexto, livro.id) { it.copy(favorito = true, colecao = "Orig") }
        val backup = BackupUseCase(contexto)
        val zipUri = Uri.fromFile(pasta.newFile("dup.zip"))
        backup.exportar(zipUri).getOrThrow()

        BibliotecaStore.apagar(contexto, livro)
        val limpo = BibliotecaStore.importarArquivo(contexto, arquivo, "b.txt", OrigemLivro.ARQUIVO, null)
        assertEquals(1, backup.contarOrganizacaoParaConfirmar(zipUri))
        assertEquals(0, backup.importar(zipUri, confirmarOrganizacao = false).getOrThrow().organizacao)
        assertFalse(BibliotecaStore.porId(contexto, limpo.id)!!.favorito)

        val aplicado = backup.importar(zipUri, confirmarOrganizacao = true).getOrThrow()
        assertEquals(1, aplicado.organizacao)
        assertEquals(0, aplicado.progresso)
        assertEquals("Orig", BibliotecaStore.porId(contexto, limpo.id)!!.colecao)
        assertEquals(0, backup.importar(zipUri, confirmarOrganizacao = true).getOrThrow().organizacao)

        BibliotecaStore.organizar(contexto, limpo.id) { it.copy(favorito = false, colecao = "Local") }
        assertEquals(0, backup.contarOrganizacaoParaConfirmar(zipUri))
        assertEquals(0, backup.importar(zipUri, confirmarOrganizacao = true).getOrThrow().organizacao)
        assertEquals("Local", BibliotecaStore.porId(contexto, limpo.id)!!.colecao)

        // Simula interrupção entre gravar livro.json e limpar pendência: reimportação duplicada conclui.
        val orgPend = BackupOrganizacao.OrganizacaoLivro(limpo.id, favorito = true, colecao = "Pend")
        BackupOrganizacao.gravarPendentes(contexto, listOf(orgPend))
        val aposDuplicada = BibliotecaStore.importarArquivo(contexto, arquivo, "c.txt", OrigemLivro.ARQUIVO, null)
        assertEquals("Local", aposDuplicada.colecao)
        assertEquals(null, BackupOrganizacao.pendente(contexto, limpo.id))
    }

    @Test
    fun exclusaoRemovePendenciaEZipInvalidoOuAntigoSaoTratados() = runBlocking {
        val arquivo = pasta.newFile("del.txt").apply { writeText("Para excluir.") }
        val livro = BibliotecaStore.importarArquivo(contexto, arquivo, "del.txt", OrigemLivro.ARQUIVO, null)
        val orgPend = BackupOrganizacao.OrganizacaoLivro(livro.id, favorito = true, colecao = "X")
        BackupOrganizacao.gravarPendentes(contexto, listOf(orgPend))
        BibliotecaStore.apagar(contexto, livro)
        assertEquals(null, BackupOrganizacao.pendente(contexto, livro.id))

        val parcial = pasta.newFile("org-invalida.zip")
        ZipOutputStream(parcial.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("config.json"))
            zip.write("""{"ritmo":$RITMO}""".toByteArray())
            zip.putNextEntry(ZipEntry("organizacao.json"))
            zip.write("""[{"id":"../ruim","favorito":true}]""".toByteArray())
        }
        AppPrefs(contexto).ritmo = AppPrefs.RITMO_DEFAULT
        val aviso = BackupUseCase(contexto).importar(Uri.fromFile(parcial)).exceptionOrNull() as BackupParcial
        assertEquals(setOf("organizacao.json"), aviso.invalidas)
        assertEquals(AppPrefs.RITMO_DEFAULT, AppPrefs(contexto).ritmo)

        // Simula leitor antigo ignorando organizacao.json em ZIP completo v1.
        val completo = pasta.newFile("v1-completo.zip")
        BackupUseCase(contexto).exportar(Uri.fromFile(completo)).getOrThrow()
        val semOrg = pasta.newFile("v1-sem-org.zip")
        ZipFile(completo).use { src ->
            ZipOutputStream(semOrg.outputStream()).use { dst ->
                src.entries().toList().filter { it.name != "organizacao.json" }.forEach { entry ->
                    dst.putNextEntry(ZipEntry(entry.name))
                    src.getInputStream(entry).copyTo(dst)
                    dst.closeEntry()
                }
            }
        }
        assertTrue(BackupUseCase(contexto).importar(Uri.fromFile(semOrg)).isSuccess)
    }

    @Test
    fun perfisSalvosSobrevivemAoBackupERejeitamSecaoInvalida() = runBlocking {
        val leitura = ReaderUiState(tema = TemaLeitura.SEPIA, tamanhoFonte = 19f).salvarAparencia()
        val audio = PerfilNarracao(PerfilAudioLivro(tomMeiosTons = 1, agudosDb = 6), 1.5f).salvar()
        PerfisSalvosStore.salvar(contexto, GrupoPerfil.LEITURA, "MeuPerfil", leitura)
        PerfisSalvosStore.salvar(contexto, GrupoPerfil.AUDIO, "MeuPerfil", audio)

        val zipUri = Uri.fromFile(pasta.newFile("perfis.zip"))
        BackupUseCase(contexto).exportar(zipUri).getOrThrow()
        assertEquals("1", lerEntradaZip(zipUri, "versao.json"))
        assertTrue(lerEntradaZip(zipUri, "perfis_salvos.json") != null)

        PerfisSalvosStore.remover(contexto, GrupoPerfil.LEITURA, "MeuPerfil")
        PerfisSalvosStore.remover(contexto, GrupoPerfil.AUDIO, "MeuPerfil")

        val resumo = BackupUseCase(contexto).importar(zipUri).getOrThrow()
        assertEquals(2, resumo.perfisImportados)
        assertEquals(0, resumo.perfisIgnorados)
        assertEquals(listOf("MeuPerfil"), PerfisSalvosStore.nomes(contexto, GrupoPerfil.LEITURA))
        assertEquals(listOf("MeuPerfil"), PerfisSalvosStore.nomes(contexto, GrupoPerfil.AUDIO))

        val repetido = BackupUseCase(contexto).importar(zipUri).getOrThrow()
        assertEquals(0, repetido.perfisImportados)
        assertEquals(2, repetido.perfisIgnorados)

        val invalido = pasta.newFile("perfis-invalidos.zip")
        ZipOutputStream(invalido.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("config.json"))
            zip.write("""{"ritmo":$RITMO}""".toByteArray())
            zip.putNextEntry(ZipEntry("perfis_salvos.json"))
            zip.write("""{"desconhecido":[]}""".toByteArray())
        }
        AppPrefs(contexto).ritmo = AppPrefs.RITMO_DEFAULT
        val aviso = BackupUseCase(contexto).importar(Uri.fromFile(invalido)).exceptionOrNull() as BackupParcial
        assertEquals(setOf("perfis_salvos.json"), aviso.invalidas)
        assertEquals(AppPrefs.RITMO_DEFAULT, AppPrefs(contexto).ritmo)
    }

    private fun lerEntradaZip(uri: Uri, nome: String): String? =
        ZipFile(requireNotNull(uri.path)).use { zip ->
            zip.getEntry(nome)?.let { zip.getInputStream(it).bufferedReader().readText() }
        }

    private companion object {
        const val RITMO = 140
        const val TEMA = 1
    }
}
