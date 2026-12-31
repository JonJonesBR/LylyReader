package com.jonjonesbr.audiobookgen.ui

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissoesDoAppTest {
    @Test
    fun androidOitoENoveRecebemGravacaoQueIncluiALeitura() {
        assertEquals(Manifest.permission.WRITE_EXTERNAL_STORAGE, PermissoesDoApp.permissaoDeAudiosPara(26))
        assertEquals(Manifest.permission.WRITE_EXTERNAL_STORAGE, PermissoesDoApp.permissaoDeAudiosPara(28))
    }

    @Test
    fun androidDezAoDozeUsaLeituraDoArmazenamento() {
        assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, PermissoesDoApp.permissaoDeAudiosPara(29))
        assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, PermissoesDoApp.permissaoDeAudiosPara(32))
    }

    @Test
    fun androidTrezeEmDianteUsaLeituraDeAudios() {
        assertEquals(Manifest.permission.READ_MEDIA_AUDIO, PermissoesDoApp.permissaoDeAudiosPara(33))
    }
}
