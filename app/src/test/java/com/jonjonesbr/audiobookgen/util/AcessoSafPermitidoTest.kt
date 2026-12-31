package com.jonjonesbr.audiobookgen.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcessoSafPermitidoTest {

    private val auth = AUTORIDADE_ARMAZENAMENTO
    private val pastaMusica = PartesDeUriSaf(auth, "primary:Musica", "primary:Musica")
    private val permissoes = listOf(pastaMusica)

    @Test
    fun documentoNaArvorePermitidaEhAceito() {
        val alvo = PartesDeUriSaf(auth, "primary:Musica", "primary:Musica/livro.mp3")
        assertTrue(uriSafPermitida(alvo, permissoes))
    }

    @Test
    fun formaSoDeDocumentoDentroDaArvoreEhAceita() {
        val alvo = PartesDeUriSaf(auth, null, "primary:Musica/livro.mp3")
        assertTrue(uriSafPermitida(alvo, permissoes))
    }

    @Test
    fun documentoEmSubpastaEhAceito() {
        val alvo = PartesDeUriSaf(auth, null, "primary:Musica/serie/cap1.mp3")
        assertTrue(uriSafPermitida(alvo, permissoes))
    }

    @Test
    fun raizDaArvoreEhAceita() {
        assertTrue(uriSafPermitida(PartesDeUriSaf(auth, null, "primary:Musica"), permissoes))
    }

    @Test
    fun raizDeVolumeAceitaDocumentosAbaixoDela() {
        val raiz = listOf(PartesDeUriSaf(auth, "primary:", "primary:"))
        assertTrue(uriSafPermitida(PartesDeUriSaf(auth, null, "primary:Musica/x.mp3"), raiz))
    }

    @Test
    fun pastaDeNomeParecidoNaoEhAceita() {
        val alvo = PartesDeUriSaf(auth, null, "primary:Musica2/x.mp3")
        assertFalse(uriSafPermitida(alvo, permissoes))
    }

    @Test
    fun documentoForaDaArvoreSemFormaDeArvoreNaoEhAceito() {
        val alvo = PartesDeUriSaf(auth, null, "primary:Downloads/x.mp3")
        assertFalse(uriSafPermitida(alvo, permissoes))
    }

    @Test
    fun arvoreDeDownloadsComIdOpacoEhAceitaPelaArvore() {
        val authDownloads = "com.android.providers.downloads.documents"
        val permissao = listOf(PartesDeUriSaf(authDownloads, "downloads", "downloads"))
        val alvo = PartesDeUriSaf(authDownloads, "downloads", "msf:123")
        assertTrue(uriSafPermitida(alvo, permissao))
    }

    @Test
    fun documentoDeIdOpacoSoDeDocumentoSemPermissaoPropriaNaoEhAceito() {
        val authDownloads = "com.android.providers.downloads.documents"
        val permissao = listOf(PartesDeUriSaf(authDownloads, "downloads", "downloads"))
        assertFalse(uriSafPermitida(PartesDeUriSaf(authDownloads, null, "msf:123"), permissao))
    }

    @Test
    fun uriDeOutraArvoreNaoEhAceita() {
        val alvo = PartesDeUriSaf(auth, "primary:Documentos", "primary:Musica/x.mp3")
        assertFalse(uriSafPermitida(alvo, permissoes))
    }

    @Test
    fun documentoComPermissaoPropriaEhAceito() {
        val permissaoDoArquivo = PartesDeUriSaf(auth, null, "primary:Livros/cap.mp3")
        assertTrue(uriSafPermitida(PartesDeUriSaf(auth, null, "primary:Livros/cap.mp3"), listOf(permissaoDoArquivo)))
    }

    @Test
    fun documentoSemPermissaoPropriaNemArvoreNaoEhAceito() {
        val permissaoDoArquivo = PartesDeUriSaf(auth, null, "primary:Livros/cap.mp3")
        assertFalse(uriSafPermitida(PartesDeUriSaf(auth, null, "primary:Livros/outro.mp3"), listOf(permissaoDoArquivo)))
    }

    @Test
    fun outraAutoridadeComMesmoCaminhoNaoEhAceita() {
        val alvo = PartesDeUriSaf("com.exemplo.provedor", null, "primary:Musica/x.mp3")
        assertFalse(uriSafPermitida(alvo, permissoes))
    }

    @Test
    fun semPermissoesPersistidasNadaEhAceito() {
        assertFalse(uriSafPermitida(PartesDeUriSaf(auth, null, "primary:Musica/x.mp3"), emptyList()))
    }

    @Test
    fun estaDentroAceitaIgualEAbaixoSemConfundirPrefixo() {
        assertTrue(estaDentro("primary:Musica", raiz = "primary:Musica"))
        assertTrue(estaDentro("primary:Musica/a", raiz = "primary:Musica"))
        assertFalse(estaDentro("primary:Musicas", raiz = "primary:Musica"))
    }
}
