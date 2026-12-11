package com.jonjonesbr.audiobookgen.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificadorDeAtualizacaoTest {

    @Test
    fun compararVersoesComESemPrefixoV() {
        assertTrue(VerificadorDeAtualizacao.compararVersoes("1.9.15", "v1.9.16") < 0)
        assertTrue(VerificadorDeAtualizacao.compararVersoes("v1.9.15", "1.10.0") < 0)
        assertEquals(0, VerificadorDeAtualizacao.compararVersoes("1.9.15", "v1.9.15"))
        assertTrue(VerificadorDeAtualizacao.compararVersoes("1.9.16", "1.9.15") > 0)
    }

    @Test
    fun parseReleaseJsonValidaPrefereApkLylyReader() {
        val json = """
            {
              "tag_name": "v1.9.16",
              "name": "LylyReader v1.9.16",
              "body": "Novidades da versão",
              "html_url": "https://github.com/JonJonesBR/LylyReader/releases/tag/v1.9.16",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "outro.apk",
                  "size": 1000,
                  "browser_download_url": "https://github.com/JonJonesBR/LylyReader/releases/download/v1.9.16/outro.apk"
                },
                {
                  "name": "LylyReader-v1.9.16.apk",
                  "size": 45000000,
                  "browser_download_url": "https://github.com/JonJonesBR/LylyReader/releases/download/v1.9.16/LylyReader-v1.9.16.apk"
                }
              ]
            }
        """.trimIndent()
        val info = VerificadorDeAtualizacao.parseReleaseJson(json)
        assertNotNull(info)
        assertEquals("1.9.16", info!!.versao)
        assertEquals("LylyReader v1.9.16", info.titulo)
        assertEquals("Novidades da versão", info.notas)
        assertTrue(info.urlApk.endsWith("LylyReader-v1.9.16.apk"))
        assertEquals(45_000_000L, info.tamanhoBytes)
    }

    @Test
    fun parseReleaseJsonIgnoraDraftPrereleaseESemApkHttps() {
        val assetHttps = """[{"name":"LylyReader-v1.9.16.apk","browser_download_url":"https://x/a.apk"}]"""
        val assetHttp = """[{"name":"LylyReader-v1.9.16.apk","browser_download_url":"http://x/a.apk"}]"""
        val assetTxt = """[{"name":"notes.txt","browser_download_url":"https://x/notes.txt"}]"""
        val draft = """{"tag_name":"v1.9.16","draft":true,"assets":$assetHttps}"""
        val pre = """{"tag_name":"v1.9.16","prerelease":true,"assets":$assetHttps}"""
        val http = """{"tag_name":"v1.9.16","assets":$assetHttp}"""
        val semApk = """{"tag_name":"v1.9.16","assets":$assetTxt}"""

        assertNull(VerificadorDeAtualizacao.parseReleaseJson(draft))
        assertNull(VerificadorDeAtualizacao.parseReleaseJson(pre))
        assertNull(VerificadorDeAtualizacao.parseReleaseJson(http))
        assertNull(VerificadorDeAtualizacao.parseReleaseJson(semApk))
    }

    @Test
    fun deveVerificarAutomaticamenteRespeitaIntervalo24h() {
        val h24 = VerificadorDeAtualizacao.INTERVALO_PADRAO_MS
        assertTrue(VerificadorDeAtualizacao.deveVerificarAutomaticamente(0L, 1_000L))
        assertFalse(VerificadorDeAtualizacao.deveVerificarAutomaticamente(1_000L, 1_000L + h24 - 1L))
        assertTrue(VerificadorDeAtualizacao.deveVerificarAutomaticamente(1_000L, 1_000L + h24))
    }

    @Test
    fun deveAvisarUsuarioRespeitaVersaoIgnorada() {
        val remota = InfoAtualizacao("1.9.16", "v1.9.16", "", "https://x/a.apk", 10L, "https://x")
        assertTrue(VerificadorDeAtualizacao.deveAvisarUsuario("1.9.15", remota, null))
        assertFalse(VerificadorDeAtualizacao.deveAvisarUsuario("1.9.15", remota, "1.9.16"))
        assertFalse(VerificadorDeAtualizacao.deveAvisarUsuario("1.9.16", remota, null))
    }
}
