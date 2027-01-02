package com.davide.vocelibera.ui

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.davide.vocelibera.AppState
import com.davide.vocelibera.Edition
import com.davide.vocelibera.MixerHub
import com.davide.vocelibera.EnginePrefs
import com.davide.vocelibera.audio.MdxEngine
import com.davide.vocelibera.perf.PerformanceMonitor
import kotlinx.coroutines.withContext
import com.davide.vocelibera.SeparationService
import com.davide.vocelibera.SongResult
import com.davide.vocelibera.WorkState
import com.davide.vocelibera.audio.AudioInfo
import com.davide.vocelibera.audio.ChoirLogic
import com.davide.vocelibera.audio.InstrumentModel
import com.davide.vocelibera.audio.InstrumentStems
import com.davide.vocelibera.PitchTempoPrefs
import com.davide.vocelibera.audio.MixerPlayer
import com.davide.vocelibera.audio.Models
import com.davide.vocelibera.audio.probeAudio
import com.davide.vocelibera.meta.FilenameMeta
import com.davide.vocelibera.meta.MetaReader
import com.davide.vocelibera.meta.MetaWithCover
import com.davide.vocelibera.meta.MusicMeta
import com.davide.vocelibera.meta.exportFileName
import com.davide.vocelibera.meta.metaFromJson
import com.davide.vocelibera.meta.metaToJson
import com.davide.vocelibera.remote.RemoteActiveState
import com.davide.vocelibera.remote.RemoteActiveStatus
import com.davide.vocelibera.remote.RemoteClient
import com.davide.vocelibera.remote.RemotePrefs
import com.davide.vocelibera.remote.RemoteServerConfig
import com.davide.vocelibera.remote.RemoteServerRole
import com.davide.vocelibera.remote.remoteSelectionNotice
import com.davide.vocelibera.remote.selectRemoteServer
import com.davide.vocelibera.remote.ServerUrlSafety
import com.davide.vocelibera.remote.classifyServerUrl
import com.davide.vocelibera.remote.isCleartextHttp
import com.davide.vocelibera.servermode.ServerModeState
import com.davide.vocelibera.servermode.decodeQrBitmap
import com.davide.vocelibera.servermode.parseQrPayload
import com.davide.vocelibera.ui.theme.AppPalette
import com.davide.vocelibera.ui.theme.BackgroundStyle
import com.davide.vocelibera.ui.theme.ThemeMode
import com.davide.vocelibera.ui.theme.VoceLiberaTheme
import com.davide.vocelibera.ui.theme.isDarkTheme
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * POST_NOTIFICATIONS (v2.0.1): chiesta al Play, solo se manca, così la
 * notifica da lettore musicale può comparire. Se negata la riproduzione
 * continua comunque (controlli da schermata di blocco/cuffie restano).
 */
internal fun needsNotifPermission(ctx: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(ctx,
            Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED


/** Avviso sicurezza collegamento server, live sul campo URL (suite). */
@Composable
internal fun ConnectionSafetyText(url: String) {
    val safety = classifyServerUrl(url) ?: return
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val green = if (dark) Color(0xFF81C784) else Color(0xFF1B7A43)
    val amber = if (dark) Color(0xFFFFCC80) else Color(0xFF9A5B00)
    val (text, color) = when (safety) {
        ServerUrlSafety.TAILSCALE ->
            "✓ Connessione protetta da Tailscale: il traffico è cifrato " +
                "nel tunnel anche se l'URL è HTTP." to green
        ServerUrlSafety.HTTPS -> "✓ Connessione HTTPS cifrata." to green
        ServerUrlSafety.LAN ->
            "⚠ HTTP in chiaro sulla rete di casa: va bene solo sulla tua " +
                "LAN fidata. Fuori casa usa l'indirizzo Tailscale (100.x) " +
                "o HTTPS; non aprire la porta sul router." to amber
        ServerUrlSafety.PUBLIC_HTTP ->
            "⛔ HTTP verso internet: token e file viaggerebbero in chiaro. " +
                "Non usarlo: passa a Tailscale (100.x) o HTTPS." to
                MaterialTheme.colorScheme.error
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

/**
 * Server remoto attivo (v2.3.0): sempre visibile in Separa e in
 * Motore/Server, con motore DirectML/CPU/Android e avviso failover.
 */
@Composable
internal fun RemoteActiveStatusText(
    status: RemoteActiveStatus?, probing: Boolean,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val amber = if (dark) Color(0xFFFFCC80) else Color(0xFF9A5B00)
    when {
        probing -> Text("Controllo server principale, poi riserva…",
            style = MaterialTheme.typography.bodySmall)
        status == null -> Text(
            "Server attivo: non ancora controllato. Premi Test " +
                "connessione in Motore/Server.",
            style = MaterialTheme.typography.bodySmall)
        else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(status.line(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = when {
                    !status.reachable -> MaterialTheme.colorScheme.error
                    status.role == RemoteServerRole.BACKUP -> amber
                    else -> MaterialTheme.colorScheme.onSurface
                })
            status.notice?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = if (it.startsWith("⚠️")) amber
                        else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------- Stile frosted / liquid glass della suite ----------

@Composable
internal fun GlassCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(28.dp),
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.suiteExpand(),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        content = { content() },
    )
}

/** Avanzamento ondulato Material 3 Expressive, come GuidedDebloat. */
@Composable
internal fun ExpressiveProgress(progress: Float, label: String?) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        0f, (2 * Math.PI).toFloat(),
        infiniteRepeatable(tween(1400), RepeatMode.Restart), label = "phase")
    val bounce by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "bounce")
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(12.dp))
            Canvas(Modifier.size(width = 64.dp, height = 24.dp)) {
                for (i in 0..2) {
                    val y = size.height / 2 - sin(bounce * Math.PI + i * 0.9).toFloat() * 7f
                    drawCircle(primary, radius = 7f, center = Offset(12f + i * 22f, y))
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val midY = size.height / 2
            drawLine(track, Offset(0f, midY), Offset(size.width, midY),
                strokeWidth = 10f, cap = StrokeCap.Round)
            val activeWidth = size.width * progress.coerceIn(0f, 1f)
            if (activeWidth > 4f) {
                val path = Path()
                var x = 0f
                while (x <= activeWidth) {
                    val y = midY + sin(x / 28f + phase) * 7f
                    if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                    x += 6f
                }
                drawPath(path, primary, style = Stroke(width = 10f, cap = StrokeCap.Round))
                drawCircle(primary, radius = 11f,
                    center = Offset(activeWidth, midY + sin(activeWidth / 28f + phase) * 7f))
            }
        }
        label?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

/**
 * Etichetta pulsante/chip sempre intera su una riga (v2.1.0, come
 * ServerButtonLabel): con carattere di sistema grande la dimensione
 * nominale si riduce in proporzione e il contenitore va a capo per
 * intero (FlowRow): mai parole spezzate o schiacciate in verticale.
 */
@Composable
internal fun SingleLineLabel(text: String) {
    val fontScale = LocalDensity.current.fontScale
    val nominalSp = 14f / fontScale.coerceIn(1f, 1.3f)
    Text(
        text,
        maxLines = 1,
        softWrap = false,
        fontSize = nominalSp.sp,
        lineHeight = (nominalSp * 1.25f).sp,
    )
}

/**
 * Schema A compatto (approvato Davide, terza app dopo CasaLibera
 * 2.1.5 e SuiteLibera 1.0.7): chip piccoli in una sola riga
 * scorribile in orizzontale. Etichette sempre intere (mai spezzate
 * ne' troncate): se a carattere grande non ci stanno, la riga scorre.
 */
@Composable
internal fun ChipScrollRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** Etichetta chip compatta Schema A: intera, una riga, 12sp nominali. */
@Composable
internal fun CompactChipLabel(text: String) {
    val fontScale = LocalDensity.current.fontScale
    val nominalSp = 12f / fontScale.coerceIn(1f, 1.3f)
    Text(text, maxLines = 1, softWrap = false,
        fontSize = nominalSp.sp, lineHeight = (nominalSp * 1.25f).sp)
}

/**
 * Schema B collassabile, dichiarato solo dove il contenuto domina
 * (mixer: export/condivisione/invii suite sotto transport, seek e
 * stem sempre visibili; lista ultime separazioni sotto il mixer):
 * chiuso di default, conteggio/titolo visibile, tutto raggiungibile
 * con "Mostra". Mai su azioni principali o moduli.
 */
@Composable
internal fun CollapsibleSection(
    title: String,
    initiallyExpanded: Boolean = false,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f))
            SuiteTextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Nascondi" else "Mostra",
                    maxLines = 1, softWrap = false)
            }
        }
        if (expanded) content()
    }
}

/**
 * Sezioni v2.7.0 (piano UI suite): "Cosa vuoi fare?" con una sezione
 * alla volta. Separa è la prima schermata (azione principale), poi
 * Mixer, Libreria, Strumenti (solo edizione personale) e
 * Motore/Server (modelli, remoto, questo telefono come server:
 * nessuna funzione rimossa nel riordino). La vecchia Home non esiste
 * più: stato in testa e ultime separazioni nel Mixer.
 */
internal fun voceSectionIds(personal: Boolean): List<String> =
    if (personal) listOf("separa", "mixer", "libreria", "strumenti", "motore")
    else listOf("separa", "mixer", "libreria", "motore")

internal fun normalizeVoceSection(section: String, personal: Boolean): String =
    if (section in voceSectionIds(personal)) section else "separa"

internal fun voceSectionHint(section: String): String = when (section) {
    "mixer" -> "Mixer: base, voce e stem sincronizzati, tono, tempo, " +
        "loop A-B ed export del brano scelto."
    "libreria" -> "Libreria: tutte le separazioni salvate, ricerca, " +
        "dettaglio, export e invio alle app della suite."
    "strumenti" -> "Strumenti (personale): sei stem batteria, basso, " +
        "altro, voce, chitarra e pianoforte; modello scaricato a parte."
    "motore" -> "Motore/Server: modelli, benchmark Boost, server " +
        "remoto con failover e questo telefono come server."
    else -> "Separa: scegli canzone, modello e motore locale o " +
        "remoto; il risultato si apre nel Mixer."
}

// ---------- Utilità ----------

private fun displayName(ctx: Context, uri: Uri): String {
    var name: String? = null
    runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
        }
    }
    return (name ?: uri.lastPathSegment ?: "Canzone")
        .substringBeforeLast('.').ifBlank { "Canzone" }
}

private fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

// ---------- Libreria separazioni v1.8.0 ----------
private fun normSearch(s: String): String =
    java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

private fun songGroupKey(item: SongResult): String {
    val artist = normSearch(item.meta.artist)
    val title = normSearch(item.meta.title.ifBlank { item.title })
    return if (artist.isNotBlank()) "$artist|$title" else title
}

private fun dirSizeBytes(dir: File): Long =
    dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

private fun fmtBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.0f kB".format(bytes / 1e3)
    else -> "$bytes B"
}

private fun fmtDate(ms: Long): String =
    java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.ITALY)
        .format(java.util.Date(ms))

private fun scanLibrary(ctx: Context): List<SongResult> {
    val root = File(ctx.filesDir, "separations")
    if (!root.exists()) return emptyList()
    var migrated = 0
    val out = root.listFiles()?.filter { it.isDirectory }?.mapNotNull { dir ->
        val base = File(dir, "base.wav"); val voce = File(dir, "voce.wav")
        if (!base.exists() || !voce.exists()) return@mapNotNull null
        val legacyTitle = runCatching { File(dir, "titolo.txt").readText() }.getOrNull()
            ?: dir.name.substringAfter('_')
        val model = runCatching { File(dir, "modello.txt").readText() }.getOrNull() ?: ""
        // Metadati v1.7.0: meta.json se c'è; separazioni vecchie senza
        // meta.json vengono migrate dal titolo (fallback Artista - Titolo)
        // senza toccare audio/modelli.
        val metaFile = File(dir, "meta.json")
        val meta = (if (metaFile.exists())
            runCatching { metaFromJson(metaFile.readText()) }.getOrNull()
            else null) ?: FilenameMeta.parse(legacyTitle).also {
            runCatching { metaFile.writeText(metaToJson(it)) }
                .onSuccess { migrated++ }
        }
        val title = meta.displayTitle().ifBlank { legacyTitle }
        // base.wav interno resta WAV semplice (header 44 byte): i tag
        // vengono scritti solo nelle copie di export/handoff.
        val frames = (base.length() - 44) / 4
        val lead = File(dir, ChoirLogic.Files.LEAD)
        val cori = File(dir, ChoirLogic.Files.CORI)
        SongResult(dir, title, meta, MetaReader.coverFileIn(dir),
            base, voce,
            lead.takeIf { it.exists() && cori.exists() },
            cori.takeIf { it.exists() && lead.exists() },
            frames * 1000 / 44100, model, 0,
            if (Edition.PERSONAL) InstrumentStems.filesIn(dir)
            else emptyMap())
    }?.sortedByDescending { it.dir.lastModified() } ?: emptyList()
    if (migrated > 0) AppState.addLog(
        "Libreria: metadati creati per $migrated separazioni esistenti (da titolo)")
    return out
}

/** Copertina piccola da file, o icona nota se manca. */
@Composable
private fun CoverThumb(coverFile: File?, sizeDp: Int = 52) {
    val bmp = remember(coverFile?.absolutePath, coverFile?.lastModified()) {
        coverFile?.takeIf { it.exists() }?.let {
            runCatching { BitmapFactory.decodeFile(it.absolutePath) }.getOrNull()
        }
    }
    Box(
        Modifier.size(sizeDp.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(bmp.asImageBitmap(), contentDescription = "Copertina",
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        } else {
            Icon(Icons.Filled.MusicNote, contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size((sizeDp / 2).dp))
        }
    }
}

/** Scheda metadati editabili (prima dell'export): salvataggio esplicito. */
@Composable
private fun MetaEditDialog(
    initial: MusicMeta,
    onDismiss: () -> Unit,
    onSave: (MusicMeta) -> Unit,
) {
    var title by remember { mutableStateOf(initial.title) }
    var artist by remember { mutableStateOf(initial.artist) }
    var album by remember { mutableStateOf(initial.album) }
    var year by remember { mutableStateOf(initial.year) }
    var track by remember { mutableStateOf(initial.track) }
    var genre by remember { mutableStateOf(initial.genre) }
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(32.dp),
        onDismissRequest = onDismiss,
        title = { Text("Metadati del brano") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Usati in libreria, nel nome file e nei tag degli " +
                    "export WAV (LIST INFO + id3 con copertina) e nei " +
                    "passaggi alle altre app della suite.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(title, { title = it },
                    label = { Text("Titolo") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(artist, { artist = it },
                    label = { Text("Artista") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(album, { album = it },
                    label = { Text("Album") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(year, { year = it },
                        label = { Text("Anno") }, singleLine = true,
                        modifier = Modifier.weight(1f))
                    OutlinedTextField(track, { track = it },
                        label = { Text("Traccia") }, singleLine = true,
                        modifier = Modifier.weight(1f))
                }
                OutlinedTextField(genre, { genre = it },
                    label = { Text("Genere") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            SuiteButton(onClick = {
                onSave(MusicMeta(title.trim(), artist.trim(), album.trim(),
                    year.trim(), track.trim(), genre.trim()))
            }) { Text("Salva metadati") }
        },
        dismissButton = {
            SuiteTextButton(onClick = onDismiss) { Text("Annulla") }
        },
    )
}

/** Salva i metadati modificati nella cartella separazione. */
private fun saveMeta(result: SongResult, meta: MusicMeta): SongResult {
    runCatching { File(result.dir, "meta.json").writeText(metaToJson(meta)) }
        .onFailure { AppState.addLog("Metadati non salvati: ${it.message}") }
    AppState.addLog("Metadati aggiornati: ${meta.displayTitle()} · ${meta.detailLine()}")
    return result.copy(meta = meta,
        title = meta.displayTitle().ifBlank { result.title })
}

/** Salva un file in Download/VoceLibera e ritorna un messaggio per l'utente. */
private fun saveToDownloads(ctx: Context, src: File, outName: String): String {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, outName)
                put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/VoceLibera")
            }
            val uri = ctx.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return "Salvataggio non riuscito."
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { it.copyTo(out) }
            }
            "Salvato in Download/VoceLibera/$outName"
        } else {
            val dir = File(ctx.getExternalFilesDir(null), "VoceLibera").apply { mkdirs() }
            src.copyTo(File(dir, outName), overwrite = true)
            "Salvato in ${dir.absolutePath}/$outName"
        }
    } catch (e: Exception) {
        "Errore salvataggio: ${e.message}"
    }
}

private fun shareFile(ctx: Context, file: File, title: String) {
    runCatching {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, title))
    }.onFailure {
        Toast.makeText(ctx, "Condivisione non riuscita: ${it.message}", Toast.LENGTH_LONG).show()
    }
}

/**
 * Invio diretto suite (v1.3): prepara il WAV in cache condivisa e lo manda
 * all'app di destinazione; se manca, chiama [onMissing] con il file pronto
 * per la condivisione normale di ripiego.
 */
