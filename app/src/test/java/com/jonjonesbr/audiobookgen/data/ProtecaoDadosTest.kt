package com.jonjonesbr.audiobookgen.data

import android.content.SharedPreferences
import com.jonjonesbr.audiobookgen.domain.InfoAtualizacao
import com.jonjonesbr.audiobookgen.tts.sha256Hex
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.json.JSONArray
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ProtecaoDadosTest {
    @get:Rule val pasta = TemporaryFolder()

    @Test fun rejeitaApkSemHashOuAlteradoComMesmoTamanho() {
        val apk = pasta.newFile().apply { writeText("abc") }
        val info = InfoAtualizacao("1", "", "", "", apk.length(), "", sha256Hex(apk))
        AtualizacaoAppRepository.conferirApkBaixado(apk, info)
        assertThrows(IOException::class.java) {
            AtualizacaoAppRepository.conferirApkBaixado(apk, info.copy(sha256 = null))
        }
        apk.writeText("def")
        assertThrows(IOException::class.java) { AtualizacaoAppRepository.conferirApkBaixado(apk, info) }
    }

    @Test fun preservaDadosTruncadosAntesDeDevolverListaVazia() {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val prefs = mockk<SharedPreferences>()
        val raw = "[{"
        every { prefs.getString("dados_json_ilegivel", null) } returns null
        every { prefs.edit() } returns editor
        every { editor.putString("dados_json_ilegivel", raw) } returns editor
        val itens = lerListaProtegida(prefs, "dados", raw) { listOf(JSONArray(it)) }
        assertTrue(itens.isEmpty())
        verify { editor.putString("dados_json_ilegivel", raw) }
        verify { editor.apply() }
    }
}
