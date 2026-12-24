package com.davide.vocelibera.audio

import kotlin.math.abs

/**
 * Logica pura di "Mantieni i cori" (v2.4.0), separata dall'engine per
 * poterla testare senza Android/ONNX.
 *
 * Semantica verificata sulla prova "Luce" del 2026-12-23: l'output
 * diretto del modello karaoke KARA_2 è tutto tranne la voce principale,
 * cioè cori/seconde voci; la voce principale è il residuo
 * vociComplete - cori * compensation (1.065). Non è una separazione
 * cantante 1 / cantante 2.
 */
object ChoirLogic {
    const val COMPENSATION = 1.065f
    const val TARGET_PEAK = 0.891f // -1 dBFS

    /** Campione voce principale dal residuo, senza clipping nascosto. */
    fun leadSample(completeVocals: Float, choirsDirect: Float): Float =
        completeVocals - choirsDirect * COMPENSATION

    /**
     * Guadagno comune a tutti gli stem: se il picco più alto (stem o mix
     * preset) supera -1 dBFS si abbassa tutto dello stesso fattore, così
     * i rapporti relativi restano invariati e nessun file clippa.
     * Mai guadagni diversi per stem, mai cori alzati in silenzio.
     */
    fun commonScale(peaks: Iterable<Float>): Float {
        val peak = peaks.maxOrNull() ?: 0f
        return if (peak > TARGET_PEAK) TARGET_PEAK / peak else 1f
    }

    fun gainDb(scale: Float): Double =
        if (scale > 0f) 20.0 * kotlin.math.log10(scale.toDouble()) else 0.0

    enum class Stem { BASE, VOCE, LEAD, CORI }

    data class Gains(
        val base: Float,
        val voce: Float,
        val lead: Float,
        val cori: Float,
    )

    /** Preset mixer a tre tracce (progetti con cori). */
    enum class Preset(val label: String, val gains: Gains) {
        BASE_CORI("Base + cori", Gains(1f, 0f, 0f, 1f)),
        BASE_LEAD("Base + voce principale", Gains(1f, 0f, 1f, 0f)),
        SOLO_CORI("Solo cori", Gains(0f, 0f, 0f, 1f)),
        TUTTO("Tutto", Gains(1f, 0f, 1f, 1f)),
        KARAOKE("🎤 Karaoke", Gains(1f, 0f, 0f, 0f)),
        GUIDA("Voce guida", Gains(1f, 0f, 0.25f, 0.25f)),
    }

    /**
     * Guadagno effettivo con mute/solo: se almeno uno stem è in solo,
     * suonano solo quelli; il mute vince sempre. Lo slider resta il
     * volume scelto dall'utente e non viene riscritto.
     */
    fun effectiveGain(
        stem: Stem,
        gains: Gains,
        muted: Set<Stem>,
        solo: Set<Stem>,
    ): Float {
        if (stem in muted) return 0f
        if (solo.isNotEmpty() && stem !in solo) return 0f
        return when (stem) {
            Stem.BASE -> gains.base
            Stem.VOCE -> gains.voce
            Stem.LEAD -> gains.lead
            Stem.CORI -> gains.cori
        }
    }

    /** Nomi file stem in cartella separazione: vecchi 2 stem invariati. */
    object Files {
        const val BASE = "base.wav"
        const val VOCE = "voce.wav"
        const val LEAD = "voce_principale.wav"
        const val CORI = "cori.wav"

        fun hasChoirs(existingNames: Set<String>): Boolean =
            LEAD in existingNames && CORI in existingNames

        fun isLegacyTwoStem(existingNames: Set<String>): Boolean =
            BASE in existingNames && VOCE in existingNames &&
                !hasChoirs(existingNames)
    }

    /** Picco assoluto di una somma pesata di campioni allineati. */
    fun weightedPeak(samples: List<FloatArray>, weights: List<Float>): Float {
        require(samples.size == weights.size)
        if (samples.isEmpty()) return 0f
        val n = samples.minOf { it.size }
        var peak = 0f
        for (i in 0 until n) {
            var v = 0f
            for (k in samples.indices) v += samples[k][i] * weights[k]
            peak = maxOf(peak, abs(v))
        }
        return peak
    }
}
