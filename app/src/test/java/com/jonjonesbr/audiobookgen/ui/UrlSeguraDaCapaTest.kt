package com.jonjonesbr.audiobookgen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlSeguraDaCapaTest {
    @Test fun httpViraHttps() {
        assertEquals(
            "https://covers.openlibrary.org/b/id/1-M.jpg",
            urlSeguraDaCapa("http://covers.openlibrary.org/b/id/1-M.jpg"),
        )
    }

    @Test fun httpsMantemAUrl() {
        assertEquals(
            "https://covers.openlibrary.org/b/id/1-M.jpg",
            urlSeguraDaCapa("https://covers.openlibrary.org/b/id/1-M.jpg"),
        )
    }

    @Test fun outroEsquemaVazioOuLixoDevolvemNull() {
        assertNull(urlSeguraDaCapa("ftp://servidor.exemplo/capa.jpg"))
        assertNull(urlSeguraDaCapa(""))
        assertNull(urlSeguraDaCapa("lixo sem esquema"))
        assertNull(urlSeguraDaCapa("https://"))
    }
}
