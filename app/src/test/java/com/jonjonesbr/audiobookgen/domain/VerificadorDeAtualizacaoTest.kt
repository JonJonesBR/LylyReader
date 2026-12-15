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
        val h24 = DIA_MS
        assertTrue(VerificadorDeAtualizacao.deveVerificarAutomaticamente(0L, 1_000L, h24))
        assertFalse(VerificadorDeAtualizacao.deveVerificarAutomaticamente(1_000L, 1_000L + h24 - 1L, h24))
        assertTrue(VerificadorDeAtualizacao.deveVerificarAutomaticamente(1_000L, 1_000L + h24, h24))
    }

    @Test
    fun intervaloPadraoEDeDoisDias() {
        assertEquals(FrequenciaAtualizacao.A_CADA_2_DIAS, FrequenciaAtualizacao.PADRAO)
        assertEquals(2L * DIA_MS, VerificadorDeAtualizacao.INTERVALO_PADRAO_MS)
        assertFalse(VerificadorDeAtualizacao.deveVerificarAutomaticamente(AGORA, AGORA + 2L * DIA_MS - 1L))
        assertTrue(VerificadorDeAtualizacao.deveVerificarAutomaticamente(AGORA, AGORA + 2L * DIA_MS))
    }

    @Test
    fun relogioQueVoltouParaTrasLiberaChecagem() {
        assertTrue(VerificadorDeAtualizacao.deveVerificarAutomaticamente(AGORA, AGORA - 1L, DIA_MS))
    }

    @Test
    fun frequenciaDecideChecagemAoAbrir() {
        val ultima = AGORA - 3L * DIA_MS
        val ontem = AGORA - DIA_MS
        fun checa(f: FrequenciaAtualizacao, ultimaMs: Long, jaVerificou: Boolean = false) =
            VerificadorDeAtualizacao.deveVerificarAutomaticamente(f, ultimaMs, AGORA, jaVerificou)

        // Toda vez que abrir: uma checagem por abertura, mesmo que tenha checado agora há pouco.
        assertTrue(checa(FrequenciaAtualizacao.AO_ABRIR, AGORA - 1L))
        assertFalse(checa(FrequenciaAtualizacao.AO_ABRIR, AGORA - 1L, jaVerificou = true))
        // Intervalos: só depois de passar o prazo.
        assertTrue(checa(FrequenciaAtualizacao.DIARIA, ontem))
        assertFalse(checa(FrequenciaAtualizacao.A_CADA_2_DIAS, ontem))
        assertTrue(checa(FrequenciaAtualizacao.A_CADA_2_DIAS, ultima))
        assertFalse(checa(FrequenciaAtualizacao.A_CADA_5_DIAS, ultima))
        assertTrue(checa(FrequenciaAtualizacao.A_CADA_5_DIAS, AGORA - 5L * DIA_MS))
        assertFalse(checa(FrequenciaAtualizacao.SEMANAL, AGORA - 6L * DIA_MS))
        assertTrue(checa(FrequenciaAtualizacao.SEMANAL, AGORA - 7L * DIA_MS))
        // A primeira checagem de todas (nada gravado) acontece em qualquer intervalo.
        assertTrue(checa(FrequenciaAtualizacao.SEMANAL, 0L))
        // Nunca: nem na primeira vez, nem com o prazo vencido.
        assertFalse(checa(FrequenciaAtualizacao.NUNCA, 0L))
        assertFalse(checa(FrequenciaAtualizacao.NUNCA, ultima))
    }

    @Test
    fun frequenciaGravadaVoltaIgualEValorDesconhecidoViraPadrao() {
        FrequenciaAtualizacao.entries.forEach { assertEquals(it, FrequenciaAtualizacao.deDias(it.dias)) }
        assertEquals(FrequenciaAtualizacao.PADRAO, FrequenciaAtualizacao.deDias(42))
        assertNull(FrequenciaAtualizacao.NUNCA.intervaloMs)
        assertEquals(0L, FrequenciaAtualizacao.AO_ABRIR.intervaloMs)
    }

    @Test
    fun reabreSoQuandoOProprioAppPediuAAtualizacaoHaPouco() {
        val janela = VerificadorDeAtualizacao.JANELA_REABRIR_MS
        assertTrue(VerificadorDeAtualizacao.atualizacaoPedidaPeloApp(AGORA - 5_000L, AGORA))
        assertTrue(VerificadorDeAtualizacao.atualizacaoPedidaPeloApp(AGORA - janela, AGORA))
        assertFalse(VerificadorDeAtualizacao.atualizacaoPedidaPeloApp(AGORA - janela - 1L, AGORA))
        assertFalse(VerificadorDeAtualizacao.atualizacaoPedidaPeloApp(0L, AGORA))
        assertFalse(VerificadorDeAtualizacao.atualizacaoPedidaPeloApp(AGORA + 1L, AGORA))
    }

    @Test
    fun deveAvisarUsuarioRespeitaVersaoIgnorada() {
        val remota = InfoAtualizacao("1.9.16", "v1.9.16", "", "https://x/a.apk", 10L, "https://x")
        assertTrue(VerificadorDeAtualizacao.deveAvisarUsuario("1.9.15", remota, null))
        assertFalse(VerificadorDeAtualizacao.deveAvisarUsuario("1.9.15", remota, "1.9.16"))
        assertFalse(VerificadorDeAtualizacao.deveAvisarUsuario("1.9.16", remota, null))
    }

    @Test
    fun parseReleaseJsonLeSha256DoDigestDoAssetEscolhido() {
        val hex = "a".repeat(64)
        val json = """
            {
              "tag_name": "v2.0.0",
              "assets": [
                {"name": "outro.apk", "browser_download_url": "https://x/outro.apk",
                 "size": 5, "digest": "sha256:${"b".repeat(64)}"},
                {"name": "LylyReader-2.0.0.apk", "browser_download_url": "https://x/l.apk",
                 "size": 9, "digest": "sha256:$hex"}
              ]
            }
        """.trimIndent()
        val info = VerificadorDeAtualizacao.parseReleaseJson(json)
        assertNotNull(info)
        assertEquals("https://x/l.apk", info!!.urlApk)
        assertEquals(hex, info.sha256)
    }

    @Test
    fun parseReleaseJsonSemDigestOuComDigestInvalidoDeixaSha256Nulo() {
        val asset = """"name": "a.apk", "browser_download_url": "https://x/a.apk""""
        val semDigest = """{"tag_name": "v2.0.0", "assets": [{$asset}]}"""
        assertNull(VerificadorDeAtualizacao.parseReleaseJson(semDigest)!!.sha256)
        val invalido = """{"tag_name": "v2.0.0", "assets": [{$asset, "digest": "md5:abc"}]}"""
        assertNull(VerificadorDeAtualizacao.parseReleaseJson(invalido)!!.sha256)
    }

    @Test
    fun nomeDoArquivoApkNaoDeixaATagSairDaPasta() {
        assertEquals("LylyReader-1.9.16.apk", VerificadorDeAtualizacao.nomeDoArquivoApk("1.9.16"))
        assertEquals("LylyReader-etcpasswd.apk", VerificadorDeAtualizacao.nomeDoArquivoApk("../../etc/passwd"))
        assertEquals("LylyReader-nova.apk", VerificadorDeAtualizacao.nomeDoArquivoApk("/.."))
    }

    private companion object {
        const val DIA_MS = 24L * 60L * 60L * 1000L
        const val AGORA = 1_800_000_000_000L
    }
}
