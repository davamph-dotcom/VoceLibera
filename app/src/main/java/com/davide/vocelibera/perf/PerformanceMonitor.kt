package com.davide.vocelibera.perf

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.davide.vocelibera.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** Un campione di prestazioni del processo VoceLibera (v2.2.0). */
data class PerfSample(
    val timeMs: Long,
    /** CPU app normalizzata sulla capacità totale: 100% = tutti i core pieni. */
    val cpuPercent: Float,
    /** Core equivalenti occupati dall'app (es. 5,0 su 8 core). */
    val cpuCores: Float,
    val ramPssMb: Float,
    val nativeHeapMb: Float,
    /** Occupazione per core dell'intero telefono, se /proc/stat è leggibile. */
    val corePercents: List<Float> = emptyList(),
    val thermalStatus: Int? = null,
    val batteryPercent: Int? = null,
    val batteryCurrentMa: Int? = null,
)

data class PerfSummary(
    val label: String,
    val engineLabel: String,
    val durationSec: Long,
    val cpuAvgPercent: Float,
    val cpuPeakPercent: Float,
    val cpuAvgCores: Float,
    val ramAvgMb: Float,
    val ramPeakMb: Float,
    val msPerBlock: Long?,
    val thermalMax: Int?,
) {
    fun logLine(): String = buildString {
        append("Prestazioni $label: CPU media ${fmt1(cpuAvgPercent)}%")
        append(" (picco ${fmt1(cpuPeakPercent)}%, ${fmt1(cpuAvgCores)} core medi)")
        append(", RAM media ${ramAvgMb.roundToInt()} MB")
        append(" (picco ${ramPeakMb.roundToInt()} MB)")
        msPerBlock?.let { append(", $it ms/blocco") }
        thermalMax?.let { append(", termico max ${thermalLabel(it)}") }
        append(", motore $engineLabel, durata ${durationSec}s")
    }
}

data class PerfUiState(
    val active: Boolean = false,
    val label: String = "",
    val engineLabel: String = "",
    val samples: List<PerfSample> = emptyList(),
    val summary: PerfSummary? = null,
    val msPerBlock: Long? = null,
    val blocksPerMinute: Float? = null,
    val etaSec: Long? = null,
    val cores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
) {
    val latest: PerfSample? get() = samples.lastOrNull()
}

/** Buffer circolare bounded: finestra scorrevole del grafico. */
class PerfRingBuffer<T>(private val capacity: Int) {
    private val items = ArrayDeque<T>()
    @Synchronized fun add(item: T) {
        items.addLast(item)
        while (items.size > capacity) items.removeFirst()
    }
    @Synchronized fun snapshot(): List<T> = items.toList()
    @Synchronized fun clear() = items.clear()
    @Synchronized fun size(): Int = items.size
}

/** CPU% normalizzata: delta tempo CPU processo / delta tempo reale / core. */
fun cpuPercent(deltaCpuMs: Long, deltaWallMs: Long, cores: Int): Float {
    if (deltaWallMs <= 0 || cores <= 0) return 0f
    return (deltaCpuMs.toFloat() / deltaWallMs / cores * 100f)
        .coerceIn(0f, 100f)
}

fun cpuCores(deltaCpuMs: Long, deltaWallMs: Long, cores: Int): Float {
    if (deltaWallMs <= 0) return 0f
    return (deltaCpuMs.toFloat() / deltaWallMs).coerceIn(0f, cores.toFloat())
}

fun summarizePerf(
    label: String,
    engineLabel: String,
    samples: List<PerfSample>,
    durationSec: Long,
    msPerBlock: Long?,
): PerfSummary? {
    if (samples.isEmpty()) return null
    return PerfSummary(
        label = label,
        engineLabel = engineLabel,
        durationSec = durationSec,
        cpuAvgPercent = samples.map { it.cpuPercent }.average().toFloat(),
        cpuPeakPercent = samples.maxOf { it.cpuPercent },
        cpuAvgCores = samples.map { it.cpuCores }.average().toFloat(),
        ramAvgMb = samples.map { it.ramPssMb }.average().toFloat(),
        ramPeakMb = samples.maxOf { it.ramPssMb },
        msPerBlock = msPerBlock,
        thermalMax = samples.mapNotNull { it.thermalStatus }.maxOrNull(),
    )
}

