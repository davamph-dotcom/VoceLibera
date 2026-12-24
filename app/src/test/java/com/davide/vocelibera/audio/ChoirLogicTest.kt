package com.davide.vocelibera.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChoirLogicTest {
    @Test fun leadIsResidualWithCompensation() {
        // voci 0.8, cori diretti 0.2 -> principale 0.8 - 0.2*1.065
        assertEquals(0.587f, ChoirLogic.leadSample(0.8f, 0.2f), 0.0001f)
        assertEquals(-0.8f, ChoirLogic.leadSample(-0.8f, 0f), 0.0001f)
    }

    @Test fun commonScaleOnlyLowersAndKeepsRatios() {
        assertEquals(1f, ChoirLogic.commonScale(listOf(0.5f, 0.891f)), 0.0001f)
        val scale = ChoirLogic.commonScale(listOf(0.4f, 1.782f))
        assertEquals(0.5f, scale, 0.0001f)
        // Stesso fattore per tutti: il rapporto cori/base non cambia.
        assertEquals(0.4f / 1.782f, (0.4f * scale) / (1.782f * scale), 0.0001f)
        assertTrue(ChoirLogic.gainDb(scale) < 0.0)
    }

    @Test fun presetsMatchRequestedMixes() {
        assertEquals(
            ChoirLogic.Gains(1f, 0f, 0f, 1f),
            ChoirLogic.Preset.BASE_CORI.gains)
        assertEquals(
            ChoirLogic.Gains(1f, 0f, 1f, 0f),
            ChoirLogic.Preset.BASE_LEAD.gains)
        assertEquals(
            ChoirLogic.Gains(0f, 0f, 0f, 1f),
            ChoirLogic.Preset.SOLO_CORI.gains)
        assertEquals(
            ChoirLogic.Gains(1f, 0f, 1f, 1f),
            ChoirLogic.Preset.TUTTO.gains)
    }

    @Test fun muteWinsAndSoloIsolates() {
        val gains = ChoirLogic.Gains(1f, 1f, 0.8f, 0.6f)
        assertEquals(0f, ChoirLogic.effectiveGain(
            ChoirLogic.Stem.CORI, gains,
            muted = setOf(ChoirLogic.Stem.CORI),
            solo = setOf(ChoirLogic.Stem.CORI)), 0.0001f)
        assertEquals(0.6f, ChoirLogic.effectiveGain(
            ChoirLogic.Stem.CORI, gains, emptySet(),
            setOf(ChoirLogic.Stem.CORI)), 0.0001f)
        assertEquals(0f, ChoirLogic.effectiveGain(
            ChoirLogic.Stem.BASE, gains, emptySet(),
            setOf(ChoirLogic.Stem.CORI)), 0.0001f)
        assertEquals(0.8f, ChoirLogic.effectiveGain(
            ChoirLogic.Stem.LEAD, gains, emptySet(), emptySet()), 0.0001f)
    }

    @Test fun projectStemCompatibility() {
        val legacy = setOf("base.wav", "voce.wav", "meta.json")
        assertTrue(ChoirLogic.Files.isLegacyTwoStem(legacy))
        assertFalse(ChoirLogic.Files.hasChoirs(legacy))
        val three = legacy + setOf("voce_principale.wav", "cori.wav")
        assertTrue(ChoirLogic.Files.hasChoirs(three))
        assertFalse(ChoirLogic.Files.isLegacyTwoStem(three))
        // Un solo stem cori senza principale non è un progetto valido.
        assertFalse(ChoirLogic.Files.hasChoirs(legacy + "cori.wav"))
    }

    @Test fun weightedPeakForPresetMixes() {
        val base = floatArrayOf(0.5f, -0.9f)
        val cori = floatArrayOf(0.5f, 0.2f)
        assertEquals(1.0f, ChoirLogic.weightedPeak(
            listOf(base, cori), listOf(1f, 1f)), 0.0001f)
    }
}
