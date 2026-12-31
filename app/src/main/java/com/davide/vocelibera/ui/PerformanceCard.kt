package com.davide.vocelibera.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.davide.vocelibera.perf.PerformanceMonitor
import com.davide.vocelibera.perf.fmt1
import com.davide.vocelibera.perf.thermalLabel
import kotlin.math.roundToInt

/**
 * Sezione Prestazioni a scomparsa (v2.2.0): header con tasto Apri/Chiudi
 * sempre visibile, stato persistito. Chiusa: riga compatta CPU/RAM/motore.
 * Aperta: grafico CPU+RAM ultimi ~90 s, core, termico, batteria, summary.
 * La GPU non viene inventata: Android non espone una % GPU affidabile
 * per processo alle app normali; si dichiara la delega NNAPI/NPU.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PerformanceCard() {
    val ctx = LocalContext.current
    val prefs = remember {
        ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE)
    }
    var expanded by remember {
        mutableStateOf(prefs.getBoolean("perf_expanded", false))
    }
    val perf by PerformanceMonitor.state.collectAsState()
    val latest = perf.latest
    val summary = perf.summary
    val cpuColor = MaterialTheme.colorScheme.primary
    val ramColor = MaterialTheme.colorScheme.tertiary

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Speed, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Prestazioni",
                        style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            perf.active ->
                                "CPU ${latest?.let { fmt1(it.cpuPercent) } ?: "—"}% · " +
                                    "RAM ${latest?.ramPssMb?.roundToInt() ?: "—"} MB · " +
                                    perf.engineLabel.ifBlank { "motore locale" }
                            summary != null ->
                                "Ultimo lavoro: CPU media " +
                                    "${fmt1(summary.cpuAvgPercent)}% · " +
                                    "RAM picco ${summary.ramPeakMb.roundToInt()} MB"
                            else ->
                                "Grafico CPU/RAM durante separazione e benchmark"
                        },
                        style = MaterialTheme.typography.bodySmall)
                }
                SuiteTextButton(onClick = {
                    expanded = !expanded
                    prefs.edit().putBoolean("perf_expanded", expanded).apply()
                }) {
                    SingleLineLabel(if (expanded) "Chiudi" else "Apri")
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess
                        else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded)
                            "Chiudi prestazioni" else "Apri prestazioni")
                }
            }

            if (expanded) {
                if (perf.samples.size < 2) {
                    Text(
                        "Avvia una separazione locale o il benchmark Boost: " +
                            "qui vedrai CPU e RAM dell'app in tempo reale " +
                            "(ultimi 90 secondi).",
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    // Legenda + valori correnti
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LegendDot(cpuColor,
                            "CPU app ${latest?.let { fmt1(it.cpuPercent) } ?: "—"}%" +
                                " (${latest?.let { fmt1(it.cpuCores) } ?: "—"}" +
                                "/${perf.cores} core)")
                        LegendDot(ramColor,
                            "RAM ${latest?.ramPssMb?.roundToInt() ?: "—"} MB" +
                                " (nativa ${latest?.nativeHeapMb?.roundToInt() ?: "—"} MB)")
                    }
                    PerfChart(
                        cpu = perf.samples.map { it.cpuPercent },
                        ram = perf.samples.map { it.ramPssMb },
                        cpuColor = cpuColor,
                        ramColor = ramColor,
                    )
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("-90 s", style = MaterialTheme.typography.labelSmall)
                        Text("CPU 0–100% di tutti i core · RAM scala automatica",
                            style = MaterialTheme.typography.labelSmall)
                        Text("ora", style = MaterialTheme.typography.labelSmall)
                    }
                }

                // Core del telefono (se /proc/stat leggibile)
                val corePercents = latest?.corePercents.orEmpty()
                if (corePercents.isNotEmpty()) {
                    Text("Core del telefono (intero sistema)",
                        style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        corePercents.forEachIndexed { i, pct ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier.width(18.dp).height(44.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(
                                            MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.BottomCenter,
                                ) {
                                    Box(
                                        Modifier.width(18.dp)
                                            .height((44 * pct / 100f).dp)
                                            .background(cpuColor))
                                }
                                Text("${i + 1}",
                                    style = MaterialTheme.typography.labelSmall)
                                Text("${pct.roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                // Dettagli motore / velocità / termico / batteria
                val nnapi = perf.engineLabel.contains("NNAPI", ignoreCase = true)
                Text(
                    buildString {
                        append("Motore: ")
                        append(perf.engineLabel.ifBlank { "locale (CPU tutti i core)" })
                        perf.msPerBlock?.let { append(" · $it ms/blocco") }
                        perf.blocksPerMinute?.let {
                            append(" · ${fmt1(it)} blocchi/min")
                        }
                        perf.etaSec?.takeIf { it > 0 }?.let {
                            append(" · restano circa ${it}s")
                        }
                        latest?.thermalStatus?.let {
                            append("\nTermico: ${thermalLabel(it)}")
                        }
                        latest?.batteryPercent?.let { append(" · batteria $it%") }
                        latest?.batteryCurrentMa?.let {
                            append(" · corrente $it mA")
                        }
                        append(
                            if (nnapi)
                                "\nGPU/NPU: delega NNAPI attiva per il modello " +
                                    "(Android non espone una % GPU affidabile " +
                                    "per app: non viene inventata)."
                            else
                                "\nGPU/NPU: modello su CPU/XNNPACK, GPU non usata " +
                                    "dal motore (solo interfaccia). Android non " +
                                    "espone una % GPU affidabile per app.")
                    },
                    style = MaterialTheme.typography.bodySmall)

                summary?.takeIf { !perf.active }?.let { s ->
                    Text(
                        "Riepilogo ${s.label}: CPU media ${fmt1(s.cpuAvgPercent)}% " +
                            "(picco ${fmt1(s.cpuPeakPercent)}%), RAM media " +
                            "${s.ramAvgMb.roundToInt()} MB (picco " +
                            "${s.ramPeakMb.roundToInt()} MB)" +
                            (s.msPerBlock?.let { ", $it ms/blocco" } ?: "") +
                            (s.thermalMax?.let {
                                ", termico max ${thermalLabel(it)}"
                            } ?: "") + ".",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PerfChart(
    cpu: List<Float>, ram: List<Float>, cpuColor: Color, ramColor: Color,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val bg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    val ramMax = (ram.maxOrNull() ?: 1f).coerceAtLeast(1f) * 1.15f
    Canvas(
        Modifier.fillMaxWidth().height(150.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, grid, RoundedCornerShape(14.dp))
            .padding(6.dp)
    ) {
        // Griglia orizzontale 0/25/50/75/100%
        for (i in 0..4) {
            val y = size.height * i / 4f
            drawLine(grid, Offset(0f, y), Offset(size.width, y),
                strokeWidth = 1f)
        }
        fun series(values: List<Float>, max: Float, color: Color) {
            if (values.size < 2) return
            val path = Path()
            values.forEachIndexed { i, v ->
                val x = size.width * i / (values.size - 1).coerceAtLeast(1)
                val y = size.height -
                    (v / max).coerceIn(0f, 1f) * size.height
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width = 3.5f, cap = StrokeCap.Round))
            val lastY = size.height -
                (values.last() / max).coerceIn(0f, 1f) * size.height
            drawCircle(color, radius = 5f, center = Offset(size.width, lastY))
        }
        series(ram, ramMax, ramColor)
        series(cpu, 100f, cpuColor)
    }
}