fun thermalLabel(status: Int): String = when (status) {
    PowerManager.THERMAL_STATUS_NONE -> "nessuno"
    PowerManager.THERMAL_STATUS_LIGHT -> "leggero"
    PowerManager.THERMAL_STATUS_MODERATE -> "moderato"
    PowerManager.THERMAL_STATUS_SEVERE -> "severo"
    PowerManager.THERMAL_STATUS_CRITICAL -> "critico"
    PowerManager.THERMAL_STATUS_EMERGENCY -> "emergenza"
    PowerManager.THERMAL_STATUS_SHUTDOWN -> "spegnimento"
    else -> "stato $status"
}

fun fmt1(v: Float): String = String.format(Locale.ITALY, "%.1f", v)

/**
 * Monitor prestazioni leggero (v2.2.0): campiona ogni ~500 ms su
 * Dispatchers.Default il processo dell'app (CPU, RAM PSS, heap nativo),
 * stato termico e batteria. Nessun permesso nuovo. La GPU non viene
 * inventata: Android non espone alle app normali una % GPU affidabile
 * per processo; in UI si dichiara solo la delega NNAPI/NPU del motore.
 */
object PerformanceMonitor {
    private const val SAMPLE_MS = 500L
    private const val WINDOW_SAMPLES = 180 // ~90 secondi a 500 ms

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val buffer = PerfRingBuffer<PerfSample>(WINDOW_SAMPLES)
    private var startedAtMs = 0L
    private var label = ""
    @Volatile private var engineLabel = ""
    @Volatile private var msPerBlock: Long? = null
    @Volatile private var blocksPerMinute: Float? = null
    @Volatile private var etaSec: Long? = null

    private val _state = MutableStateFlow(PerfUiState())
    val state: StateFlow<PerfUiState> = _state

    @Synchronized
    fun start(ctx: Context, label: String, engineLabel: String) {
        stopInternal(logSummary = false)
        buffer.clear()
        this.label = label
        this.engineLabel = engineLabel
        msPerBlock = null; blocksPerMinute = null; etaSec = null
        startedAtMs = SystemClock.elapsedRealtime()
        val appCtx = ctx.applicationContext
        publish(active = true, summary = null)
        job = scope.launch {
            var lastCpuMs = Process.getElapsedCpuTime()
            var lastWallMs = SystemClock.elapsedRealtime()
            var lastCoreStats = readCoreStats()
            while (isActive) {
                delay(SAMPLE_MS)
                val nowWall = SystemClock.elapsedRealtime()
                val nowCpu = Process.getElapsedCpuTime()
                val cores = Runtime.getRuntime().availableProcessors()
                    .coerceAtLeast(1)
                val coreStats = readCoreStats()
                val corePercents = coreBusyPercents(lastCoreStats, coreStats)
                lastCoreStats = coreStats
                val sample = PerfSample(
                    timeMs = nowWall,
                    cpuPercent = cpuPercent(
                        nowCpu - lastCpuMs, nowWall - lastWallMs, cores),
                    cpuCores = cpuCores(
                        nowCpu - lastCpuMs, nowWall - lastWallMs, cores),
                    ramPssMb = pssMb(appCtx),
                    nativeHeapMb = Debug.getNativeHeapAllocatedSize() /
                        (1024f * 1024f),
                    corePercents = corePercents,
                    thermalStatus = thermalStatus(appCtx),
                    batteryPercent = batteryPercent(appCtx),
                    batteryCurrentMa = batteryCurrentMa(appCtx),
                )
                lastCpuMs = nowCpu; lastWallMs = nowWall
                buffer.add(sample)
                publish(active = true, summary = _state.value.summary)
            }
        }
    }

