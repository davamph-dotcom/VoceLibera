package com.davide.vocelibera

import android.content.Context
import com.davide.vocelibera.audio.EngineConfig
import com.davide.vocelibera.audio.InstrumentStems
import com.davide.vocelibera.meta.MusicMeta
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

data class SongResult(
    val dir: File,
    val title: String,
    /** Metadati musicali della sorgente (v1.7.0): tag o fallback nome file. */
    val meta: MusicMeta = MusicMeta(),
    /** Copertina salvata nella cartella separazione (cover.jpg/png). */
    val coverFile: File? = null,
    val baseWav: File,
    /** Voce completa (principale + cori): compatibilità progetti vecchi. */
    val voceWav: File,
    /** Solo con "Mantieni i cori": voce principale e cori/seconde voci. */
    val leadWav: File? = null,
    val coriWav: File? = null,
    val durationMs: Long,
    val modelLabel: String,
    val elapsedMs: Long,
    /** Solo build personale Strumenti: 6 stem correnti per id. */
    val instrumentStems: Map<String, File> = emptyMap(),
) {
    val hasChoirs: Boolean
        get() = leadWav?.exists() == true && coriWav?.exists() == true
    val hasInstruments: Boolean
        get() = instrumentStems.size == InstrumentStems.ALL.size &&
            instrumentStems.values.all { it.exists() }
}

sealed interface WorkState {
    data object Idle : WorkState
    data class Running(val progress: Float, val label: String) : WorkState
    data class Done(val result: SongResult) : WorkState
    data class Error(val message: String) : WorkState
}

object AppState {
    val work = MutableStateFlow<WorkState>(WorkState.Idle)
    val log = MutableStateFlow<List<String>>(emptyList())
    /** Benchmark motore in corso (per back/animazione suite). */
    val benchRunning = MutableStateFlow(false)
    /**
     * Separazione LOCALE in corso su questo telefono. Distinta da [work],
     * che diventa Running anche per un job remoto: la modalità server deve
     * rifiutare solo se il motore locale è davvero occupato, altrimenti un
     * test client+server sullo stesso telefono si autoblocca (v2.2.1).
     */
    val localSeparationRunning = MutableStateFlow(false)
    @Volatile var cancelRequested = false

    fun addLog(line: String) {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ITALY)
            .format(java.util.Date())
        log.value = (log.value + "[$time] $line").takeLast(60)
    }

    fun clearLog() { log.value = emptyList() }
}

/** Motore scelto dal benchmark, salvato per modello. */
object EnginePrefs {
    fun get(ctx: Context, modelId: String): EngineConfig {
        val name = ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE)
            .getString("engine_$modelId", null)
        return EngineConfig.entries.firstOrNull { it.name == name }
            ?: EngineConfig.CPU_ALL
    }
    fun set(ctx: Context, modelId: String, config: EngineConfig) {
        ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE).edit()
            .putString("engine_$modelId", config.name).apply()
    }
    fun has(ctx: Context, modelId: String): Boolean =
        ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE)
            .contains("engine_$modelId")
}

/** Tonalità/tempo ricordati per ogni separazione (Fase 2). */
object PitchTempoPrefs {
    fun get(ctx: Context, dirName: String): Pair<Int, Int> {
        val p = ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE)
        return p.getInt("pt_st_$dirName", 0) to p.getInt("pt_tempo_$dirName", 100)
    }
    fun set(ctx: Context, dirName: String, semitones: Int, tempoPercent: Int) {
        ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE).edit()
            .putInt("pt_st_$dirName", semitones)
            .putInt("pt_tempo_$dirName", tempoPercent).apply()
    }
}
