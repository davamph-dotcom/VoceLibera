package com.davide.vocelibera.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sezioni v2.7.0: "Cosa vuoi fare?" una sezione alla volta, Separa
 * prima schermata, Strumenti solo edizione personale, vecchia Home
 * normalizzata in Separa. Nessun Android richiesto.
 */
class VoceSectionsTest {

    @Test fun publicSectionsWithoutStrumenti() {
        assertEquals(
            listOf("separa", "mixer", "libreria", "motore"),
            voceSectionIds(personal = false),
        )
        assertFalse("strumenti" in voceSectionIds(personal = false))
    }

    @Test fun personalSectionsWithStrumenti() {
        assertEquals(
            listOf("separa", "mixer", "libreria", "strumenti", "motore"),
            voceSectionIds(personal = true),
        )
    }

    @Test fun separaIsFirstSection() {
        assertEquals("separa", voceSectionIds(personal = false).first())
        assertEquals("separa", voceSectionIds(personal = true).first())
    }

    @Test fun normalizeOldHomeAndUnknownToSepara() {
        assertEquals("separa", normalizeVoceSection("home", personal = true))
        assertEquals("separa", normalizeVoceSection("home", personal = false))
        assertEquals("separa", normalizeVoceSection("", personal = false))
        assertEquals("separa", normalizeVoceSection("ignota", personal = true))
    }

    @Test fun normalizeStrumentiOnlyPersonal() {
        assertEquals(
            "strumenti", normalizeVoceSection("strumenti", personal = true))
        assertEquals(
            "separa", normalizeVoceSection("strumenti", personal = false))
    }

    @Test fun normalizeKeepsValidSections() {
        voceSectionIds(personal = true).forEach { id ->
            assertEquals(id, normalizeVoceSection(id, personal = true))
        }
        voceSectionIds(personal = false).forEach { id ->
            assertEquals(id, normalizeVoceSection(id, personal = false))
        }
    }

    @Test fun hintsPresentForEverySection() {
        voceSectionIds(personal = true).forEach { id ->
            assertTrue(voceSectionHint(id).isNotBlank())
        }
    }
}