    fun setEngine(label: String) {
        engineLabel = label
        publish(active = job?.isActive == true, summary = _state.value.summary)
    }

    /** Aggiornato dal motore a ogni blocco completato. */
    fun updateBlock(done: Int, total: Int, elapsedMs: Long) {
        if (done > 0 && elapsedMs > 0) {
            msPerBlock = elapsedMs / done
            blocksPerMinute = done * 60_000f / elapsedMs
            etaSec = if (total > done) {
                (elapsedMs / done) * (total - done) / 1000
            } else 0L
        }
        publish(active = job?.isActive == true, summary = _state.value.summary)
    }

    fun updateBenchmarkMs(ms: Long) {
        msPerBlock = ms
        blocksPerMinute = if (ms > 0) 60_000f / ms else null
        publish(active = job?.isActive == true, summary = _state.value.summary)
    }

    @Synchronized
    fun stop() = stopInternal(logSummary = true)

    private fun stopInternal(logSummary: Boolean) {
        val wasActive = job?.isActive == true
        job?.cancel(); job = null
        if (!wasActive && !logSummary) return
        val durationSec = if (startedAtMs > 0) {
            (SystemClock.elapsedRealtime() - startedAtMs) / 1000
        } else 0L
        val summary = summarizePerf(
            label, engineLabel, buffer.snapshot(), durationSec, msPerBlock)
        if (logSummary && summary != null) AppState.addLog(summary.logLine())
        publish(active = false, summary = summary ?: _state.value.summary)
    }

    private fun publish(active: Boolean, summary: PerfSummary?) {
        _state.value = PerfUiState(
            active = active,
            label = label,
            engineLabel = engineLabel,
            samples = buffer.snapshot(),
            summary = summary,
            msPerBlock = msPerBlock,
            blocksPerMinute = blocksPerMinute,
            etaSec = etaSec,
        )
    }

    private fun pssMb(ctx: Context): Float = runCatching {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE)
            as ActivityManager
        val info = am.getProcessMemoryInfo(intArrayOf(Process.myPid()))
        val pssKb = info.firstOrNull()?.totalPss ?: 0
        if (pssKb > 0) pssKb / 1024f
        else Debug.getNativeHeapAllocatedSize() / (1024f * 1024f)
    }.getOrElse {
        Debug.getNativeHeapAllocatedSize() / (1024f * 1024f)
    }

    private fun thermalStatus(ctx: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .currentThermalStatus
        }.getOrNull()
    }

    private fun batteryPercent(ctx: Context): Int? = runCatching {
        val intent = ctx.registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level >= 0 && scale > 0) level * 100 / scale else null
    }.getOrNull()

    private fun batteryCurrentMa(ctx: Context): Int? = runCatching {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE)
            as BatteryManager
        val microAmp = bm.getIntProperty(
            BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (microAmp == Int.MIN_VALUE || microAmp == 0) null
        else microAmp / 1000
    }.getOrNull()

    /** Tempi cumulativi per core da /proc/stat; vuoti se non leggibile. */
    private fun readCoreStats(): List<LongArray> = runCatching {
        File("/proc/stat").readLines()
            .filter { it.startsWith("cpu") && it.length > 3 && it[3].isDigit() }
            .map { line ->
                line.split(Regex("\\s+")).drop(1)
                    .mapNotNull { it.toLongOrNull() }.toLongArray()
            }
            .filter { it.size >= 4 }
    }.getOrDefault(emptyList())

    private fun coreBusyPercents(
        before: List<LongArray>, after: List<LongArray>,
    ): List<Float> {
        if (before.isEmpty() || before.size != after.size) return emptyList()
        return before.indices.map { i ->
            val b = before[i]; val a = after[i]
            val totalDelta = a.sum() - b.sum()
            val idleDelta = (a[3] + a.getOrElse(4) { 0L }) -
                (b[3] + b.getOrElse(4) { 0L })
            if (totalDelta <= 0) 0f
            else ((totalDelta - idleDelta).toFloat() / totalDelta * 100f)
                .coerceIn(0f, 100f)
        }
    }
}
