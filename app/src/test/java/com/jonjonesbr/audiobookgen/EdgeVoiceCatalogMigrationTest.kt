package com.jonjonesbr.audiobookgen

import com.jonjonesbr.audiobookgen.util.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeVoiceCatalogMigrationTest {

    @Test fun vozesEdgeRemovidasNaoEstaoNoCatalogo() {
        val ids = VoiceCatalog.forEngine("edge").map { it.id }.toSet()
        assertEquals("pt-BR-FranciscaNeural", VoiceCatalog.defaultFor("edge").id)
        val removidas = listOf(
            "pt-BR-ThalitaMultilingualNeural",
            "pt-PT-FernandaNeural",
            "es-MX-DaliaMultilingualNeural",
            "es-MX-JorgeMultilingualNeural",
            "fr-FR-VivienneMultilingualNeural",
            "fr-FR-RemyMultilingualNeural",
            "de-DE-SeraphinaMultilingualNeural",
            "de-DE-FlorianMultilingualNeural",
            "it-IT-GiuseppeMultilingualNeural"
        )
        assertTrue(removidas.none { it in ids })
    }

    @Test fun migraIdsEdgeDescontinuadosPreservandoAtivos() {
        assertEquals("pt-BR-FranciscaNeural", VoiceCatalog.migrarVozEdgeRemovida("pt-BR-ThalitaMultilingualNeural"))
        assertEquals("pt-PT-RaquelNeural", VoiceCatalog.migrarVozEdgeRemovida("pt-PT-FernandaNeural"))
        assertEquals("es-MX-DaliaNeural", VoiceCatalog.migrarVozEdgeRemovida("es-MX-DaliaMultilingualNeural"))
        assertEquals("es-MX-JorgeNeural", VoiceCatalog.migrarVozEdgeRemovida("es-MX-JorgeMultilingualNeural"))
        assertEquals("fr-FR-YvetteNeural", VoiceCatalog.migrarVozEdgeRemovida("fr-FR-VivienneMultilingualNeural"))
        assertEquals("fr-FR-YvesNeural", VoiceCatalog.migrarVozEdgeRemovida("fr-FR-RemyMultilingualNeural"))
        assertEquals("de-DE-TanjaNeural", VoiceCatalog.migrarVozEdgeRemovida("de-DE-SeraphinaMultilingualNeural"))
        assertEquals("de-DE-ChristophNeural", VoiceCatalog.migrarVozEdgeRemovida("de-DE-FlorianMultilingualNeural"))
        assertEquals("it-IT-DiegoNeural", VoiceCatalog.migrarVozEdgeRemovida("it-IT-GiuseppeMultilingualNeural"))
        assertEquals("pt-BR-AntonioNeural", VoiceCatalog.migrarVozEdgeRemovida("pt-BR-AntonioNeural"))
    }
}
