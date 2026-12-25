package com.davide.vocelibera.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class InstrumentsTest {
    @Test fun stemOrderAndFiles() {
        assertEquals(
            listOf("batteria", "basso", "altro", "voce_strumenti",
                "chitarra", "pianoforte"),
            InstrumentStems.ALL.map { it.id })
        assertEquals(136_428_532L, InstrumentModel.SIZE_BYTES)
        assertEquals(343_980, InstrumentModel.SEGMENT)
        assertTrue(InstrumentModel.LICENSE_NOTICE.contains("non sono GPL/MIT"))
    }

    @Test fun gainMuteSoloAndPresets() {
        val gains = InstrumentStems.ALL.associate { it.id to 1f }
        assertEquals(0f, InstrumentStems.effectiveGain(
            "basso", gains, setOf("basso"), emptySet()), 0.001f)
        assertEquals(0f, InstrumentStems.effectiveGain(
            "basso", gains, emptySet(), setOf("batteria")), 0.001f)
        assertEquals(1f, InstrumentStems.effectiveGain(
            "batteria", gains, emptySet(), setOf("batteria")), 0.001f)
        val senzaVoce = InstrumentStems.PRESETS
            .first { it.label == "Senza voce" }
        assertEquals(0f, senzaVoce.gains["voce_strumenti"]!!, 0.001f)
        assertEquals(1f, senzaVoce.gains["batteria"]!!, 0.001f)
    }

    @Test fun versionsAndManifestPreserveOriginal() {
        val dir = Files.createTempDirectory("strumenti-test").toFile()
        try {
            for (stem in InstrumentStems.ALL) {
                File(dir, stem.fileName).writeBytes(ByteArray(100))
            }
            File(dir, "batteria_v2.wav").writeBytes(ByteArray(120))
            File(dir, "batteria_v3.wav").writeBytes(ByteArray(130))
            val batteria = InstrumentStems.byId("batteria")!!
            assertEquals(3, InstrumentStems.currentVersion(dir, batteria))
            assertEquals("batteria_v3.wav",
                InstrumentStems.currentFile(dir, batteria)?.name)
            assertTrue(File(dir, "batteria.wav").exists())
            assertTrue(InstrumentStems.hasAll(dir))
            InstrumentStems.writeManifest(dir, "test")
            val manifest = File(dir, "stems.json").readText()
            assertTrue(manifest.contains("\"batteria_v3.wav\""))
            assertTrue(manifest.contains("\"version\": 3"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