private fun launchSuiteHandoff(
    ctx: Context,
    scope: CoroutineScope,
    src: File,
    title: String,
    targetPkg: String,
    targetName: String,
    meta: MusicMeta? = null,
    suffix: String = "",
    coverFile: File? = null,
    stemId: String? = null,
    stemLabel: String? = null,
    projectToken: String? = null,
    onMissing: (File, String) -> Unit,
) {
    scope.launch {
        val file = withContext(Dispatchers.IO) {
            if (meta != null) prepareTaggedHandoffFile(ctx, src, meta, suffix, coverFile)
            else prepareHandoffFile(ctx, src, title)
        }
        val sent = sendToSuiteApp(ctx, file, title, targetPkg, targetName,
            meta, coverFile, stemId, stemLabel, projectToken)
        if (!sent) onMissing(file, title)
    }
}


/** Ponte karaoke: prepara base+voce guida e le manda a VideoLibera. */
private fun launchKaraokeHandoff(
    ctx: Context,
    scope: CoroutineScope,
    result: SongResult,
    targetPkg: String = PKG_VIDEOLIBERA,
    targetName: String = "VideoLibera",
    onMissing: (File, String) -> Unit,
) {
    scope.launch {
        // Con i cori: a Video/Karaoke va base+cori come base (canti tu
        // la principale sopra le armonie) e voce principale come guida.
        val baseSrc = if (result.hasChoirs) withContext(Dispatchers.IO) {
            exportMixWav(result, 1f, 0f, 0f, 1f)
        } else result.baseWav
        val base = withContext(Dispatchers.IO) {
            prepareTaggedHandoffFile(ctx, baseSrc, result.meta,
                if (result.hasChoirs) "base+cori" else "base",
                result.coverFile)
        }
        val guide = withContext(Dispatchers.IO) {
            prepareTaggedHandoffFile(
                ctx, result.leadWav ?: result.voceWav, result.meta,
                if (result.hasChoirs) "voce principale" else "voce guida",
                result.coverFile)
        }
        // Titolo/artista dai metadati; fallback separazione "Artista - Brano"
        // per le separazioni vecchie senza meta completi.
        val parts = result.title.split(" - ", limit = 2)
        val artist = result.meta.artist.ifBlank {
            if (parts.size == 2) parts[0].trim() else "" }
        val track = result.meta.title.ifBlank {
            if (parts.size == 2) parts[1].trim() else result.title }
        val sent = sendKaraokeToVideoLibera(ctx, base, guide, track, artist,
            result.durationMs, targetPkg, targetName,
            result.meta, result.coverFile)
        if (!sent) onMissing(base, "${result.title} - base")
    }
}

/**
 * Esporta il mix corrente in WAV: base/voce completa e, nei progetti
 * "Mantieni i cori", voce principale/cori con i guadagni del mixer.
 * Pre-scan picco e normalizzazione sicura a -1 dBFS se serve: mai
 * clipping duro silenzioso, rapporti tra stem invariati.
 */
private fun exportMixWav(
    result: SongResult, gainBase: Float, gainVoce: Float,
    gainLead: Float = 0f, gainCori: Float = 0f,
): File {
    val out = File(result.dir, "mix_karaoke.wav")
    val frames = (result.baseWav.length() - 44) / 4
    val tracks = mutableListOf(result.baseWav to gainBase, result.voceWav to gainVoce)
    result.leadWav?.let { tracks += it to gainLead }
    result.coriWav?.let { tracks += it to gainCori }
    val active = tracks.filter { it.second != 0f }
        .ifEmpty { listOf(result.baseWav to 0f) }
    fun readBlock(raf: RandomAccessFile, pos: Long, count: Int): ShortArray {
        val bytes = ByteArray(count * 4)
        raf.seek(44 + pos * 4)
        var got = 0
        while (got < count * 4) {
            val r = raf.read(bytes, got, count * 4 - got)
            if (r < 0) break
            got += r
        }
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(count * 2) { sb.get(it) }
    }
    var peak = 0f
    val rafs = active.map { RandomAccessFile(it.first, "r") }
    try {
        var pos = 0L
        while (pos < frames) {
            val count = min(8192L, frames - pos).toInt()
            val blocks = rafs.map { readBlock(it, pos, count) }
            for (i in 0 until count * 2) {
                var v = 0f
                for (k in blocks.indices) v += blocks[k][i] * active[k].second
                val a = kotlin.math.abs(v)
                if (a > peak) peak = a
            }
            pos += count
        }
        val safeScale = if (peak > 32767f * 0.891f) (32767f * 0.891f) / peak else 1f
        if (safeScale < 1f) AppState.addLog(
            "Export mix: guadagno di sicurezza %.2f dB anti-clipping"
                .format(ChoirLogic.gainDb(safeScale)))
        out.outputStream().buffered().use { os ->
            val dataBytes = frames * 4
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt())
                put("WAVE".toByteArray()); put("fmt ".toByteArray())
                putInt(16); putShort(1); putShort(2)
                putInt(44100); putInt(44100 * 4); putShort(4); putShort(16)
                put("data".toByteArray()); putInt(dataBytes.toInt())
            }
            os.write(header.array())
            var pos2 = 0L
            val outBuf = ByteBuffer.allocate(8192 * 4).order(ByteOrder.LITTLE_ENDIAN)
            while (pos2 < frames) {
                val count = min(8192L, frames - pos2).toInt()
                val blocks = rafs.map { readBlock(it, pos2, count) }
                outBuf.clear()
                for (i in 0 until count * 2) {
                    var v = 0f
                    for (k in blocks.indices) v += blocks[k][i] * active[k].second
                    outBuf.putShort((v * safeScale).roundToInt()
                        .coerceIn(-32768, 32767).toShort())
                }
                os.write(outBuf.array(), 0, outBuf.position())
                pos2 += count
            }
        }
    } finally {
        rafs.forEach { runCatching { it.close() } }
    }
    return out
}

/** Export mix Strumenti con gain/mute/solo correnti, anti-clipping. */
private fun exportInstrumentMixWav(
    result: SongResult, gains: Map<String, Float>,
    muted: Set<String>, solo: Set<String>,
): File {
    val out = File(result.dir, "mix_strumenti.wav")
    val frames = (result.baseWav.length() - 44) / 4
    val tracks = InstrumentStems.ALL.mapNotNull { stem ->
        val file = result.instrumentStems[stem.id] ?: return@mapNotNull null
        val gain = InstrumentStems.effectiveGain(stem.id, gains, muted, solo)
        if (gain == 0f) null else file to gain
    }.ifEmpty { listOf(result.baseWav to 0f) }
    fun readBlock(raf: RandomAccessFile, pos: Long, count: Int): ShortArray {
        val bytes = ByteArray(count * 4)
        raf.seek(44 + pos * 4)
        var got = 0
        while (got < count * 4) {
            val r = raf.read(bytes, got, count * 4 - got)
            if (r < 0) break
            got += r
        }
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer()
        return ShortArray(count * 2) { sb.get(it) }
    }
    val rafs = tracks.map { RandomAccessFile(it.first, "r") }
    try {
        var peak = 0f
        var pos = 0L
        while (pos < frames) {
            val count = min(8192L, frames - pos).toInt()
            val blocks = rafs.map { readBlock(it, pos, count) }
            for (i in 0 until count * 2) {
                var v = 0f
                for (k in blocks.indices) v += blocks[k][i] * tracks[k].second
                peak = maxOf(peak, kotlin.math.abs(v))
            }
            pos += count
        }
        val safe = if (peak > 32767f * 0.891f)
            (32767f * 0.891f) / peak else 1f
        if (safe < 1f) AppState.addLog(
            "Export mix Strumenti: sicurezza %.2f dB"
                .format(ChoirLogic.gainDb(safe)))
        out.outputStream().buffered().use { os ->
            val dataBytes = frames * 4
            os.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt())
                    put("WAVE".toByteArray()); put("fmt ".toByteArray())
                    putInt(16); putShort(1); putShort(2)
                    putInt(44100); putInt(44100 * 4); putShort(4); putShort(16)
                    put("data".toByteArray()); putInt(dataBytes.toInt())
                }.array())
            pos = 0L
            val buf = ByteBuffer.allocate(8192 * 4)
                .order(ByteOrder.LITTLE_ENDIAN)
            while (pos < frames) {
                val count = min(8192L, frames - pos).toInt()
                val blocks = rafs.map { readBlock(it, pos, count) }
                buf.clear()
                for (i in 0 until count * 2) {
                    var v = 0f
                    for (k in blocks.indices)
                        v += blocks[k][i] * tracks[k].second
                    buf.putShort((v * safe).roundToInt()
                        .coerceIn(-32768, 32767).toShort())
                }
                os.write(buf.array(), 0, buf.position())
                pos += count
            }
        }
    } finally {
        rafs.forEach { runCatching { it.close() } }
    }
    return out
}

// ---------- Schermata principale ----------


