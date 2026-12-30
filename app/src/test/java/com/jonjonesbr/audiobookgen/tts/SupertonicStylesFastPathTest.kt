package com.jonjonesbr.audiobookgen.tts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SupertonicStylesFastPathTest {

    @get:Rule
    val pasta = TemporaryFolder()

    @Test
    fun `estilosEmbutidosPresentes exige todos os 10 arquivos nao vazios`() {
        val baseDir = pasta.newFolder("v2")
        assertFalse(SupertonicAssetManager.estilosEmbutidosPresentes(baseDir))

        val estilosDir = File(baseDir, "voice_styles").apply { mkdirs() }
        val nomes = listOf("M1", "M2", "M3", "M4", "M5", "F1", "F2", "F3", "F4", "F5")
        for (nome in nomes) {
            File(estilosDir, "$nome.json").writeText("{}")
        }
        assertTrue(SupertonicAssetManager.estilosEmbutidosPresentes(baseDir))

        // Um único arquivo zerado deve forçar a recópia.
        File(estilosDir, "F5.json").writeText("")
        assertFalse(SupertonicAssetManager.estilosEmbutidosPresentes(baseDir))
    }
}
