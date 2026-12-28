package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdicoesWikisourceTest {
    private val titulo = "Vinte Mil Léguas Submarinas"
    private val busca = """{"query":{"pages":[
        {"title":"Outra obra","index":2},
        {"title":"$titulo","index":1,"categories":[{"title":"Categoria:!Listas de versões"}]}
    ]}}"""
    private val indice = CatalogoWikisource.interpretar(busca, IdiomaBusca.PT).livros.first()

    @Test
    fun indiceMantemRelevanciaESubstituiAcaoDeAbrirIntroducaoAntiga() {
        assertTrue(CatalogoWikisource.urlBusca(titulo, IdiomaBusca.PT).contains("clcategories="))
        assertEquals(titulo, indice.titulo)
        assertTrue(indice.indiceWikisource)
        assertFalse(indice.permiteBaixarEmLote)
        assertNotEquals(CatalogoWikisource.obra(titulo, IdiomaBusca.PT).chave, indice.chave)
    }

    @Test
    fun volumesNaOrdemDoIndiceMesmoComRespostaInvertidaETranscricoesAusentes() {
        val links = """{"parse":{"links":[
            {"ns":104,"title":"Galeria:O Homem das Águas.pdf","exists":true},
            {"ns":104,"title":"Galeria:O Fundo do Mar.pdf","exists":true},
            {"ns":0,"title":"$titulo/Primeira parte","exists":false}
        ]}}"""
        val imagens = """{"query":{"pages":[
            {"title":"Ficheiro:O Fundo do Mar.pdf","missing":true,
             "imageinfo":[{"url":"https://upload.wikimedia.org/fundo.pdf","size":118203173}]},
            {"title":"Ficheiro:O Homem das Águas.pdf","missing":true,
             "imageinfo":[{"url":"https://upload.wikimedia.org/homem.pdf?utm_source=wiki","size":101642908}]}
        ]}}"""
        val volumes = EdicoesWikisource.consultar(indice) { if ("action=parse" in it) links else imagens }
        assertEquals(listOf("O Homem das Águas", "O Fundo do Mar"), volumes.map { it.titulo })
        assertEquals("https://upload.wikimedia.org/homem.pdf", volumes.first().urlEpub)
        assertEquals(101642908L, volumes.first().bytesPdf)
        assertNotEquals(volumes.first().chave, volumes.last().chave)
        assertTrue(volumes.all { it.nomeArquivo.endsWith(".txt") && !it.permiteBaixarEmLote })
    }

    @Test
    fun preservaEdicaoTranscritaComBarraEIgnoraLinksAusentesOuInadequados() {
        val links = """{"parse":{"links":[
            {"ns":0,"title":"$titulo/Primeira parte","exists":true},
            {"ns":0,"title":"$titulo","exists":true},
            {"ns":104,"title":"Galeria:A.pdf","exists":true},
            {"ns":104,"title":"Galeria:B.pdf","exists":true},
            {"ns":104,"title":"Galeria:C.pdf","exists":false}
        ]}}"""
        val imagens = """{"query":{"pages":[
            {"title":"Ficheiro:A.pdf","imageinfo":[{"url":"https://outro.example/a.pdf","size":12345}]},
            {"title":"Ficheiro:B.pdf","imageinfo":[{"url":"https://upload.wikimedia.org/b.pdf","size":400000000}]}
        ]}}"""
        val livro = EdicoesWikisource.consultar(indice) { if ("action=parse" in it) links else imagens }.single()
        assertEquals("$titulo/Primeira parte", livro.titulo)
        assertTrue(livro.permiteBaixarEmLote)
        assertTrue(livro.urlEpub.endsWith("%2FPrimeira_parte"))
    }
}