/**
 * Shell suite v1.2: Aspetto fuori dalla schermata principale, ingranaggio
 * quadrato flottante identico a TrascriviLibera v1.5 / All the Way Transfer
 * v1.8, back coerente. Il contenuto (separazione, mixer, libreria) è
 * invariato: qui si gestiscono solo tema, sfondo e navigazione.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VoceLiberaApp(incomingUri: Uri?) {
    val ctx = LocalContext.current
    val appearancePrefs = remember { ctx.getSharedPreferences("appearance", Context.MODE_PRIVATE) }
    // Migrazione senza reset: VoceLibera pre-suite non aveva preferenze
    // Aspetto (tema dinamico + vetro di default); se chiavi vecchie esistono
    // in "vocelibera" (palette/glass/animated_bg) vengono onorate.
    val legacyPrefs = remember { ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE) }
    var palette by remember {
        mutableStateOf(runCatching {
            AppPalette.valueOf(
                appearancePrefs.getString("palette", null)
                    ?: legacyPrefs.getString("palette", AppPalette.DYNAMIC.name)
                    ?: AppPalette.DYNAMIC.name)
        }.getOrDefault(AppPalette.DYNAMIC))
    }
    var background by remember {
        mutableStateOf(runCatching {
            appearancePrefs.getString("background_style", null)?.let { BackgroundStyle.valueOf(it) }
                ?: if (appearancePrefs.getBoolean("glass",
                        legacyPrefs.getBoolean("glass", true))) BackgroundStyle.CERCHI
                else BackgroundStyle.MINIMALE
        }.getOrDefault(BackgroundStyle.CERCHI))
    }
    var themeMode by remember {
        mutableStateOf(runCatching {
            ThemeMode.valueOf(appearancePrefs.getString("theme_mode", ThemeMode.SISTEMA.name)
                ?: ThemeMode.SISTEMA.name)
        }.getOrDefault(ThemeMode.SISTEMA))
    }
    var glassIntensity by remember {
        mutableStateOf(appearancePrefs.getFloat("glass_intensity", 0.85f))
    }
    var animatedBackground by remember {
        mutableStateOf(appearancePrefs.getBoolean("animated_bg",
            legacyPrefs.getBoolean("animated_bg", true)))
    }
    // SuiteMotion: Fluido predefinito, scelta in Aspetto (chiavi
    // motion_enabled/motion_style nelle prefs "appearance").
    var motionEnabled by remember { mutableStateOf(SuiteMotionPrefs.isEnabled(ctx)) }
    var motionStyle by remember { mutableStateOf(SuiteMotionPrefs.style(ctx)) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showQuickPanel by remember { mutableStateOf(false) }
    var quickHintSeen by remember {
        mutableStateOf(appearancePrefs.getBoolean(QuickPanelLogic.HINT_KEY, false)) }
    fun dismissQuickHint() {
        quickHintSeen = true
        appearancePrefs.edit().putBoolean(QuickPanelLogic.HINT_KEY, true).apply()
    }
    var showExit by remember { mutableStateOf(false) }
    val work by AppState.work.collectAsState()
    val downloadProgress by Models.downloadProgress.collectAsState()
    val benchRunning by AppState.benchRunning.collectAsState()
    val playerPlaying by MixerHub.player.isPlaying.collectAsState()
    val separating = work is WorkState.Running
    val downloading = downloadProgress.isNotEmpty()
    val critical = separating || downloading || benchRunning
    val criticalWhat = when {
        separating -> "Separazione in corso"
        downloading -> "Download del modello in corso"
        else -> "Benchmark del motore in corso"
    }

    VoceLiberaTheme(background = background, themeMode = themeMode,
        palette = palette, glassIntensity = glassIntensity) {
        val dark = isDarkTheme(themeMode)
        val view = LocalView.current
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
        }
        // Back coerente suite: Aspetto -> principale; principale -> conferma
        // uscita, con avviso se separazione/download/benchmark in corso.
        BackHandler {
            when {
                // Indietro chiude solo il pannello rapido, sezione intatta.
                showQuickPanel -> showQuickPanel = false
                showExit -> { AppState.addLog("Back: chiudo conferma uscita"); showExit = false }
                showAppearance -> {
                    AppState.addLog("Back: Aspetto -> principale")
                    showAppearance = false
                }
                else -> {
                    AppState.addLog("Back: da principale chiedo conferma uscita (critico=$critical)")
                    showExit = true
                }
            }
        }
        if (showExit) {
            AlertDialog(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(32.dp),
                onDismissRequest = { showExit = false },
                title = { Text("Uscire da VoceLibera?") },
                text = {
                    Text(if (critical)
                        "$criticalWhat: uscire lo interrompe. " +
                            "Modelli scaricati e separazioni già fatte restano sul telefono."
                    else "Vuoi chiudere l'app?")
                },
                confirmButton = {
                    SuiteTextButton(onClick = {
                        AppState.addLog("Back: uscita confermata (critico=$critical)")
                        showExit = false
                        if (separating) SeparationService.cancel(ctx)
                        if (downloading) Models.downloadCancelled = true
                        (ctx as? Activity)?.finish()
                    }) { Text("Esci") }
                },
                dismissButton = {
                    SuiteTextButton(onClick = {
                        AppState.addLog("Back: uscita annullata"); showExit = false
                    }) { Text("Annulla") }
                },
            )
        }
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            LocalSuiteMotionEnabled provides
                (motionEnabled && rememberSystemAnimationsEnabled()),
            LocalSuiteMotionStyle provides motionStyle,
        ) {
        SuiteMotionWarmUp()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < 480.dp || maxWidth < 340.dp
            // Sfondo suite dietro, mai intercetta i tocchi; animazione in
            // pausa durante separazione/download/benchmark e in compatto,
            // per non rubare CPU/GPU al motore.
            AppBackground(background, dark,
                animate = animatedBackground && motionEnabled && !critical && !playerPlaying && !compact)
            SuiteScreenTransition(screenKey = if (showAppearance) 99 else 0) {
            if (showAppearance) {
                AppearanceScreen(
                    background = background,
                    onBackground = {
                        background = it
                        appearancePrefs.edit().putString("background_style", it.name)
                            .putBoolean("glass", it != BackgroundStyle.MINIMALE).apply()
                    },
                    themeMode = themeMode,
                    onThemeMode = {
                        themeMode = it
                        appearancePrefs.edit().putString("theme_mode", it.name).apply()
                    },
                    palette = palette,
                    onPalette = {
                        palette = it
                        appearancePrefs.edit().putString("palette", it.name).apply()
                    },
                    animated = animatedBackground,
                    onAnimated = {
                        animatedBackground = it
                        appearancePrefs.edit().putBoolean("animated_bg", it).apply()
                    },
                    motionEnabled = motionEnabled,
                    onMotionEnabled = {
                        motionEnabled = it
                        SuiteMotionPrefs.setEnabled(ctx, it)
                    },
                    motionStyle = motionStyle,
                    onMotionStyle = {
                        motionStyle = it
                        SuiteMotionPrefs.setStyle(ctx, it)
                    },
                    glassIntensity = glassIntensity,
                    onGlassIntensity = {
                        glassIntensity = it
                        appearancePrefs.edit().putFloat("glass_intensity", it).apply()
                    },
                    onBack = {
                        AppState.addLog("Back: Aspetto chiuso con Indietro -> principale")
                        showAppearance = false
                    },
                    onMessage = { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() },
                )
            } else {
                VoceLiberaContent(incomingUri)
            }
            }
            // Ingranaggio flottante Aspetto (specifica definitiva suite):
            // QUADRATO 64dp angoli 22dp, ombra 14dp, margini 18dp/24dp +
            // insets, frosted tinta accento Monet opacità 90%, bordo accento.
            // Overlay sopra il contenuto a piena altezza: nessuna zona morta
            // inferiore, il contenuto scorre dietro/intorno al pulsante.
            if (!compact && !showAppearance) {
                val scheme = MaterialTheme.colorScheme
                val accent = if (palette == AppPalette.DYNAMIC) scheme.primary else palette.seed
                val gearSurface = lerp(accent, scheme.surfaceContainerHighest, 0.22f)
                    .copy(alpha = 0.90f)
                val gearInteraction = remember {
                    androidx.compose.foundation.interaction.MutableInteractionSource()
                }
                Surface(
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding(WindowInsets.systemBars.asPaddingValues())
                        .padding(end = 18.dp, bottom = 24.dp)
                        .size(64.dp)
                        .suitePressScale(gearInteraction, small = true)
                        .clip(RoundedCornerShape(22.dp))
                        .combinedClickable(
                            interactionSource = gearInteraction,
                            indication = androidx.compose.material3.ripple(),
                            onClick = {
                                showAppearance = true
                                AppState.addLog("Aspetto: aperto da ingranaggio")
                            },
                            onLongClick = {
                                dismissQuickHint()
                                showQuickPanel = true
                                AppState.addLog("Pannello rapido: aperto da ingranaggio")
                            },
                            onLongClickLabel = "Apri pannello rapido",
                        ),
                    shape = RoundedCornerShape(22.dp),
                    color = gearSurface,
                    contentColor = if (gearSurface.luminance() > 0.45f)
                        Color(0xFF10131D) else Color.White,
                    shadowElevation = 14.dp,
                    tonalElevation = 6.dp,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Settings,
                            contentDescription = "Impostazioni aspetto",
                            modifier = Modifier.size(30.dp))
                    }
                }
                if (!showQuickPanel &&
                    QuickPanelLogic.shouldShowHint(quickHintSeen)) {
                    Row(
                        Modifier.align(Alignment.BottomEnd)
                            .padding(WindowInsets.systemBars.asPaddingValues())
                            .padding(end = 18.dp, bottom = 96.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme
                                    .surfaceContainerHigh.copy(alpha = 0.95f))
                                .padding(start = 12.dp, end = 4.dp,
                                    top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Tieni premuto: pannello rapido",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, softWrap = false)
                            SuiteIconButton(onClick = { dismissQuickHint() }) {
                                Icon(Icons.Filled.Close,
                                    contentDescription = "Chiudi suggerimento",
                                    modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            // Pannello rapido sopra la sezione corrente: cambi immediati,
            // separazione/libreria/modelli intatti.
            QuickPanelSheet(
                visible = showQuickPanel && !showAppearance && !compact,
                themeMode = themeMode,
                onThemeMode = {
                    themeMode = it
                    appearancePrefs.edit().putString("theme_mode", it.name).apply()
                },
                motionEnabled = motionEnabled,
                onMotionEnabled = {
                    motionEnabled = it
                    SuiteMotionPrefs.setEnabled(ctx, it)
                },
                motionStyle = motionStyle,
                onMotionStyle = {
                    motionStyle = it
                    SuiteMotionPrefs.setStyle(ctx, it)
                },
                background = background,
                onBackground = {
                    background = it
                    appearancePrefs.edit().putString("background_style", it.name)
                        .putBoolean("glass", it != BackgroundStyle.MINIMALE).apply()
                },
                onOpenAppearance = {
                    showQuickPanel = false
                    showAppearance = true
                },
                onDismiss = { showQuickPanel = false },
            )
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoceLiberaContent(incomingUri: Uri?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val work by AppState.work.collectAsState()
    val logLines by AppState.log.collectAsState()
    val downloadProgress by Models.downloadProgress.collectAsState()

    var selectedModel by remember { mutableStateOf(Models.RAPIDO) }
    // "Mantieni i cori" sperimentale: spento di default, scelta ricordata
    // solo nella sessione/schermata (rememberSaveable), mai imposto.
    var keepChoirs by rememberSaveable { mutableStateOf(false) }
    var instruments by rememberSaveable { mutableStateOf(false) }
    var modelTick by remember { mutableStateOf(0) } // per rileggere stato download
    var benchRunning by remember { mutableStateOf(false) }
    LaunchedEffect(benchRunning) { AppState.benchRunning.value = benchRunning }
    var benchTick by remember { mutableStateOf(0) }
    var songUri by remember { mutableStateOf<Uri?>(null) }
    var songInfo by remember { mutableStateOf<AudioInfo?>(null) }
    var songMeta by remember { mutableStateOf<MetaWithCover?>(null) }
    var metaEditTarget by remember { mutableStateOf<SongResult?>(null) }
    // Brano nel mixer dal singleton: rientrando in UI ritrovi quello
    // in riproduzione/pausa in background (v2.0.1).
    var result by remember { mutableStateOf(MixerHub.result) }
    var library by remember { mutableStateOf(scanLibrary(ctx)) }
    var showLog by remember { mutableStateOf(false) }
    // Proposta suite a fine separazione: mostrata una volta per separazione
    // appena completata, chiudibile, mai riproposta a ogni apertura o quando
    // si riapre una separazione dalla libreria.
    var proposalDir by rememberSaveable { mutableStateOf<String?>(null) }
    var proposalDismissed by rememberSaveable { mutableStateOf(false) }
    var missingAppDialog by remember { mutableStateOf<Triple<File, String, String>?>(null) }
    var libraryHandoff by remember { mutableStateOf<SongResult?>(null) }
    var libraryQuery by rememberSaveable { mutableStateOf("") }
    var librarySort by rememberSaveable {
        mutableStateOf(ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE)
            .getString("library_sort", "recenti") ?: "recenti")
    }
    var expandedGroups by remember { mutableStateOf<Set<String>>(emptySet()) }
    var libraryDetail by remember { mutableStateOf<SongResult?>(null) }
    var libraryDelete by remember { mutableStateOf<SongResult?>(null) }
    // Motore remoto opzionale (v1.9.0): Locale è il default, Remoto solo
    // su scelta esplicita + consenso privacy a ogni invio.
    var remoteMode by remember { mutableStateOf(RemotePrefs.isRemote(ctx)) }
    var remoteUrl by remember { mutableStateOf(RemotePrefs.url(ctx)) }
    var remoteToken by remember { mutableStateOf(RemotePrefs.token(ctx)) }
    // Riserva failover (v2.3.0): Sony al TV, URL/token propri.
    var backupUrl by remember { mutableStateOf(RemotePrefs.backupUrl(ctx)) }
    var backupToken by remember { mutableStateOf(RemotePrefs.backupToken(ctx)) }
    var remoteTest by remember { mutableStateOf<String?>(null) }
    var remoteTesting by remember { mutableStateOf(false) }
    val remoteActive by RemoteActiveState.status.collectAsState()
    LaunchedEffect(Unit) {
        if (RemoteActiveState.status.value == null) {
            RemoteActiveState.status.value = RemotePrefs.lastActive(ctx)
        }
    }
    var showRemoteConsent by remember { mutableStateOf(false) }
    // Player singleton dell'hub: sopravvive all'uscita dalla UI, la
    // riproduzione continua nel PlaybackService (v2.0.1). Niente
    // stop onDispose.
    val player = MixerHub.player

    // Sezione corrente (v2.7.0): Separa all'avvio (azione principale,
    // niente Home), ricordata a rotazione/mezza schermata. Tutto lo
    // stato (canzone, modello, motore, campi URL/token, ricerca
    // libreria, mixer singleton) vive qui sopra le sezioni: cambiarla
    // non perde niente e non ferma separazione, download, server o
    // riproduzione. Una sezione salvata vecchia ("home") o Strumenti
    // in edizione pubblica ricade in Separa.
    var section by rememberSaveable { mutableStateOf("separa") }
    val sectionScroll = rememberScrollState()
    LaunchedEffect(section) {
        val normalized = normalizeVoceSection(section, Edition.PERSONAL)
        if (normalized != section) section = normalized
        else sectionScroll.scrollTo(0)
    }
    val serverRunning by ServerModeState.running.collectAsState()
    val serverStatus by ServerModeState.status.collectAsState()
    val playerPlaying by player.isPlaying.collectAsState()
    // Back coerente: da una sezione si torna in Separa (principale);
    // in Separa decide la shell (conferma uscita). In Aspetto il
    // contenuto non è composto.
    BackHandler(enabled = section != "separa") {
        AppState.addLog("Back: sezione $section -> Separa")
        section = "separa"
    }

    fun pickSong(uri: Uri) {
        songUri = uri
        val title = displayName(ctx, uri)
        scope.launch {
            val info = withContext(Dispatchers.IO) {
                runCatching { probeAudio(ctx, uri, title) }.getOrNull()
            }
            songInfo = info ?: AudioInfo(title, 0, 44100, 2)
            // Metadati sorgente (tag o nome file) mostrati prima di separare.
            val meta = withContext(Dispatchers.IO) {
                MetaReader.readFromUri(ctx, uri, title)
            }
            songMeta = meta
            AppState.addLog("Canzone scelta: $title · metadati (${meta.source}): " +
                meta.meta.displayTitle() +
                (meta.meta.detailLine().takeIf { it.isNotBlank() }
                    ?.let { " · $it" } ?: "") +
                if (meta.cover != null) " · copertina sì" else "")
        }
    }

    LaunchedEffect(incomingUri) {
        if (incomingUri != null) {
            section = "separa"
            pickSong(incomingUri)
        }
    }
    LaunchedEffect(work) {
        val w = work
        if (w is WorkState.Done) {
            library = scanLibrary(ctx)
            // Solo la prima volta per separazione: rientrando in UI con
            // un altro brano in riproduzione non lo fermiamo ricaricando
            // questo (v2.0.1).
            if (MixerHub.consumeAutoResult(w.result)) {
                result = w.result
                MixerHub.load(w.result)
            }
            if (proposalDir != w.result.dir.absolutePath) {
                proposalDir = w.result.dir.absolutePath
                proposalDismissed = false
                AppState.addLog("Suite: propongo AudioLibera per \"${w.result.title}\"")
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            pickSong(uri)
        }
    }
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }

    // QR di configurazione server (v2.0.0): scansione con la fotocamera
    // di sistema o import da immagine (screenshot/foto del QR).
    // A quale server applicare il prossimo QR scansionato/importato.
    var qrTarget by remember { mutableStateOf(RemoteServerRole.PRIMARY) }
    fun applyServerQr(text: String?) {
        val parsed = text?.let { parseQrPayload(it) }
        if (parsed == null) {
            Toast.makeText(ctx,
                "QR non riconosciuto: inquadra il QR del server VoceLibera",
                Toast.LENGTH_LONG).show()
            AppState.addLog("QR server non riconosciuto")
            return
        }
        when (qrTarget) {
            RemoteServerRole.PRIMARY -> {
                remoteUrl = parsed.first
                remoteToken = parsed.second
                RemotePrefs.save(ctx, parsed.first, parsed.second)
            }
            RemoteServerRole.BACKUP -> {
                backupUrl = parsed.first
                backupToken = parsed.second
                RemotePrefs.saveBackup(ctx, parsed.first, parsed.second)
            }
        }
        remoteTest = null
        AppState.addLog("Configurazione server ${qrTarget.label} da QR: " +
            parsed.first)
        Toast.makeText(ctx,
            "Server ${qrTarget.label.lowercase()} configurato da QR: " +
                "premi Test connessione",
            Toast.LENGTH_LONG).show()
    }
    fun remoteConfigs(): List<RemoteServerConfig> = listOf(
        RemoteServerConfig(RemoteServerRole.PRIMARY, remoteUrl, remoteToken),
        RemoteServerConfig(RemoteServerRole.BACKUP, backupUrl, backupToken),
    )
    /**
     * Controllo failover (v2.3.0): prova breve del principale, poi
     * della riserva; aggiorna server attivo, avviso e registro.
     * Usato dal Test connessione e all'ingresso in Separa/Motore.
     */
    fun probeRemoteServers(fromTest: Boolean) {
        if (remoteTesting) return
        val configs = remoteConfigs()
        if (configs.none { it.configured }) {
            if (fromTest) {
                remoteTest = "⚠️ Imposta URL e token di almeno un server."
            }
            return
        }
        if (fromTest) {
            RemotePrefs.save(ctx, remoteUrl, remoteToken)
            RemotePrefs.saveBackup(ctx, backupUrl, backupToken)
            remoteTest = "Provo il principale, poi la riserva…"
        }
        remoteTesting = true
        scope.launch {
            val selection = withContext(Dispatchers.IO) {
                selectRemoteServer(configs) { config ->
                    RemoteClient(config.normalizedUrl!!, config.token).probe()
                }
            }
            val notice = remoteSelectionNotice(
                selection, RemotePrefs.lastActive(ctx)?.role,
                modelId = selectedModel.id)
            RemoteActiveState.publish(ctx, selection, notice)
            remoteTesting = false
            AppState.addLog("Failover: $notice")
            if (fromTest) {
                val cap = selection.selected?.capabilities
                remoteTest = notice + (cap?.let { "\n" + it.summary() } ?: "")
            }
        }
    }
    // Entrando in Separa, Strumenti o Motore/Server in modalità
    // Remoto, ricontrolla chi è attivo (così il ritorno al principale
    // si vede subito).
    LaunchedEffect(section, remoteMode) {
        if (remoteMode && section in listOf("separa", "strumenti", "motore")) {
            probeRemoteServers(fromTest = false)
        }
    }
    var qrPhotoFile by remember { mutableStateOf<File?>(null) }
    val qrCamera = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()) { ok ->
        val f = qrPhotoFile
        if (ok && f != null && f.exists()) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        decodeQrBitmap(BitmapFactory.decodeFile(f.absolutePath))
                    }.getOrNull()
                }
                runCatching { f.delete() }
                applyServerQr(text)
            }
        }
    }
    val qrImport = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use { input ->
                            decodeQrBitmap(BitmapFactory.decodeStream(input))
                        }
                    }.getOrNull()
                }
                applyServerQr(text)
            }
        }
    }
    fun launchQrCamera() {
        val f = File(ctx.cacheDir, "qr-scan.jpg")
        qrPhotoFile = f
        val uri = FileProvider.getUriForFile(
            ctx, ctx.packageName + ".fileprovider", f)
        runCatching { qrCamera.launch(uri) }.onFailure {
            Toast.makeText(ctx,
                "Fotocamera non disponibile: importa la foto del QR",
                Toast.LENGTH_LONG).show()
        }
    }
    // Sezioni v2.7.0 + UI ibrida v2.8.0: testa fissa compatta,
    // contenuto scorrevole a piena altezza sotto di lei
    // fino al bordo inferiore. Nessuna zona morta in basso: insets e
    // 108dp trasparenti di fine scroll sono padding INTERNO al
    // contenuto, così l'ultimo elemento si legge sopra il gear ma
    // tutto scorre visibile dietro/intorno a lui.
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    Column(Modifier.fillMaxSize()) {
        // Schema A compatto (approvato Davide): header ridotto,
        // stato in UNA riga scorribile, chip di sezione piccoli in
        // riga orizzontale scorribile, contenuto/mixer subito sotto
        // a piena altezza. Insets: top dalla status bar/cutout qui,
        // bottom navbar come padding interno allo scroll sotto
        // (ultimo elemento sopra navbar e ingranaggio).
        Column(
            Modifier.fillMaxWidth().padding(PaddingValues(
                start = 12.dp, end = 12.dp,
                top = insets.calculateTopPadding() + 6.dp, bottom = 6.dp)),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("VoceLibera",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1, softWrap = false)
                    // Testo intero su una riga scorribile: mai
                    // troncato ne' spezzato a meta' parola.
                    Text(
                        if (Edition.PERSONAL)
                            "PERSONALE · Strumenti attivo · OTA pubblico " +
                                "disattivato per non perdere Strumenti"
                        else "Voce e base separate sul telefono · offline · senza account",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (Edition.PERSONAL)
                            FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1, softWrap = false,
                        modifier = Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState()))
                }
            }
            // Stato in una sola riga scorribile (Schema A): lavoro,
            // download/benchmark, motore/modello, server remoto
            // attivo con avviso, libreria, server di questo telefono.
            // In Separa/Motore resta anche la forma estesa colorata.
            val headerModelReady = remember(modelTick, selectedModel) {
                Models.isDownloaded(ctx, selectedModel)
            }
            val statusParts = buildList {
                when (val w = work) {
                    is WorkState.Running -> add(
                        "Separazione in corso · " +
                            "${(w.progress.coerceIn(0f, 1f) * 100).toInt()}%" +
                            (w.label?.let { " · $it" } ?: ""))
                    is WorkState.Error -> add(
                        "Ultima separazione non riuscita: ${w.message}")
                    else -> add(
                        result?.let {
                            "Nel mixer: \"${it.title}\" · " +
                                if (playerPlaying) "in riproduzione"
                                else "in pausa o fermo"
                        } ?: "Nessuna separazione nel mixer")
                }
                if (downloadProgress.isNotEmpty())
                    add("Download di un modello in corso…")
                if (benchRunning)
                    add("Benchmark del motore (Boost) in corso…")
                add("Motore: " + if (remoteMode)
                    "Remoto con failover, consenso a ogni invio"
                else "Locale offline")
                add("modello ${selectedModel.label} " +
                    if (headerModelReady) "pronto"
                    else "da scaricare in Motore/Server")
                if (Edition.PERSONAL && instruments)
                    add("Strumenti attivo (6 stem)")
                if (remoteMode) {
                    if (remoteTesting)
                        add("Controllo server principale, poi riserva…")
                    else remoteActive?.let { active ->
                        add(active.line())
                        active.notice?.let { add(it) }
                    } ?: add("Server attivo: non ancora controllato")
                }
                add("Libreria: ${library.size} separazioni")
                add("questo telefono come server: " +
                    if (serverRunning) "acceso" else "spento")
            }
            Text(
                statusParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = if (work is WorkState.Error ||
                    (remoteMode && remoteActive?.reachable == false))
                    MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, softWrap = false,
                modifier = Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState()))
            // Chip di sezione piccoli, una riga scorribile (Schema
            // A): niente card "Cosa vuoi fare?" a tutta altezza.
            // Strumenti solo edizione personale.
            ChipScrollRow {
                voceSectionIds(Edition.PERSONAL).forEach { id ->
                    val label = when (id) {
                        "mixer" -> "Mixer"
                        "libreria" -> "Libreria"
                        "strumenti" -> "Strumenti"
                        "motore" -> "Motore/Server"
                        else -> "Separa"
                    }
                    SuiteFilterChip(
                        selected = section == id,
                        onClick = {
                            section = id
                            AppState.addLog("Sezione: $label")
                        },
                        label = { CompactChipLabel(label) },
                        leadingIcon = {
                            Icon(
                                when (id) {
                                    "mixer" -> Icons.Filled.PlayArrow
                                    "libreria" -> Icons.Filled.LibraryMusic
                                    "strumenti" -> Icons.Filled.MusicNote
                                    "motore" -> Icons.Filled.Memory
                                    else -> Icons.Filled.Mic
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp))
                        },
                    )
                }
            }
            Text(voceSectionHint(section),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1, softWrap = false,
                modifier = Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState()))
        }
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(sectionScroll)
                .padding(PaddingValues(
                    start = 12.dp, end = 12.dp, top = 4.dp,
                    bottom = insets.calculateBottomPadding() + 108.dp)),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // SuiteMotion: transizione sezione slide+fade a molla;
            // stato sopra le sezioni invariato, niente si ferma.
            SuiteScreenTransition(
                screenKey = voceSectionIds(Edition.PERSONAL)
                    .indexOf(section).coerceAtLeast(0),
                fillSize = false,
            ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (section) {
                "separa" -> {
            // SEPARA (v2.1.0): scelta rapida modello/motore qui, gestione
            // completa (download, benchmark, URL/token, server) in
            // Motore/Server. Stesso stato condiviso: nessuna preferenza
            // duplicata o persa cambiando sezione.
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("1 · Modello e motore",
                        style = MaterialTheme.typography.titleMedium)
                    ChipScrollRow {
                        Models.BASE_MODELS.forEach { spec ->
                            SuiteFilterChip(
                                selected = selectedModel.id == spec.id,
                                onClick = { selectedModel = spec },
                                label = { CompactChipLabel("${spec.label} · ${spec.sizeMb}") },
                            )
                        }
                    }
                    ChipScrollRow {
                        SuiteFilterChip(
                            selected = !remoteMode,
                            onClick = {
                                remoteMode = false
                                RemotePrefs.setRemote(ctx, false)
                                AppState.addLog("Motore: Locale (offline sul telefono)")
                            },
                            label = { CompactChipLabel("Locale · offline") },
                        )
                        SuiteFilterChip(
                            selected = remoteMode,
                            onClick = {
                                remoteMode = true
                                RemotePrefs.setRemote(ctx, true)
                                AppState.addLog("Motore: Remoto (server tuo)")
                            },
                            label = { CompactChipLabel("Remoto · server tuo") },
                        )
                    }
                    val modelReadySepara = remember(modelTick, selectedModel) {
                        Models.isDownloaded(ctx, selectedModel)
                    }
                    val anyRemoteConfigured = remoteConfigs().any { it.configured }
                    Text(
                        when {
                            remoteMode && anyRemoteConfigured ->
                                "Remoto con failover: principale " +
                                    "(notebook) prima, riserva (Sony al TV) " +
                                    "se non risponde · modello " +
                                    "${selectedModel.label}. Consenso " +
                                    "chiesto a ogni invio."
                            remoteMode ->
                                "Remoto da configurare: imposta URL e token " +
                                    "(o scansiona il QR) in Motore/Server."
                            modelReadySepara ->
                                "Locale offline · modello ${selectedModel.label} pronto."
                            else ->
                                "Locale offline · modello ${selectedModel.label} " +
                                    "da scaricare in Motore/Server."
                        },
                        style = MaterialTheme.typography.bodySmall)
                    if (remoteMode) {
                        RemoteActiveStatusText(remoteActive, remoteTesting)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Mantieni i cori (sperimentale)",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold)
                            Text(
                                "Seconda passata facoltativa: mixer Base / " +
                                    "Voce principale / Cori e preset Base + cori " +
                                    "per cantare sopra le armonie. Non separa " +
                                    "cantante 1 da cantante 2: artefatti " +
                                    "possibili, soprattutto nei duetti. " +
                                    "Richiede il modello Cori (~53 MB) e " +
                                    "circa il doppio del tempo.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(checked = keepChoirs, onCheckedChange = {
                            keepChoirs = it
                            if (it) instruments = false
                            AppState.addLog(
                                "Mantieni i cori: " +
                                    if (it) "attivo (sperimentale)" else "spento")
                        })
                    }
                    if (keepChoirs && !remoteMode &&
                        !Models.isDownloaded(ctx, Models.CORI)) {
                        Text("⚠️ Modello Cori non scaricato: scaricalo in " +
                            "Motore/Server prima di separare in Locale.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                    if (keepChoirs && remoteMode) {
                        Text("Sul server serve VoceLibera Server aggiornato " +
                            "(notebook) o VoceLibera 2.4.0 sul telefono " +
                            "server: se il server scelto non supporta i " +
                            "cori, te lo dico prima di inviare il file.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (Edition.PERSONAL) {
                        // Strumenti ha la sua sezione (v2.7.0): qui solo
                        // lo stato, così in Separa si vede se la prossima
                        // separazione sarà a 6 stem.
                        Column(verticalArrangement =
                            Arrangement.spacedBy(6.dp)) {
                            Text(
                                if (instruments)
                                    "Strumenti personale: attivo (6 stem)"
                                else "Strumenti personale: spento",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold)
                            Text(
                                if (instruments)
                                    "La prossima separazione sarà batteria, " +
                                        "basso, altro, voce, chitarra e " +
                                        "pianoforte; il mixer a 6 stem si " +
                                        "apre in Mixer."
                                else "Separazione voce/base. Per i 6 stem " +
                                    "attivalo nella sezione Strumenti.",
                                style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                                verticalArrangement =
                                    Arrangement.spacedBy(8.dp)) {
                                SuiteOutlinedButton(
                                    onClick = { section = "strumenti" }) {
                                    SingleLineLabel("Apri Strumenti")
                                }
                            }
                        }
                    }
                    SuiteOutlinedButton(onClick = { section = "motore" }) {
                        SingleLineLabel("Gestisci in Motore/Server")
                    }
                }
            }

            // 2) Canzone
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("2 · Scegli la canzone", style = MaterialTheme.typography.titleMedium)
                    val info = songInfo
                    if (info != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val coverBmp = remember(songMeta?.cover) {
                                songMeta?.cover?.let {
                                    runCatching {
                                        BitmapFactory.decodeByteArray(it, 0, it.size)
                                    }.getOrNull()
                                }
                            }
                            Box(
                                Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (coverBmp != null) Image(
                                    coverBmp.asImageBitmap(),
                                    contentDescription = "Copertina",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale =
                                        androidx.compose.ui.layout.ContentScale.Crop)
                                else Icon(Icons.Filled.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    songMeta?.meta?.displayTitle()
                                        ?.ifBlank { info.title } ?: info.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Bold)
                                val detail = songMeta?.meta?.detailLine().orEmpty()
                                if (detail.isNotBlank()) Text(detail,
                                    style = MaterialTheme.typography.bodySmall)
                                Text(
                                    buildString {
                                        if (info.durationMs > 0) append(fmtTime(info.durationMs))
                                        append(" · ${info.sampleRate} Hz · ${info.channels} canali")
                                        songMeta?.source?.let { append(" · metadati: $it") }
                                    },
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    } else {
                        Text("MP3, M4A, FLAC, WAV, OGG… La canzone non lascia mai il telefono.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteOutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) }) {
                            SingleLineLabel(if (info == null) "Scegli file audio" else "Cambia canzone")
                        }
                        val running = work is WorkState.Running
                        val remoteReady = remoteConfigs().any { it.configured }
                        SuiteButton(
                            enabled = info != null && songUri != null && !running &&
                                if (remoteMode) remoteReady
                                else if (instruments)
                                    InstrumentModel.isDownloaded(ctx)
                                else Models.isDownloaded(ctx, selectedModel) &&
                                    (!keepChoirs ||
                                        Models.isDownloaded(ctx, Models.CORI)),
                            onClick = {
                                if (remoteMode) {
                                    // Consenso privacy a OGNI invio remoto.
                                    showRemoteConsent = true
                                } else {
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    MixerHub.stop(ctx)
                                    SeparationService.start(
                                        ctx, songUri!!, info!!.title,
                                        selectedModel.id,
                                        keepChoirs = keepChoirs,
                                        instruments = instruments)
                                }
                            },
                        ) {
                            SingleLineLabel(when {
                                instruments && remoteMode ->
                                    "Separa strumenti sul server"
                                instruments -> "Separa strumenti"
                                remoteMode -> "Separa sul server"
                                else -> "Separa voce e base"
                            })
                        }
                    }
                    if (info != null && !remoteMode && instruments &&
                        !InstrumentModel.isDownloaded(ctx)) {
                        Text("Prima scarica il modello Strumenti (136 MB) " +
                            "nella sezione Strumenti.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (info != null && !remoteMode && !instruments &&
                        !Models.isDownloaded(ctx, selectedModel)) {
                        Text("Prima scarica il modello in Motore/Server.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (info != null && remoteMode &&
                        remoteConfigs().none { it.configured }) {
                        Text("Imposta URL e token di almeno un server " +
                            "(principale o riserva) in Motore/Server.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    when (val w = work) {
                        is WorkState.Running -> {
                            ExpressiveProgress(w.progress, w.label)
                            Text("Puoi cambiare schermata: continua in background con notifica.",
                                style = MaterialTheme.typography.bodySmall)
                            SuiteOutlinedButton(onClick = { SeparationService.cancel(ctx) }) {
                                Text("Annulla separazione")
                            }
                        }
                        is WorkState.Error -> Text("⚠️ ${w.message}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error)
                        else -> {}
                    }
                }
            }

            // Prestazioni a scomparsa (v2.2.0): grafico CPU/RAM in
            // tempo reale durante separazione locale e benchmark.
            PerformanceCard()

            // Consenso privacy motore remoto: a ogni invio, mai silenzioso.
            if (showRemoteConsent && songUri != null && songInfo != null) {
                val consentConfigs = remoteConfigs().filter { it.configured }
                val consentPrimary = consentConfigs.firstOrNull {
                    it.role == RemoteServerRole.PRIMARY }
                val consentBackup = consentConfigs.firstOrNull {
                    it.role == RemoteServerRole.BACKUP }
                AlertDialog(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(32.dp),
                    onDismissRequest = { showRemoteConsent = false },
                    title = { Text("Inviare al server?") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("La canzone \"${songInfo!!.title}\" lascerà " +
                                "questo telefono per la separazione " +
                                "(modello ${selectedModel.label}" +
                                (if (keepChoirs)
                                    " + Mantieni i cori sperimentale" else "") +
                                (if (instruments)
                                    " + Strumenti personale 6 stem" else "") +
                                "). " +
                                when {
                                    consentPrimary != null &&
                                        consentBackup != null ->
                                        "Prima provo il server principale " +
                                            "(${consentPrimary.host}); se non " +
                                            "risponde, la invio " +
                                            "automaticamente alla riserva " +
                                            "(${consentBackup.host})."
                                    consentPrimary != null ->
                                        "Sarà inviata al server principale " +
                                            "(${consentPrimary.host})."
                                    consentBackup != null ->
                                        "Sarà inviata al server di riserva " +
                                            "(${consentBackup.host}); il " +
                                            "principale non è configurato."
                                    else -> "Nessun server configurato."
                                },
                                style = MaterialTheme.typography.bodyMedium)
                            RemoteActiveStatusText(remoteActive, remoteTesting)
                            Text("Chi gestisce quei server può vedere il file: " +
                                "usalo solo se è tuo o di fiducia. A fine " +
                                "lavoro l'app scarica base e voce" +
                                (if (keepChoirs)
                                    ", voce principale e cori" else "") +
                                (if (instruments)
                                    " e i 6 stem strumenti" else "") +
                                " e chiede " +
                                "al server di cancellare il job.",
                                style = MaterialTheme.typography.bodySmall)
                            if (consentPrimary != null) {
                                Text("Principale:",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold)
                                ConnectionSafetyText(remoteUrl)
                            }
                            if (consentBackup != null) {
                                Text("Riserva:",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold)
                                ConnectionSafetyText(backupUrl)
                            }
                        }
                    },
                    confirmButton = {
                        SuiteButton(onClick = {
                            showRemoteConsent = false
                            RemotePrefs.save(ctx, remoteUrl, remoteToken)
                            RemotePrefs.saveBackup(ctx, backupUrl, backupToken)
                            if (Build.VERSION.SDK_INT >= 33) {
                                notifPermission.launch(
                                    Manifest.permission.POST_NOTIFICATIONS)
                            }
                            MixerHub.stop(ctx)
                            AppState.addLog("Consenso invio remoto dato per " +
                                "\"${songInfo!!.title}\"")
                            SeparationService.start(
                                ctx, songUri!!, songInfo!!.title,
                                selectedModel.id, remote = true,
                                keepChoirs = keepChoirs,
                                instruments = instruments)
                        }) { Text("Invia e separa") }
                    },
                    dismissButton = {
                        SuiteTextButton(onClick = { showRemoteConsent = false }) {
                            Text("Annulla")
                        }
                    },
                )
            }

            // Proposta automatica suite (v1.3): solo a separazione appena
            // completata, chiudibile con "Non ora".
            val resForProposal = result
            if (resForProposal != null && !proposalDismissed &&
                proposalDir == resForProposal.dir.absolutePath
            ) {
                val audioLiberaInstalled = remember(resForProposal.dir) {
                    isSuiteAppInstalled(ctx, PKG_AUDIOLIBERA)
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Separazione pronta 🎉 Vuoi rifinirla in AudioLibera?",
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (audioLiberaInstalled)
                                "Puoi aprire subito base o voce nell'editor audio " +
                                    "della suite per tagli, silenzi, rumore ed export."
                            else
                                "AudioLibera non è installata: la trovi in " +
                                    "Aspetto → Le tue app. Intanto puoi condividere " +
                                    "il file normalmente.",
                            style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteButton(onClick = {
                                section = "mixer"
                                AppState.addLog(
                                    "Suite: apro Mixer \"${resForProposal.title}\"")
                            }) {
                                Icon(Icons.Filled.PlayArrow,
                                    contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                SingleLineLabel("Vai al mixer")
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteOutlinedButton(onClick = {
                                proposalDismissed = true
                                launchSuiteHandoff(ctx, scope, resForProposal.baseWav,
                                    "${resForProposal.title} - base",
                                    PKG_AUDIOLIBERA, "AudioLibera",
                                    resForProposal.meta, "base",
                                    resForProposal.coverFile) { f, t ->
                                    missingAppDialog = Triple(f, t, "AudioLibera")
                                }
                            }) {
                                Icon(Icons.Filled.Edit, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                SingleLineLabel("Apri la base in AudioLibera")
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteOutlinedButton(onClick = {
                                proposalDismissed = true
                                launchSuiteHandoff(ctx, scope, resForProposal.voceWav,
                                    "${resForProposal.title} - voce",
                                    PKG_AUDIOLIBERA, "AudioLibera",
                                    resForProposal.meta, "voce",
                                    resForProposal.coverFile) { f, t ->
                                    missingAppDialog = Triple(f, t, "AudioLibera")
                                }
                            }) { SingleLineLabel("Apri la voce in AudioLibera") }
                            SuiteTextButton(onClick = {
                                proposalDismissed = true
                                AppState.addLog("Suite: proposta AudioLibera chiusa")
                            }) { Text("Non ora") }
                        }
                    }
                }
            }

            // Il mixer ha la sua sezione (v2.7.0): qui solo il
            // rimando con lo stato, una sezione alla volta.
            val res = result
            if (res != null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Mixer pronto",
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            "\"${res.title}\" · " +
                                if (playerPlaying) "in riproduzione."
                                else "in pausa o fermo.",
                            style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteButton(onClick = { section = "mixer" }) {
                                Icon(Icons.Filled.PlayArrow,
                                    contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                SingleLineLabel("Vai al mixer")
                            }
                        }
                    }
                }
            }
                }
                "libreria" -> {
            // Libreria separazioni completa (v1.8.0): ricerca multi-termine,
            // ordinamento, duplicati raggruppati in versioni, dettaglio con
            // tutte le azioni senza riseparare.
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.LibraryMusic, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Le tue separazioni",
                                style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (library.isEmpty()) "Nessuna separazione salvata."
                                else "${library.size} separazioni · " +
                                    fmtBytes(library.sumOf { dirSizeBytes(it.dir) }) +
                                    " sul telefono",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (library.isEmpty()) {
                        Text("Quando separi una canzone, base e voce restano " +
                            "qui: potrai riaprire il mixer, recuperare solo " +
                            "base o solo voce, esportare e inviare alle altre " +
                            "app senza rifare la separazione.",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        OutlinedTextField(
                            value = libraryQuery,
                            onValueChange = { libraryQuery = it },
                            label = { Text("Cerca artista, titolo, album, anno, genere") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ChipScrollRow {
                            listOf("recenti" to "Recenti", "artista" to "Artista",
                                "titolo" to "Titolo", "album" to "Album").forEach { (id, label) ->
                                SuiteFilterChip(
                                    selected = librarySort == id,
                                    onClick = {
                                        librarySort = id
                                        ctx.getSharedPreferences("vocelibera",
                                            Context.MODE_PRIVATE).edit()
                                            .putString("library_sort", id).apply()
                                    },
                                    label = { CompactChipLabel(label) })
                            }
                        }
                        val terms = normSearch(libraryQuery).split(" ")
                            .filter { it.isNotBlank() }
                        val filtered = library.filter { item ->
                            val hay = normSearch(listOf(item.title, item.meta.artist,
                                item.meta.title, item.meta.album, item.meta.year,
                                item.meta.genre, item.modelLabel).joinToString(" "))
                            terms.all { hay.contains(it) }
                        }
                        val groups = filtered.groupBy { songGroupKey(it) }.values
                            .map { versions ->
                                versions.sortedByDescending { it.dir.lastModified() }
                            }
                        val sortedGroups = when (librarySort) {
                            "artista" -> groups.sortedWith(compareBy(
                                { normSearch(it.first().meta.artist) },
                                { normSearch(it.first().meta.title.ifBlank { it.first().title }) }))
                            "titolo" -> groups.sortedBy {
                                normSearch(it.first().meta.title.ifBlank { it.first().title }) }
                            "album" -> groups.sortedWith(compareBy(
                                { normSearch(it.first().meta.album) },
                                { normSearch(it.first().meta.artist) },
                                { normSearch(it.first().meta.title.ifBlank { it.first().title }) }))
                            else -> groups.sortedByDescending {
                                it.maxOf { v -> v.dir.lastModified() } }
                        }
                        if (sortedGroups.isEmpty()) {
                            Text("Nessuna separazione corrisponde alla ricerca.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        sortedGroups.forEach { versions ->
                            val rep = versions.first()
                            val key = songGroupKey(rep)
                            val expanded = key in expandedGroups || versions.size == 1
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CoverThumb(rep.coverFile, 56)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(rep.title, fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.bodyLarge)
                                        val detail = rep.meta.detailLine()
                                        if (detail.isNotBlank()) Text(detail,
                                            style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            "${fmtTime(rep.durationMs)} · " +
                                                if (versions.size > 1)
                                                    "${versions.size} versioni · " +
                                                        fmtBytes(versions.sumOf { dirSizeBytes(it.dir) })
                                                else "modello ${rep.modelLabel} · " +
                                                    fmtBytes(dirSizeBytes(rep.dir)),
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (versions.size > 1) {
                                        SuiteOutlinedButton(onClick = {
                                            expandedGroups =
                                                if (key in expandedGroups)
                                                    expandedGroups - key
                                                else expandedGroups + key
                                        }) {
                                            Text(if (key in expandedGroups) "Chiudi"
                                                else "Versioni")
                                        }
                                    }
                                }
                                if (expanded) {
                                    versions.forEachIndexed { idx, item ->
                                        Column(
                                            Modifier.padding(start = if (versions.size > 1) 12.dp else 0.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            if (versions.size > 1) Text(
                                                "Versione ${versions.size - idx} · " +
                                                    "${fmtDate(item.dir.lastModified())} · " +
                                                    "modello ${item.modelLabel} · " +
                                                    fmtBytes(dirSizeBytes(item.dir)),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                SuiteButton(onClick = {
                                                    result = item
                                                    MixerHub.load(item)
                                                    section = "mixer"
                                                    AppState.addLog(
                                                        "Libreria: apro mixer \"${item.title}\"")
                                                }) { SingleLineLabel("Apri mixer") }
                                                SuiteOutlinedButton(onClick = { libraryDetail = item }) {
                                                    SingleLineLabel("Dettaglio e azioni")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
                }
                "motore" -> {
            // 1) Modello
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Modello IA sul telefono",
                        style = MaterialTheme.typography.titleMedium)
                    ChipScrollRow {
                        Models.BASE_MODELS.forEach { spec ->
                            SuiteFilterChip(
                                selected = selectedModel.id == spec.id,
                                onClick = { selectedModel = spec },
                                label = { CompactChipLabel("${spec.label} · ${spec.sizeMb}") },
                            )
                        }
                    }
                    Text(selectedModel.description, style = MaterialTheme.typography.bodySmall)
                    val downloaded = remember(modelTick, selectedModel) {
                        Models.isDownloaded(ctx, selectedModel)
                    }
                    val progress = downloadProgress[selectedModel.id]
                    when {
                        progress != null -> {
                            ExpressiveProgress(progress, "Scarico il modello… poi funzionerà offline.")
                            SuiteOutlinedButton(onClick = { Models.downloadCancelled = true }) {
                                Text("Annulla download")
                            }
                        }
                        downloaded -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("✅ Modello pronto, tutto offline.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f))
                                SuiteIconButton(onClick = {
                                    Models.delete(ctx, selectedModel); modelTick++
                                    AppState.addLog("Modello ${selectedModel.label} eliminato.")
                                }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Elimina modello")
                                }
                            }
                            val engineLabel = remember(benchTick, selectedModel) {
                                EnginePrefs.get(ctx, selectedModel.id).label +
                                    if (EnginePrefs.has(ctx, selectedModel.id))
                                        " · dal benchmark" else " · default"
                            }
                            Text("Motore: $engineLabel",
                                style = MaterialTheme.typography.bodySmall)
                            SuiteOutlinedButton(
                                enabled = !benchRunning,
                                onClick = {
                                    benchRunning = true
                                    scope.launch {
                                        AppState.addLog("Benchmark motore ${selectedModel.label}…")
                                        PerformanceMonitor.start(
                                            ctx, "benchmark Boost",
                                            "benchmark motori")
                                        val results = try {
                                            withContext(Dispatchers.Default) {
                                                MdxEngine.benchmark(
                                                    Models.file(ctx, selectedModel),
                                                    selectedModel,
                                                ) { line ->
                                                    AppState.addLog(line)
                                                    // "Benchmark CPU…: 1234 ms/blocco"
                                                    val ms = Regex(
                                                        "(\\d+) ms/blocco")
                                                        .find(line)?.groupValues
                                                        ?.get(1)?.toLongOrNull()
                                                    if (ms != null) {
                                                        PerformanceMonitor
                                                            .updateBenchmarkMs(ms)
                                                        PerformanceMonitor.setEngine(
                                                            line.substringBefore(":")
                                                                .removePrefix(
                                                                    "Benchmark "))
                                                    }
                                                }
                                            }
                                        } finally {
                                            PerformanceMonitor.stop()
                                        }
                                        benchRunning = false
                                        val best = results.firstOrNull()
                                        if (best != null) {
                                            EnginePrefs.set(ctx, selectedModel.id, best.first)
                                            benchTick++
                                            AppState.addLog(
                                                "Motore più veloce: ${best.first.label} " +
                                                    "(${best.second} ms/blocco), salvato.")
                                            Toast.makeText(ctx,
                                                "Motore Boost: ${best.first.label}",
                                                Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(ctx,
                                                "Benchmark non riuscito, vedi registro",
                                                Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                            ) {
                                Text(if (benchRunning) "Benchmark in corso…"
                                    else "🚀 Test velocità motore (Boost)")
                            }
                        }
                        else -> SuiteButton(onClick = {
                            scope.launch {
                                val r = Models.download(ctx, selectedModel)
                                modelTick++
                                r.onSuccess {
                                    AppState.addLog("Modello ${selectedModel.label} scaricato e verificato (SHA-256).")
                                    Toast.makeText(ctx, "Modello pronto 🎤", Toast.LENGTH_SHORT).show()
                                }.onFailure {
                                    AppState.addLog("Download modello fallito: ${it.message}")
                                    Toast.makeText(ctx, "Download fallito: ${it.message}",
                                        Toast.LENGTH_LONG).show()
                                }
                            }
                        }) {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Scarica modello (${selectedModel.sizeMb})")
                        }
                    }
                }
            }

            // Modello Cori (v2.4.0): seconda passata facoltativa,
            // scaricato separatamente con SHA-256 come gli altri.
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Modello Cori · Mantieni i cori (sperimentale)",
                        style = MaterialTheme.typography.titleMedium)
                    Text(Models.CORI.description +
                        " Modello karaoke UVR_MDXNET_KARA_2 di Ultimate " +
                        "Vocal Remover, scaricato dal repository pubblico " +
                        "dei modelli UVR e verificato SHA-256; non è " +
                        "nell'APK. Attivalo in Separa solo quando serve.",
                        style = MaterialTheme.typography.bodySmall)
                    val coriDownloaded = remember(modelTick) {
                        Models.isDownloaded(ctx, Models.CORI)
                    }
                    val coriProgress = downloadProgress[Models.CORI.id]
                    when {
                        coriProgress != null -> {
                            ExpressiveProgress(coriProgress,
                                "Scarico il modello Cori… poi funzionerà offline.")
                            SuiteOutlinedButton(
                                onClick = { Models.downloadCancelled = true }) {
                                Text("Annulla download")
                            }
                        }
                        coriDownloaded -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("✅ Modello Cori pronto, tutto offline.",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f))
                            SuiteIconButton(onClick = {
                                Models.delete(ctx, Models.CORI); modelTick++
                                AppState.addLog("Modello Cori eliminato.")
                            }) {
                                Icon(Icons.Filled.Delete,
                                    contentDescription = "Elimina modello Cori")
                            }
                        }
                        else -> SuiteButton(onClick = {
                            scope.launch {
                                val r = Models.download(ctx, Models.CORI)
                                modelTick++
                                r.onSuccess {
                                    AppState.addLog(
                                        "Modello Cori scaricato e verificato " +
                                            "(SHA-256 ${Models.CORI.sha256.take(12)}…).")
                                    Toast.makeText(ctx, "Modello Cori pronto 🎤",
                                        Toast.LENGTH_SHORT).show()
                                }.onFailure {
                                    AppState.addLog(
                                        "Download modello Cori fallito: ${it.message}")
                                    Toast.makeText(ctx,
                                        "Download fallito: ${it.message}",
                                        Toast.LENGTH_LONG).show()
                                }
                            }
                        }) {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Scarica modello Cori (${Models.CORI.sizeMb})")
                        }
                    }
                }
            }

            if (Edition.PERSONAL) {
                // Modello Strumenti nella sua sezione (v2.7.0).
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Strumenti · build personale",
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Attivazione e download del modello 6 stem " +
                                "sono nella sezione Strumenti. " +
                                if (instruments) "Ora è attivo."
                                else "Ora è spento.",
                            style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteOutlinedButton(
                                onClick = { section = "strumenti" }) {
                                SingleLineLabel("Apri Strumenti")
                            }
                        }
                    }
                }
            }

            // Motore di separazione (v1.9.0): Locale default/offline,
            // Remoto opzionale sul tuo server (PC/Cloud Run) per
            // dispositivi poco potenti. Consenso a ogni invio.
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Motore di separazione",
                        style = MaterialTheme.typography.titleMedium)
                    // FlowRow: con carattere grande i chip vanno a capo
                    // interi invece di comprimere le etichette.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SuiteFilterChip(
                            selected = !remoteMode,
                            onClick = {
                                remoteMode = false
                                RemotePrefs.setRemote(ctx, false)
                                AppState.addLog("Motore: Locale (offline sul telefono)")
                            },
                            label = { CompactChipLabel("Locale · offline") },
                        )
                        SuiteFilterChip(
                            selected = remoteMode,
                            onClick = {
                                remoteMode = true
                                RemotePrefs.setRemote(ctx, true)
                                AppState.addLog("Motore: Remoto (server tuo)")
                            },
                            label = { CompactChipLabel("Remoto · server tuo") },
                        )
                    }
                    if (!remoteMode) {
                        Text("Predefinito: tutto sul telefono, la canzone non " +
                            "lascia mai il dispositivo.",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Failover principale + riserva: la canzone " +
                            "viene inviata prima al TUO server principale " +
                            "(notebook); se non risponde entro pochi " +
                            "secondi, passa automaticamente alla riserva " +
                            "(Sony al TV in modalità Server Android). " +
                            "A ogni test e separazione il principale " +
                            "viene riprovato: appena torna, si usa di " +
                            "nuovo lui. Ti chiederò conferma a ogni invio.",
                            style = MaterialTheme.typography.bodySmall)
                        RemoteActiveStatusText(remoteActive, remoteTesting)
                        Text("Server principale (notebook)",
                            style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = remoteUrl,
                            onValueChange = { remoteUrl = it },
                            label = { Text("URL principale (es. http://100.x.x.x:8765)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = remoteToken,
                            onValueChange = { remoteToken = it },
                            label = { Text("Token del principale") },
                            singleLine = true,
                            visualTransformation =
                                androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ConnectionSafetyText(remoteUrl)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SuiteOutlinedButton(
                                onClick = {
                                    qrTarget = RemoteServerRole.PRIMARY
                                    launchQrCamera()
                                },
                                contentPadding = PaddingValues(
                                    horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text("Scansiona QR principale",
                                    maxLines = 1, softWrap = false)
                            }
                            SuiteOutlinedButton(
                                onClick = {
                                    qrTarget = RemoteServerRole.PRIMARY
                                    qrImport.launch(arrayOf("image/*"))
                                },
                                contentPadding = PaddingValues(
                                    horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text("Importa QR principale",
                                    maxLines = 1, softWrap = false)
                            }
                        }
                        Text("Server di riserva (Sony al TV)",
                            style = MaterialTheme.typography.titleSmall)
                        Text("Sul Sony apri VoceLibera → Motore/Server → " +
                            "modalità Server, avviala e scansiona qui il " +
                            "suo QR: URL e token della riserva sono " +
                            "diversi da quelli del notebook. Puoi anche " +
                            "lasciare la riserva vuota.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = backupUrl,
                            onValueChange = { backupUrl = it },
                            label = { Text("URL riserva (Sony, es. http://100.x.x.x:8765)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = backupToken,
                            onValueChange = { backupToken = it },
                            label = { Text("Token della riserva") },
                            singleLine = true,
                            visualTransformation =
                                androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ConnectionSafetyText(backupUrl)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SuiteOutlinedButton(
                                onClick = {
                                    qrTarget = RemoteServerRole.BACKUP
                                    launchQrCamera()
                                },
                                contentPadding = PaddingValues(
                                    horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text("Scansiona QR riserva",
                                    maxLines = 1, softWrap = false)
                            }
                            SuiteOutlinedButton(
                                onClick = {
                                    qrTarget = RemoteServerRole.BACKUP
                                    qrImport.launch(arrayOf("image/*"))
                                },
                                contentPadding = PaddingValues(
                                    horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text("Importa QR riserva",
                                    maxLines = 1, softWrap = false)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteOutlinedButton(
                                enabled = !remoteTesting &&
                                    remoteConfigs().any { it.configured },
                                onClick = { probeRemoteServers(fromTest = true) },
                            ) {
                                Text(if (remoteTesting) "Provo…"
                                    else "Test connessione (failover)",
                                    maxLines = 1, softWrap = false)
                            }
                        }
                        remoteTest?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Il pacchetto server del notebook " +
                            "(Windows/Linux/Docker/Cloud Run) è nel file " +
                            "VoceLibera-Server.zip: avvialo sul PC, copia " +
                            "qui URL e token che stampa.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // Modalità Server Android (v2.0.0): questo telefono separa
            // per gli altri dispositivi (tablet come display).
            ServerCard()

            // Info + registro
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Come funziona", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Il modello MDX-Net di Ultimate Vocal Remover gira interamente " +
                            "sul tuo telefono (ONNX Runtime): nessuna canzone viene caricata " +
                            "su server, nessun account, nessuna pubblicità. La base è " +
                            "prevista dalla rete neurale, la voce è ciò che resta del mix.\n" +
                            "Metadati: artista, album, titolo, anno, traccia, genere e " +
                            "copertina vengono letti dai tag del file (MP3 ID3, FLAC/OGG " +
                            "Vorbis, M4A/MP4, WAV LIST INFO/id3) o dal nome " +
                            "\"Artista - Titolo\", salvati in libreria e scritti negli " +
                            "export WAV; puoi correggerli con il pulsante Metadati.\n" +
                            "Consigli: file di buona qualità danno basi più pulite; cori e " +
                            "riverberi forti possono lasciare residui. La separazione può " +
                            "richiedere alcuni minuti e scaldare il telefono: è normale.",
                        style = MaterialTheme.typography.bodySmall)
                    SuiteOutlinedButton(onClick = { showLog = !showLog }) {
                        Text(if (showLog) "Nascondi registro" else "Mostra registro tecnico")
                    }
                    if (showLog) {
                        Text(
                            if (logLines.isEmpty()) "Registro vuoto."
                            else logLines.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace, fontSize = 11.sp))
                    }
                }
            }
                }
                "mixer" -> {
            // MIXER (v2.7.0): sezione propria, non più in fondo a
            // Separa. Stesso player singleton: cambiare sezione non
            // ferma la riproduzione in background.
            val resMixer = result
            if (resMixer != null) {
                MixerCard(resMixer, player) { updated ->
                    result = updated
                    MixerHub.updateResult(updated)
                    library = scanLibrary(ctx)
                }
            } else {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Nessun brano nel mixer",
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Separa una canzone oppure apri una " +
                                "separazione salvata: qui trovi base, " +
                                "voce e stem sincronizzati, tono, tempo, " +
                                "loop A-B ed export.",
                            style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteButton(onClick = { section = "separa" }) {
                                Icon(Icons.Filled.Mic,
                                    contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                SingleLineLabel("Separa una canzone")
                            }
                            SuiteOutlinedButton(
                                onClick = { section = "libreria" }) {
                                Icon(Icons.Filled.LibraryMusic,
                                    contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                SingleLineLabel("Apri la libreria")
                            }
                        }
                    }
                }
            }

            // Schema B dichiarato: la lista ultime separazioni sta
            // sotto il mixer (contenuto dominante) ed e' collassabile
            // chiusa di default, conteggio nel titolo.
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CollapsibleSection(
                        "Ultime separazioni (${library.size})") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (library.isEmpty()) {
                        Text("Nessuna separazione ancora: separa la prima " +
                            "canzone e la ritroverai nel Mixer e in Libreria.",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        library.take(3).forEach { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CoverThumb(item.coverFile, 52)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "${fmtTime(item.durationMs)} · modello " +
                                            "${item.modelLabel} · " +
                                            fmtDate(item.dir.lastModified()),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SuiteButton(onClick = {
                                    result = item
                                    MixerHub.load(item)
                                    section = "mixer"
                                    AppState.addLog(
                                        "Mixer: apro mixer \"${item.title}\"")
                                }) { SingleLineLabel("Apri mixer") }
                                SuiteOutlinedButton(onClick = { libraryDetail = item }) {
                                    SingleLineLabel("Dettaglio e azioni")
                                }
                            }
                        }
                        SuiteOutlinedButton(onClick = { section = "libreria" }) {
                            SingleLineLabel("Tutte le separazioni")
                        }
                    }
                    }
                    }
                }
            }
                }
                "strumenti" -> {
            // STRUMENTI (v2.7.0, solo personale): attivazione,
            // modello scaricato a parte e limiti in una sezione sola.
            // Pesi mai in APK/repository; in pubblica questa sezione
            // non compare nel menu e ricade in Separa.
            if (Edition.PERSONAL) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Strumenti · build personale",
                            style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Separa in 6 stem",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold)
                            Text(
                                "Separa batteria, basso, altro, voce, " +
                                    "chitarra e pianoforte. Modello " +
                                    "136 MB scaricato a parte. Sul " +
                                    "telefono può richiedere molti minuti " +
                                    "e molta RAM: Server casa consigliato. " +
                                    "Stem deboli (es. pianoforte assente) " +
                                    "possono contenere artefatti se alzati. " +
                                    InstrumentModel.LICENSE_NOTICE,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(checked = instruments, onCheckedChange = {
                            instruments = it
                            if (it) keepChoirs = false
                            AppState.addLog("Strumenti personale: " +
                                if (it) "attivo" else "spento")
                        })
                    }
                    if (instruments && !remoteMode &&
                        !InstrumentModel.isDownloaded(ctx)) {
                        Text("⚠️ Modello Strumenti non scaricato: " +
                            "scaricalo qui sotto prima di " +
                            "separare in Locale.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                    if (instruments && remoteMode) {
                        Text("Sul server serve supporto Strumenti " +
                            "personale: se il server scelto non lo " +
                            "supporta, te lo dico prima di inviare. " +
                            "La riserva lo supporta solo con build " +
                            "personale e modello scaricato lì.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                        FlowRow(horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteButton(onClick = { section = "separa" }) {
                                Icon(Icons.Filled.Mic,
                                    contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                SingleLineLabel(
                                    if (instruments)
                                        "Vai a Separa e scegli la canzone"
                                    else "Vai a Separa")
                            }
                            SuiteOutlinedButton(
                                onClick = { section = "motore" }) {
                                SingleLineLabel("Motore e server")
                            }
                        }
                    }
                }

            if (Edition.PERSONAL) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Modello Strumenti · build personale",
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            "HTDemucs 6s: batteria, basso, altro, voce, " +
                                "chitarra, pianoforte. Download separato " +
                                "136 MB, verificato SHA-256, mai incluso " +
                                "nell'APK. Sul telefono separazione lenta " +
                                "e pesante in RAM (2 thread, ottimizzazione " +
                                "grafo disattivata per evitare OOM): " +
                                "Server casa consigliato. " +
                                InstrumentModel.LICENSE_NOTICE,
                            style = MaterialTheme.typography.bodySmall)
                        val instDownloaded = remember(modelTick) {
                            InstrumentModel.isDownloaded(ctx)
                        }
                        val instProgress =
                            downloadProgress[InstrumentModel.ID]
                        when {
                            instProgress != null -> {
                                ExpressiveProgress(instProgress,
                                    "Scarico il modello Strumenti…")
                                SuiteOutlinedButton(onClick = {
                                    Models.downloadCancelled = true
                                }) { Text("Annulla download") }
                            }
                            instDownloaded -> Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement =
                                    Arrangement.spacedBy(8.dp)) {
                                Text("✅ Modello Strumenti pronto, offline.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f))
                                SuiteIconButton(onClick = {
                                    InstrumentModel.delete(ctx); modelTick++
                                    AppState.addLog(
                                        "Modello Strumenti eliminato.")
                                }) {
                                    Icon(Icons.Filled.Delete,
                                        contentDescription =
                                            "Elimina modello Strumenti")
                                }
                            }
                            else -> SuiteButton(onClick = {
                                scope.launch {
                                    AppState.addLog(
                                        "Download modello Strumenti personale: " +
                                            InstrumentModel.LICENSE_NOTICE)
                                    val r = InstrumentModel.download(ctx)
                                    modelTick++
                                    r.onSuccess {
                                        AppState.addLog(
                                            "Modello Strumenti scaricato e " +
                                                "verificato SHA-256.")
                                        Toast.makeText(ctx,
                                            "Modello Strumenti pronto",
                                            Toast.LENGTH_SHORT).show()
                                    }.onFailure {
                                        AppState.addLog(
                                            "Download Strumenti fallito: " +
                                                it.message)
                                        Toast.makeText(ctx,
                                            "Download fallito: ${it.message}",
                                            Toast.LENGTH_LONG).show()
                                    }
                                }
                            }) {
                                Icon(Icons.Filled.CloudDownload,
                                    contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Scarica modello Strumenti (136 MB)")
                            }
                        }
                    }
                }
            }

                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Come si usa",
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            "1. Attiva Strumenti qui sopra (spegne " +
                                "Mantieni i cori: una modalità alla " +
                                "volta).\n" +
                                "2. In Locale scarica prima il modello " +
                                "(136 MB, una volta sola); in Remoto " +
                                "serve un server tuo con supporto " +
                                "Strumenti, consenso chiesto a ogni " +
                                "invio.\n" +
                                "3. Scegli la canzone in Separa e separa: " +
                                "i sei stem si aprono in Mixer, " +
                                "sincronizzati, con export del mix.\n" +
                                "Limiti onesti: sul telefono può " +
                                "richiedere molti minuti e molta RAM " +
                                "(Server casa consigliato); stem deboli " +
                                "o assenti possono contenere artefatti " +
                                "se alzati. Non separa cantante 1 da " +
                                "cantante 2.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Strumenti solo nell'edizione personale",
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            "La separazione a 6 stem non è inclusa " +
                                "nell'edizione pubblica.",
                            style = MaterialTheme.typography.bodySmall)
                        SuiteButton(onClick = { section = "separa" }) {
                            SingleLineLabel("Vai a Separa")
                        }
                    }
                }
            }
                }
                else -> {
            // Sezione sconosciuta o vecchia Home salvata: normalizzata
            // in Separa da LaunchedEffect; qui solo un rimando.
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Cosa vuoi fare?",
                        style = MaterialTheme.typography.titleMedium)
                    SuiteButton(onClick = { section = "separa" }) {
                        SingleLineLabel("Separa una canzone")
                    }
                }
            }
                }
            }
            }
            }
            // Dettaglio separazione (v1.8.0): tutte le azioni sulla
            // versione scelta, senza riseparare.
            libraryDetail?.let { item ->
                fun openMixer(
                    baseGain: Float, voiceGain: Float, play: Boolean,
                    leadGain: Float = 0f, coriGain: Float = 1f,
                ) {
                    result = item
                    MixerHub.load(item)
                    player.baseGain.value = baseGain
                    player.voiceGain.value = voiceGain
                    player.leadGain.value = leadGain
                    player.coriGain.value = coriGain
                    player.mutedStems.value = emptySet()
                    player.soloStems.value = emptySet()
                    if (play) {
                        if (needsNotifPermission(ctx)) {
                            notifPermission.launch(
                                Manifest.permission.POST_NOTIFICATIONS)
                        }
                        MixerHub.play(ctx)
                    }
                    libraryDetail = null
                    section = "mixer"
                }
                fun exportStem(src: File, suffix: String) {
                    scope.launch {
                        val msg = withContext(Dispatchers.IO) {
                            val tagged = prepareTaggedHandoffFile(
                                ctx, src, item.meta, suffix, item.coverFile)
                            saveToDownloads(ctx, tagged,
                                exportFileName(item.meta, suffix))
                        }
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    }
                }
                fun shareStem(src: File, suffix: String) {
                    scope.launch {
                        val tagged = withContext(Dispatchers.IO) {
                            prepareTaggedHandoffFile(
                                ctx, src, item.meta, suffix, item.coverFile)
                        }
                        shareFile(ctx, tagged,
                            exportFileName(item.meta, suffix).removeSuffix(".wav"))
                    }
                }
                AlertDialog(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(32.dp),
                    onDismissRequest = { libraryDetail = null },
                    title = { Text(item.title) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CoverThumb(item.coverFile, 72)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    if (item.meta.artist.isNotBlank())
                                        Text("Artista: ${item.meta.artist}",
                                            style = MaterialTheme.typography.bodyMedium)
                                    if (item.meta.album.isNotBlank())
                                        Text("Album: ${item.meta.album}",
                                            style = MaterialTheme.typography.bodyMedium)
                                    val extra = listOfNotNull(
                                        item.meta.year.takeIf { it.isNotBlank() }
                                            ?.let { "Anno $it" },
                                        item.meta.genre.takeIf { it.isNotBlank() },
                                        item.meta.track.takeIf { it.isNotBlank() }
                                            ?.let { "traccia $it" }).joinToString(" · ")
                                    if (extra.isNotBlank()) Text(extra,
                                        style = MaterialTheme.typography.bodySmall)
                                    Text("${fmtTime(item.durationMs)} · modello " +
                                        "${item.modelLabel} · " +
                                        fmtBytes(dirSizeBytes(item.dir)),
                                        style = MaterialTheme.typography.bodySmall)
                                    Text("Separata il ${fmtDate(item.dir.lastModified())}",
                                        style = MaterialTheme.typography.bodySmall)
                                    if (item.hasChoirs) Text(
                                        "Mantieni i cori: Base / Voce principale / Cori",
                                        style = MaterialTheme.typography.bodySmall)
                                    if (item.hasInstruments) Text(
                                        "Strumenti personale: batteria, basso, " +
                                            "altro, voce, chitarra, pianoforte",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            SuiteButton(onClick = { openMixer(1f, 0.25f, false) },
                                modifier = Modifier.fillMaxWidth()) {
                                Text("Apri mixer / rifai il mix")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SuiteOutlinedButton(onClick = {
                                    openMixer(1f, 0f, true, 0f, 0f)
                                }, modifier = Modifier.weight(1f)) {
                                    Text("▶ Solo base")
                                }
                                SuiteOutlinedButton(onClick = {
                                    openMixer(0f, 1f, true, 1f, 0f)
                                }, modifier = Modifier.weight(1f)) {
                                    Text(if (item.hasChoirs)
                                        "▶ Solo principale" else "▶ Solo voce")
                                }
                            }
                            if (item.hasChoirs) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SuiteOutlinedButton(onClick = {
                                        openMixer(1f, 0f, true, 0f, 1f)
                                    }, modifier = Modifier.weight(1f)) {
                                        Text("▶ Base + cori")
                                    }
                                    SuiteOutlinedButton(onClick = {
                                        openMixer(0f, 0f, true, 0f, 1f)
                                    }, modifier = Modifier.weight(1f)) {
                                        Text("▶ Solo cori")
                                    }
                                }
                            }
                            Text("Esporta in Download/VoceLibera (WAV con metadati)",
                                style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SuiteOutlinedButton(onClick = { exportStem(item.baseWav, "base") },
                                    modifier = Modifier.weight(1f)) { Text("Base") }
                                SuiteOutlinedButton(onClick = { exportStem(item.voceWav, "voce") },
                                    modifier = Modifier.weight(1f)) { Text("Voce") }
                                SuiteOutlinedButton(onClick = {
                                    scope.launch {
                                        val mix = withContext(Dispatchers.IO) {
                                            exportMixWav(item, 1f, 0.25f)
                                        }
                                        exportStem(mix, "mix karaoke")
                                    }
                                }, modifier = Modifier.weight(1f)) { Text("Mix") }
                            }
                            if (item.hasChoirs) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SuiteOutlinedButton(onClick = {
                                        exportStem(item.leadWav!!, "voce principale")
                                    }, modifier = Modifier.weight(1f)) {
                                        Text("Principale")
                                    }
                                    SuiteOutlinedButton(onClick = {
                                        exportStem(item.coriWav!!, "cori")
                                    }, modifier = Modifier.weight(1f)) { Text("Cori") }
                                    SuiteOutlinedButton(onClick = {
                                        scope.launch {
                                            val mix = withContext(Dispatchers.IO) {
                                                exportMixWav(item, 1f, 0f, 0f, 1f)
                                            }
                                            exportStem(mix, "base+cori")
                                        }
                                    }, modifier = Modifier.weight(1f)) {
                                        Text("Base+cori")
                                    }
                                }
                            }
                            if (item.hasInstruments) {
                                FlowRow(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                    verticalArrangement =
                                        Arrangement.spacedBy(8.dp)) {
                                    InstrumentStems.ALL.forEach { stem ->
                                        SuiteOutlinedButton(onClick = {
                                            exportStem(
                                                item.instrumentStems[stem.id]!!,
                                                stem.label.lowercase())
                                        }) { Text(stem.label) }
                                    }
                                }
                            }
                            Text("Condividi", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SuiteOutlinedButton(onClick = { shareStem(item.baseWav, "base") },
                                    modifier = Modifier.weight(1f)) { Text("Base") }
                                SuiteOutlinedButton(onClick = { shareStem(item.voceWav, "voce") },
                                    modifier = Modifier.weight(1f)) { Text("Voce") }
                                SuiteOutlinedButton(onClick = {
                                    scope.launch {
                                        val mix = withContext(Dispatchers.IO) {
                                            exportMixWav(item, 1f, 0.25f)
                                        }
                                        shareStem(mix, "mix karaoke")
                                    }
                                }, modifier = Modifier.weight(1f)) { Text("Mix") }
                            }
                            if (item.hasChoirs) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SuiteOutlinedButton(onClick = {
                                        shareStem(item.leadWav!!, "voce principale")
                                    }, modifier = Modifier.weight(1f)) {
                                        Text("Principale")
                                    }
                                    SuiteOutlinedButton(onClick = {
                                        shareStem(item.coriWav!!, "cori")
                                    }, modifier = Modifier.weight(1f)) { Text("Cori") }
                                }
                            }
                            if (item.hasInstruments) {
                                FlowRow(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                    verticalArrangement =
                                        Arrangement.spacedBy(8.dp)) {
                                    InstrumentStems.ALL.forEach { stem ->
                                        SuiteOutlinedButton(onClick = {
                                            shareStem(
                                                item.instrumentStems[stem.id]!!,
                                                stem.label.lowercase())
                                        }) {
                                            Text("Condividi " +
                                                stem.label.lowercase())
                                        }
                                    }
                                }
                            }
                            Text("Invia alle app della suite",
                                style = MaterialTheme.typography.titleSmall)
                            SuiteOutlinedButton(onClick = {
                                libraryDetail = null; libraryHandoff = item
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text(when { item.hasInstruments -> "Migliora uno stem in AudioLibera"; item.hasChoirs -> "Modifica in AudioLibera (base, voce, principale o cori)"; else -> "Modifica in AudioLibera (base o voce)" })
                            }
                            SuiteOutlinedButton(onClick = {
                                libraryDetail = null
                                launchKaraokeHandoff(ctx, scope, item) { f, t ->
                                    missingAppDialog = Triple(f, t, "VideoLibera")
                                }
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text("Crea video karaoke in VideoLibera")
                            }
                            SuiteOutlinedButton(onClick = {
                                libraryDetail = null
                                launchKaraokeHandoff(ctx, scope, item,
                                    PKG_KARAOKELIBERA, "KaraokeLibera") { f, t ->
                                    missingAppDialog = Triple(f, t, "KaraokeLibera")
                                }
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text("Canta in KaraokeLibera (live/TV)")
                            }
                            SuiteOutlinedButton(onClick = {
                                libraryDetail = null
                                launchSuiteHandoff(ctx, scope, item.voceWav,
                                    "${item.title} - voce",
                                    PKG_TRASCRIVILIBERA, "TrascriviLibera",
                                    item.meta, "voce", item.coverFile) { f, t ->
                                    missingAppDialog = Triple(f, t, "TrascriviLibera")
                                }
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text("Trascrivi la voce in TrascriviLibera")
                            }
                            SuiteOutlinedButton(onClick = {
                                libraryDetail = null; metaEditTarget = item
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text("Metadati (titolo, artista, album…)")
                            }
                            SuiteOutlinedButton(onClick = {
                                libraryDetail = null; libraryDelete = item
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Filled.Delete, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Elimina separazione")
                            }
                        }
                    },
                    confirmButton = {
                        SuiteTextButton(onClick = { libraryDetail = null }) {
                            Text("Chiudi")
                        }
                    },
                )
            }

            // Eliminazione con conferma e spazio liberato (v1.8.0).
            libraryDelete?.let { item ->
                AlertDialog(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(32.dp),
                    onDismissRequest = { libraryDelete = null },
                    title = { Text("Eliminare questa separazione?") },
                    text = {
                        Text("\"${item.title}\" (${fmtDate(item.dir.lastModified())})\n\n" +
                            "Base e voce salvate verranno cancellate e libererai " +
                            fmtBytes(dirSizeBytes(item.dir)) +
                            ". Per riaverle dovrai separare di nuovo la canzone. " +
                            "I file già esportati in Download non vengono toccati.")
                    },
                    confirmButton = {
                        SuiteTextButton(onClick = {
                            if (result?.dir == item.dir ||
                                MixerHub.result?.dir == item.dir) {
                                MixerHub.stop(ctx)
                                MixerHub.clearResultIf(item.dir)
                                if (result?.dir == item.dir) result = null
                            }
                            val ok = item.dir.deleteRecursively()
                            AppState.addLog(
                                "Libreria: eliminata \"${item.title}\" (ok=$ok)")
                            libraryDelete = null
                            library = scanLibrary(ctx)
                            Toast.makeText(ctx,
                                if (ok) "Separazione eliminata"
                                else "Eliminazione non riuscita, vedi registro",
                                Toast.LENGTH_LONG).show()
                        }) { Text("Elimina") }
                    },
                    dismissButton = {
                        SuiteTextButton(onClick = { libraryDelete = null }) {
                            Text("Annulla")
                        }
                    },
                )
            }

            // Scheda metadati dalla libreria
            metaEditTarget?.let { item ->
                MetaEditDialog(
                    initial = item.meta,
                    onDismiss = { metaEditTarget = null },
                    onSave = { edited ->
                        val updated = saveMeta(item, edited)
                        metaEditTarget = null
                        MixerHub.updateResult(updated)
                        if (result?.dir == updated.dir) result = updated
                        library = scanLibrary(ctx)
                        Toast.makeText(ctx, "Metadati salvati",
                            Toast.LENGTH_SHORT).show()
                    },
                )
            }

            // Scelta stem dalla libreria per AudioLibera
            libraryHandoff?.let { item ->
                AlertDialog(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(32.dp),
                    onDismissRequest = { libraryHandoff = null },
                    title = { Text("Modifica in AudioLibera") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Cosa vuoi aprire nell'editor per \"${item.title}\"?")
                            if (item.hasInstruments) {
                                Text("Lo stem torna in VoceLibera come " +
                                    "nuova versione, originale preservato.",
                                    style = MaterialTheme.typography.bodySmall)
                                InstrumentStems.ALL.forEach { stem ->
                                    SuiteOutlinedButton(onClick = {
                                        libraryHandoff = null
                                        launchSuiteHandoff(ctx, scope,
                                            item.instrumentStems[stem.id]!!,
                                            "${item.title} - " +
                                                stem.label.lowercase(),
                                            PKG_AUDIOLIBERA, "AudioLibera",
                                            item.meta,
                                            stem.label.lowercase(),
                                            item.coverFile,
                                            stemId = stem.id,
                                            stemLabel = stem.label,
                                            projectToken = item.dir.name)
                                        { f, t ->
                                            missingAppDialog =
                                                Triple(f, t, "AudioLibera")
                                        }
                                    }) {
                                        Text("Migliora ${stem.label.lowercase()}")
                                    }
                                }
                            }
                            if (item.hasChoirs) {
                                SuiteOutlinedButton(onClick = {
                                    libraryHandoff = null
                                    launchSuiteHandoff(ctx, scope, item.leadWav!!,
                                        "${item.title} - voce principale",
                                        PKG_AUDIOLIBERA, "AudioLibera",
                                        item.meta, "voce principale",
                                        item.coverFile) { f, t ->
                                        missingAppDialog = Triple(f, t, "AudioLibera")
                                    }
                                }) { Text("Voce principale") }
                                SuiteOutlinedButton(onClick = {
                                    libraryHandoff = null
                                    launchSuiteHandoff(ctx, scope, item.coriWav!!,
                                        "${item.title} - cori",
                                        PKG_AUDIOLIBERA, "AudioLibera",
                                        item.meta, "cori", item.coverFile) { f, t ->
                                        missingAppDialog = Triple(f, t, "AudioLibera")
                                    }
                                }) { Text("Cori") }
                            }
                        }
                    },
                    confirmButton = {
                        SuiteTextButton(onClick = {
                            libraryHandoff = null
                            launchSuiteHandoff(ctx, scope, item.baseWav,
                                "${item.title} - base",
                                PKG_AUDIOLIBERA, "AudioLibera",
                                item.meta, "base", item.coverFile) { f, t ->
                                missingAppDialog = Triple(f, t, "AudioLibera")
                            }
                        }) { Text("Base") }
                    },
                    dismissButton = {
                        Row {
                            SuiteTextButton(onClick = {
                                libraryHandoff = null
                                launchSuiteHandoff(ctx, scope, item.voceWav,
                                    "${item.title} - voce",
                                    PKG_AUDIOLIBERA, "AudioLibera",
                                    item.meta, "voce", item.coverFile) { f, t ->
                                    missingAppDialog = Triple(f, t, "AudioLibera")
                                }
                            }) { Text("Voce") }
                            SuiteTextButton(onClick = { libraryHandoff = null }) {
                                Text("Annulla")
                            }
                        }
                    },
                )
            }

            // App suite di destinazione non installata: messaggio chiaro e
            // alternativa condivisione normale, nessun crash.
            missingAppDialog?.let { (file, title, appName) ->
                AlertDialog(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(32.dp),
                    onDismissRequest = { missingAppDialog = null },
                    title = { Text("$appName non installata") },
                    text = {
                        Text("Per aprire \"$title\" direttamente serve $appName, " +
                            "che non risulta installata. La trovi in Aspetto → " +
                            "Le tue app. Intanto puoi condividere il file con " +
                            "un'altra app.")
                    },
                    confirmButton = {
                        SuiteTextButton(onClick = {
                            missingAppDialog = null
                            AppState.addLog("Suite: ripiego condivisione normale per \"$title\"")
                            shareFile(ctx, file, title)
                        }) { Text("Condividi normalmente") }
                    },
                    dismissButton = {
                        SuiteTextButton(onClick = { missingAppDialog = null }) {
                            Text("Chiudi")
                        }
                    },
                )
            }
        }
    }
}

