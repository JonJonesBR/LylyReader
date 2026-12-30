package com.jonjonesbr.audiobookgen.ui

import android.app.Application
import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CacheDeCapasConfigTest {

    @Test
    fun jpegUsaRgb565ParaReduzirMemoriaPelaMetade() {
        assertEquals(Bitmap.Config.RGB_565, configPreferidaParaCapa("image/jpeg"))
        assertEquals(Bitmap.Config.RGB_565, configPreferidaParaCapa("IMAGE/JPEG"))
        assertEquals(Bitmap.Config.RGB_565, configPreferidaParaCapa("image/jpg"))
    }

    @Test
    fun formatosComCanalAlfaOuDesconhecidosMantemArgb8888() {
        assertEquals(Bitmap.Config.ARGB_8888, configPreferidaParaCapa("image/png"))
        assertEquals(Bitmap.Config.ARGB_8888, configPreferidaParaCapa("image/webp"))
        assertEquals(Bitmap.Config.ARGB_8888, configPreferidaParaCapa(null))
        assertEquals(Bitmap.Config.ARGB_8888, configPreferidaParaCapa(""))
    }
}