/** Stepper chiaro -/+ con reset: testi mai tagliati, target grandi. */
@Composable
private fun StepperRow(label: String, valueText: String,
                       onMinus: () -> Unit, onPlus: () -> Unit,
                       onReset: () -> Unit, minusEnabled: Boolean = true,
                       plusEnabled: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteOutlinedButton(onClick = onMinus, enabled = minusEnabled,
                modifier = Modifier.weight(1f)) {
                Text("−", fontSize = 20.sp, maxLines = 1)
            }
            Text(valueText, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1.4f), maxLines = 2)
            SuiteOutlinedButton(onClick = onPlus, enabled = plusEnabled,
                modifier = Modifier.weight(1f)) {
                Text("+", fontSize = 20.sp, maxLines = 1)
            }
            SuiteOutlinedButton(onClick = onReset,
                modifier = Modifier.weight(1.2f)) {
                Text("Reset", maxLines = 1, softWrap = false)
            }
        }
    }
}


/** Controllo stem mixer: volume + mute/solo, etichette intere. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StemControl(
    label: String,
    gain: Float,
    muted: Boolean,
    solo: Boolean,
    onGain: (Float) -> Unit,
    onMute: () -> Unit,
    onSolo: () -> Unit,
    maxGain: Float = 1f,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$label ${(gain * 100).toInt()}%",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f))
            SuiteFilterChip(selected = muted, onClick = onMute,
                label = { SingleLineLabel("Mute") })
            Spacer(Modifier.width(6.dp))
            SuiteFilterChip(selected = solo, onClick = onSolo,
                label = { SingleLineLabel("Solo") })
        }
        Slider(value = gain, onValueChange = onGain, valueRange = 0f..maxGain)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MixerCard(
    result: SongResult, player: MixerPlayer,
    onMetaSaved: (SongResult) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isPlaying by player.isPlaying.collectAsState()
    val isPaused by player.paused.collectAsState()
    val sessionActive by player.active.collectAsState()
    val position by player.positionMs.collectAsState()
    val duration by player.durationMs.collectAsState()
    val voiceGain by player.voiceGain.collectAsState()
    val baseGain by player.baseGain.collectAsState()
    val leadGain by player.leadGain.collectAsState()
    val coriGain by player.coriGain.collectAsState()
    val mutedStems by player.mutedStems.collectAsState()
    val soloStems by player.soloStems.collectAsState()
    val instrumentGains by player.instrumentGains.collectAsState()
    val instrumentMuted by player.instrumentMuted.collectAsState()
    val instrumentSolo by player.instrumentSolo.collectAsState()
    val loopA by player.loopA.collectAsState()
    val loopB by player.loopB.collectAsState()
    val semitones by player.semitones.collectAsState()
    val tempoPct by player.tempoPercent.collectAsState()
    val playerError by player.error.collectAsState()
    val effGains = ChoirLogic.Gains(baseGain, voiceGain, leadGain, coriGain)
    fun eff(stem: ChoirLogic.Stem) =
        ChoirLogic.effectiveGain(stem, effGains, mutedStems, soloStems)
    fun currentMix(): File = if (result.hasInstruments)
        exportInstrumentMixWav(result, instrumentGains,
            instrumentMuted, instrumentSolo)
    else exportMixWav(
        result,
        eff(ChoirLogic.Stem.BASE),
        if (result.hasChoirs) 0f else eff(ChoirLogic.Stem.VOCE),
        eff(ChoirLogic.Stem.LEAD), eff(ChoirLogic.Stem.CORI))
    // Tonalità/tempo ricordati per questo brano.
    LaunchedEffect(result.dir.absolutePath) {
        val (st, tp) = PitchTempoPrefs.get(ctx, result.dir.name)
        player.setPitchTempo(st, tp)
        if (st != 0 || tp != 100) AppState.addLog(
            "Mixer: ripristino tonalità/tempo salvati per \"${result.title}\" " +
                "(${if (st > 0) "+" else ""}$st st, $tp%)")
    }
    fun applyPitchTempo(st: Int, tp: Int) {
        player.setPitchTempo(st, tp)
        PitchTempoPrefs.set(ctx, result.dir.name,
            player.semitones.value, player.tempoPercent.value)
    }
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }
    var seeking by remember { mutableStateOf<Float?>(null) }
    var missingAppDialog by remember { mutableStateOf<Triple<File, String, String>?>(null) }
    var showMetaEdit by remember { mutableStateOf(false) }
    val audioLiberaInstalled = remember { isSuiteAppInstalled(ctx, PKG_AUDIOLIBERA) }
    val trascriviInstalled = remember { isSuiteAppInstalled(ctx, PKG_TRASCRIVILIBERA) }

    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(32.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Mixer karaoke", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverThumb(result.coverFile, 64)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(result.title, style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold)
                    val detail = result.meta.detailLine()
                    if (detail.isNotBlank()) Text(detail,
                        style = MaterialTheme.typography.bodySmall)
                    if (result.elapsedMs > 0) {
                        Text("Separata in ${result.elapsedMs / 1000}s · modello ${result.modelLabel}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            SuiteOutlinedButton(onClick = { showMetaEdit = true }) {
                Icon(Icons.Filled.Edit, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Metadati (titolo, artista, album…)")
            }
            if (showMetaEdit) {
                MetaEditDialog(
                    initial = result.meta,
                    onDismiss = { showMetaEdit = false },
                    onSave = { edited ->
                        showMetaEdit = false
                        onMetaSaved(saveMeta(result, edited))
                        Toast.makeText(ctx, "Metadati salvati",
                            Toast.LENGTH_SHORT).show()
                    },
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                SuiteButton(
                    onClick = {
                        if (isPlaying) MixerHub.pause()
                        else {
                            if (needsNotifPermission(ctx)) {
                                notifPermission.launch(
                                    Manifest.permission.POST_NOTIFICATIONS)
                            }
                            MixerHub.play(ctx)
                        }
                    },
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "Pausa" else "Riproduci")
                    Spacer(Modifier.width(6.dp))
                    Text(if (isPlaying) "Pausa" else "Ascolta")
                }
                Spacer(Modifier.width(12.dp))
                Text("${fmtTime(seeking?.toLong() ?: position)} / ${fmtTime(duration)}",
                    style = MaterialTheme.typography.bodyMedium)
            }
            if (sessionActive) Text(
                if (isPlaying)
                    "▶ Riproduzione in background: puoi uscire dall'app, " +
                        "controlli in notifica, schermata di blocco e cuffie."
                else if (isPaused)
                    "⏸ In pausa: riprendi da qui, dalla notifica o dalle " +
                        "cuffie. Dopo 5 minuti di pausa il servizio si " +
                        "chiude conservando la posizione."
                else "",
                style = MaterialTheme.typography.bodySmall)
            Slider(
                value = (seeking ?: position.toFloat()),
                onValueChange = { seeking = it },
                onValueChangeFinished = {
                    seeking?.let { player.seekTo(it.toLong()) }
                    seeking = null
                },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
            )

            // Preset e stem: due tracce nei progetti vecchi, tre
            // tracce Base / Voce principale / Cori con Mantieni i cori.
            if (result.hasInstruments) {
                Text("Strumenti · build personale: sei stem sincronizzati. " +
                    "Alzare molto uno stem debole alza anche artefatti e " +
                    "residui degli altri strumenti.",
                    style = MaterialTheme.typography.bodySmall)
                ChipScrollRow {
                    InstrumentStems.PRESETS.forEach { preset ->
                        SuiteFilterChip(
                            selected = instrumentGains == preset.gains &&
                                instrumentMuted.isEmpty() &&
                                instrumentSolo.isEmpty(),
                            onClick = { player.applyInstrumentPreset(preset) },
                            label = { CompactChipLabel(preset.label) })
                    }
                }
                InstrumentStems.ALL.forEach { stem ->
                    val version = InstrumentStems.currentVersion(
                        result.dir, stem)
                    StemControl(
                        stem.label + if (version > 1) " · v$version" else "",
                        instrumentGains[stem.id] ?: 1f,
                        stem.id in instrumentMuted,
                        stem.id in instrumentSolo,
                        { player.setInstrumentGain(stem.id, it) },
                        { player.toggleInstrumentMute(stem.id) },
                        { player.toggleInstrumentSolo(stem.id) },
                        maxGain = 2f)
                }
            } else if (result.hasChoirs) {
                Text("Mantieni i cori (sperimentale): canta la voce " +
                    "principale sopra base + cori, oppure regola le tre " +
                    "tracce. Non è cantante 1 / cantante 2.",
                    style = MaterialTheme.typography.bodySmall)
                ChipScrollRow {
                    ChoirLogic.Preset.entries.forEach { preset ->
                        SuiteFilterChip(
                            selected = baseGain == preset.gains.base &&
                                leadGain == preset.gains.lead &&
                                coriGain == preset.gains.cori &&
                                mutedStems.isEmpty() && soloStems.isEmpty(),
                            onClick = { player.applyPreset(preset) },
                            label = { CompactChipLabel(preset.label) })
                    }
                }
                StemControl("Base", baseGain,
                    ChoirLogic.Stem.BASE in mutedStems,
                    ChoirLogic.Stem.BASE in soloStems,
                    { player.baseGain.value = it },
                    { player.toggleMute(ChoirLogic.Stem.BASE) },
                    { player.toggleSolo(ChoirLogic.Stem.BASE) })
                StemControl("Voce principale", leadGain,
                    ChoirLogic.Stem.LEAD in mutedStems,
                    ChoirLogic.Stem.LEAD in soloStems,
                    { player.leadGain.value = it },
                    { player.toggleMute(ChoirLogic.Stem.LEAD) },
                    { player.toggleSolo(ChoirLogic.Stem.LEAD) })
                StemControl("Cori / seconde voci", coriGain,
                    ChoirLogic.Stem.CORI in mutedStems,
                    ChoirLogic.Stem.CORI in soloStems,
                    { player.coriGain.value = it },
                    { player.toggleMute(ChoirLogic.Stem.CORI) },
                    { player.toggleSolo(ChoirLogic.Stem.CORI) })
            } else {
                ChipScrollRow {
                    SuiteFilterChip(
                        selected = voiceGain == 0f && baseGain == 1f,
                        onClick = { player.voiceGain.value = 0f; player.baseGain.value = 1f },
                        label = { CompactChipLabel("🎤 Karaoke") })
                    SuiteFilterChip(
                        selected = voiceGain == 0.25f && baseGain == 1f,
                        onClick = { player.voiceGain.value = 0.25f; player.baseGain.value = 1f },
                        label = { CompactChipLabel("Voce guida") })
                    SuiteFilterChip(
                        selected = voiceGain == 1f && baseGain == 1f,
                        onClick = { player.voiceGain.value = 1f; player.baseGain.value = 1f },
                        label = { CompactChipLabel("Originale") })
                    SuiteFilterChip(
                        selected = voiceGain == 1f && baseGain == 0f,
                        onClick = { player.voiceGain.value = 1f; player.baseGain.value = 0f },
                        label = { CompactChipLabel("Solo voce") })
                }
                StemControl("Voce", voiceGain,
                    ChoirLogic.Stem.VOCE in mutedStems,
                    ChoirLogic.Stem.VOCE in soloStems,
                    { player.voiceGain.value = it },
                    { player.toggleMute(ChoirLogic.Stem.VOCE) },
                    { player.toggleSolo(ChoirLogic.Stem.VOCE) })
                StemControl("Base", baseGain,
                    ChoirLogic.Stem.BASE in mutedStems,
                    ChoirLogic.Stem.BASE in soloStems,
                    { player.baseGain.value = it },
                    { player.toggleMute(ChoirLogic.Stem.BASE) },
                    { player.toggleSolo(ChoirLogic.Stem.BASE) })
            }

            // Loop A-B per esercitarsi
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Repeat, contentDescription = null)
                SuiteOutlinedButton(onClick = { player.setLoopA() }) {
                    Text("A" + (loopA?.let { " ${fmtTime(it)}" } ?: ""))
                }
                SuiteOutlinedButton(onClick = { player.setLoopB() }) {
                    Text("B" + (loopB?.let { " ${fmtTime(it)}" } ?: ""))
                }
                if (loopA != null || loopB != null) {
                    SuiteOutlinedButton(onClick = { player.clearLoop() }) { Text("Via loop") }
                }
            }
            Text("Loop A–B: segna inizio e fine del passaggio da provare.",
                style = MaterialTheme.typography.bodySmall)

            // Tonalità e tempo in tempo reale (Fase 2)
            Text("Tonalità e tempo", style = MaterialTheme.typography.titleMedium)
            Text("Applicati in ascolto a base e voce guida insieme. " +
                "Latenza circa 60 ms: cambiando valore in riproduzione " +
                "c'è una breve ripresa. La scelta è ricordata per questo brano.",
                style = MaterialTheme.typography.bodySmall)
            StepperRow("Tonalità (semitoni, −12…+12)",
                (if (semitones > 0) "+" else "") + "$semitones st",
                onMinus = { applyPitchTempo(semitones - 1, tempoPct) },
                onPlus = { applyPitchTempo(semitones + 1, tempoPct) },
                onReset = { applyPitchTempo(0, tempoPct) },
                minusEnabled = semitones > -12, plusEnabled = semitones < 12)
            StepperRow("Tempo (50%…150%, 100% = originale)",
                "$tempoPct%" + if (tempoPct != 100)
                    " (${if (tempoPct > 100) "+" else ""}${tempoPct - 100}%)" else "",
                onMinus = { applyPitchTempo(semitones, tempoPct - 5) },
                onPlus = { applyPitchTempo(semitones, tempoPct + 5) },
                onReset = { applyPitchTempo(semitones, 100) },
                minusEnabled = tempoPct > 50, plusEnabled = tempoPct < 150)
            if (tempoPct != 100 && duration > 0) Text(
                "Durata reale a questo tempo: " +
                    fmtTime(duration * 100 / tempoPct) +
                    " (posizione e loop restano in tempo originale).",
                style = MaterialTheme.typography.bodySmall)
            if (kotlin.math.abs(semitones) >= 7) Text(
                "⚠ Oltre ±7 semitoni gli artefatti si sentono (grana, " +
                    "formante spostato sulla voce guida).",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
            playerError?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium)
            }

            // Schema B dichiarato (mixer = contenuto dominante):
            // transport, seek, preset e stem sopra restano sempre
            // visibili e grandi; il lungo blocco export/condivisione/
            // invii suite sotto e' collassabile chiuso di default.
            // Nessuna azione rimossa: "Mostra" le apre tutte.
            CollapsibleSection("Esporta, condividi e invia alla suite") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Export WAV con metadati (v1.7.0): LIST INFO + chunk id3 con
            // copertina, nome "Artista - Titolo (base).wav". Export solo
            // WAV in questa app (niente FLAC/MP3): dichiarato qui e in Info.
            Text("Esporta (WAV con metadati)", style = MaterialTheme.typography.titleMedium)
            Text("I file esportati portano titolo, artista, album, anno, " +
                "traccia e genere nei tag WAV (LIST INFO + id3) e la " +
                "copertina nel chunk id3: la leggono ffprobe e molti " +
                "player desktop, alcuni player Android la ignorano.",
                style = MaterialTheme.typography.bodySmall)
            fun exportTagged(src: File, suffix: String) {
                scope.launch {
                    val msg = withContext(Dispatchers.IO) {
                        val tagged = prepareTaggedHandoffFile(
                            ctx, src, result.meta, suffix, result.coverFile)
                        saveToDownloads(ctx, tagged,
                            exportFileName(result.meta, suffix))
                    }
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                }
            }
            fun shareTagged(src: File, suffix: String) {
                scope.launch {
                    val tagged = withContext(Dispatchers.IO) {
                        prepareTaggedHandoffFile(
                            ctx, src, result.meta, suffix, result.coverFile)
                    }
                    shareFile(ctx, tagged, exportFileName(result.meta, suffix)
                        .removeSuffix(".wav"))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SuiteOutlinedButton(onClick = { exportTagged(result.baseWav, "base") }) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp)); Text("Base")
                }
                SuiteOutlinedButton(onClick = { exportTagged(result.voceWav, "voce") }) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp)); Text("Voce")
                }
                if (result.hasChoirs) {
                    SuiteOutlinedButton(onClick = {
                        exportTagged(result.leadWav!!, "voce principale")
                    }) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp)); Text("Voce principale")
                    }
                    SuiteOutlinedButton(onClick = {
                        exportTagged(result.coriWav!!, "cori")
                    }) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp)); Text("Cori")
                    }
                    SuiteOutlinedButton(onClick = {
                        scope.launch {
                            val mix = withContext(Dispatchers.IO) {
                                exportMixWav(result, 1f, 0f, 0f, 1f)
                            }
                            exportTagged(mix, "base+cori")
                        }
                    }) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp)); Text("Base + cori")
                    }
                }
                if (result.hasInstruments) {
                    InstrumentStems.ALL.forEach { stem ->
                        SuiteOutlinedButton(onClick = {
                            exportTagged(
                                result.instrumentStems[stem.id]!!,
                                stem.label.lowercase())
                        }) {
                            Icon(Icons.Filled.Download,
                                contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stem.label)
                        }
                    }
                }
                if (result.hasInstruments) {
                    InstrumentStems.ALL.forEach { stem ->
                        SuiteOutlinedButton(onClick = {
                            launchSuiteHandoff(ctx, scope,
                                result.instrumentStems[stem.id]!!,
                                "${result.title} - ${stem.label.lowercase()}",
                                PKG_AUDIOLIBERA, "AudioLibera",
                                result.meta, stem.label.lowercase(),
                                result.coverFile,
                                stemId = stem.id, stemLabel = stem.label,
                                projectToken = result.dir.name) { f, t ->
                                missingAppDialog =
                                    Triple(f, t, "AudioLibera")
                            }
                        }) { Text("Migliora ${stem.label.lowercase()}") }
                    }
                }
                SuiteOutlinedButton(onClick = {
                    scope.launch {
                        val mix = withContext(Dispatchers.IO) { currentMix() }
                        exportTagged(mix, "mix karaoke")
                    }
                }) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp)); Text("Mix")
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SuiteOutlinedButton(onClick = { shareTagged(result.baseWav, "base") }) {
                    Icon(Icons.Filled.Share, contentDescription = null)
                    Spacer(Modifier.width(6.dp)); Text("Condividi base")
                }
                SuiteOutlinedButton(onClick = { shareTagged(result.voceWav, "voce") }) {
                    Icon(Icons.Filled.Share, contentDescription = null)
                    Spacer(Modifier.width(6.dp)); Text("Condividi voce")
                }
                if (result.hasChoirs) {
                    SuiteOutlinedButton(onClick = {
                        shareTagged(result.leadWav!!, "voce principale")
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Spacer(Modifier.width(6.dp)); Text("Condividi principale")
                    }
                    SuiteOutlinedButton(onClick = {
                        shareTagged(result.coriWav!!, "cori")
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Spacer(Modifier.width(6.dp)); Text("Condividi cori")
                    }
                }
                if (result.hasInstruments) {
                    InstrumentStems.ALL.forEach { stem ->
                        SuiteOutlinedButton(onClick = {
                            shareTagged(result.instrumentStems[stem.id]!!,
                                stem.label.lowercase())
                        }) {
                            Icon(Icons.Filled.Share,
                                contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Condividi ${stem.label.lowercase()}")
                        }
                    }
                }
            }

            // Interconnessione suite (v1.3): invio diretto ad AudioLibera
            // (modifica) e TrascriviLibera (trascrizione della voce).
            Text("Modifica in AudioLibera", style = MaterialTheme.typography.titleMedium)
            Text(
                if (audioLiberaInstalled)
                    "Apri voce, base o mix corrente direttamente nell'editor " +
                        "audio della suite, senza passare dai file."
                else
                    "AudioLibera non è installata: la trovi in Aspetto → Le tue " +
                        "app. Toccando un pulsante puoi comunque condividere il file.",
                style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SuiteButton(onClick = {
                    launchSuiteHandoff(ctx, scope, result.baseWav,
                        "${result.title} - base",
                        PKG_AUDIOLIBERA, "AudioLibera",
                        result.meta, "base", result.coverFile) { f, t ->
                        missingAppDialog = Triple(f, t, "AudioLibera")
                    }
                }) {
                    Icon(Icons.Filled.Edit, contentDescription = null)
                    Spacer(Modifier.width(6.dp)); Text("Base")
                }
                SuiteOutlinedButton(onClick = {
                    launchSuiteHandoff(ctx, scope, result.voceWav,
                        "${result.title} - voce",
                        PKG_AUDIOLIBERA, "AudioLibera",
                        result.meta, "voce", result.coverFile) { f, t ->
                        missingAppDialog = Triple(f, t, "AudioLibera")
                    }
                }) { Text("Voce") }
                if (result.hasChoirs) {
                    SuiteOutlinedButton(onClick = {
                        launchSuiteHandoff(ctx, scope, result.leadWav!!,
                            "${result.title} - voce principale",
                            PKG_AUDIOLIBERA, "AudioLibera",
                            result.meta, "voce principale", result.coverFile) { f, t ->
                            missingAppDialog = Triple(f, t, "AudioLibera")
                        }
                    }) { Text("Voce principale") }
                    SuiteOutlinedButton(onClick = {
                        launchSuiteHandoff(ctx, scope, result.coriWav!!,
                            "${result.title} - cori",
                            PKG_AUDIOLIBERA, "AudioLibera",
                            result.meta, "cori", result.coverFile) { f, t ->
                            missingAppDialog = Triple(f, t, "AudioLibera")
                        }
                    }) { Text("Cori") }
                }
                if (result.hasInstruments) {
                    InstrumentStems.ALL.forEach { stem ->
                        SuiteOutlinedButton(onClick = {
                            launchSuiteHandoff(ctx, scope,
                                result.instrumentStems[stem.id]!!,
                                "${result.title} - ${stem.label.lowercase()}",
                                PKG_AUDIOLIBERA, "AudioLibera",
                                result.meta, stem.label.lowercase(),
                                result.coverFile,
                                stemId = stem.id, stemLabel = stem.label,
                                projectToken = result.dir.name) { f, t ->
                                missingAppDialog =
                                    Triple(f, t, "AudioLibera")
                            }
                        }) { Text("Migliora ${stem.label.lowercase()}") }
                    }
                }
                SuiteOutlinedButton(onClick = {
                    scope.launch {
                        val mix = withContext(Dispatchers.IO) { currentMix() }
                        launchSuiteHandoff(ctx, scope, mix,
                            "${result.title} - mix karaoke",
                            PKG_AUDIOLIBERA, "AudioLibera",
                            result.meta, "mix karaoke", result.coverFile) { f, t ->
                            missingAppDialog = Triple(f, t, "AudioLibera")
                        }
                    }
                }) { Text("Mix corrente") }
            }
            SuiteOutlinedButton(onClick = {
                launchSuiteHandoff(ctx, scope, result.voceWav,
                    "${result.title} - voce",
                    PKG_TRASCRIVILIBERA, "TrascriviLibera",
                    result.meta, "voce", result.coverFile) { f, t ->
                    missingAppDialog = Triple(f, t, "TrascriviLibera")
                }
            }) {
                Icon(Icons.Filled.Mic, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (trascriviInstalled) "Trascrivi la voce in TrascriviLibera"
                    else "Trascrivi la voce (TrascriviLibera non installata)")
            }
            SuiteButton(onClick = {
                launchKaraokeHandoff(ctx, scope, result) { f, t ->
                    missingAppDialog = Triple(f, t, "VideoLibera")
                }
            }) {
                Icon(Icons.Filled.Movie, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Crea video karaoke in VideoLibera")
            }
            Text(
                (if (result.hasChoirs) "Manda base+cori e voce principale a VideoLibera: cerca il testo " else "Manda base e voce guida a VideoLibera: cerca il testo ") +
                    "sincronizzato e crea il video karaoke.",
                style = MaterialTheme.typography.bodySmall)
            SuiteButton(onClick = {
                launchKaraokeHandoff(ctx, scope, result,
                    PKG_KARAOKELIBERA, "KaraokeLibera") { f, t ->
                    missingAppDialog = Triple(f, t, "KaraokeLibera")
                }
            }) {
                Icon(Icons.Filled.Mic, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Canta in KaraokeLibera (live/TV)")
            }
            Text(
                (if (result.hasChoirs) "Manda base+cori e voce principale a KaraokeLibera: serata live con " else "Manda base e voce guida a KaraokeLibera: serata live con ") +
                    "coda cantanti, tonalità per cantante, microfono e TV.",
                style = MaterialTheme.typography.bodySmall)

            }
            }
            missingAppDialog?.let { (file, title, appName) ->
                AlertDialog(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(32.dp),
                    onDismissRequest = { missingAppDialog = null },
                    title = { Text("$appName non installata") },
                    text = {
                        Text("Per aprire \"$title\" direttamente serve $appName, " +
                            "che non risulta installata. La trovi in Aspetto → " +
                            "Le tue app. Intanto puoi condividere il file con " +
                            "un'altra app.")
                    },
                    confirmButton = {
                        SuiteTextButton(onClick = {
                            missingAppDialog = null
                            AppState.addLog("Suite: ripiego condivisione normale per \"$title\"")
                            shareFile(ctx, file, title)
                        }) { Text("Condividi normalmente") }
                    },
                    dismissButton = {
                        SuiteTextButton(onClick = { missingAppDialog = null }) {
                            Text("Chiudi")
                        }
                    },
                )
            }
        }
    }
}
