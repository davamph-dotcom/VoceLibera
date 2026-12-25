package com.davide.vocelibera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.davide.vocelibera.audio.ChoirLogic
import com.davide.vocelibera.audio.InstrumentEngine
import com.davide.vocelibera.audio.InstrumentModel
import com.davide.vocelibera.audio.InstrumentStems
import com.davide.vocelibera.audio.MdxEngine
import com.davide.vocelibera.audio.Models
import com.davide.vocelibera.audio.TARGET_SR
import com.davide.vocelibera.audio.decodeToRaw44100
import com.davide.vocelibera.meta.MetaReader
import com.davide.vocelibera.perf.PerformanceMonitor
import com.davide.vocelibera.meta.metaToJson
import com.davide.vocelibera.remote.RemoteActiveState
import com.davide.vocelibera.remote.RemoteClient
import com.davide.vocelibera.remote.RemotePrefs
import com.davide.vocelibera.remote.remoteEngineLabel
import com.davide.vocelibera.remote.remoteSelectionNotice
import com.davide.vocelibera.remote.selectRemoteServer
import android.provider.OpenableColumns
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * Separazione in foreground service: continua anche cambiando schermata,
 * con notifica di avanzamento e pulsante Annulla.
 */
class SeparationService : Service() {
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                AppState.cancelRequested = true
                AppState.addLog("Annullamento richiesto…")
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val uri = intent.getStringExtra(EXTRA_URI)?.let { Uri.parse(it) }
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Canzone"
                val modelId = intent.getStringExtra(EXTRA_MODEL) ?: "rapido"
                val remote = intent.getBooleanExtra(EXTRA_REMOTE, false)
                val keepChoirs = intent.getBooleanExtra(EXTRA_KEEP_CHOIRS, false)
                val instruments = intent.getBooleanExtra(EXTRA_INSTRUMENTS, false)
                if (uri == null) { stopSelf(); return START_NOT_STICKY }
                startForeground(NOTIF_ID, notification("Preparazione…", 0f))
                if (remote) runRemoteSeparation(uri, title, modelId, keepChoirs, instruments)
                else runSeparation(uri, title, modelId, keepChoirs, instruments)
            }
        }
        return START_NOT_STICKY
    }

    private fun runSeparation(uri: Uri, title: String, modelId: String, keepChoirs: Boolean = false, instruments: Boolean = false) {
        if (job?.isActive == true) return
        AppState.cancelRequested = false
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoceLibera:separazione")
            .apply { setReferenceCounted(false); acquire(60 * 60 * 1000L) }

        AppState.localSeparationRunning.value = true
        job = CoroutineScope(Dispatchers.Default).launch {
            val spec = Models.byId(modelId)
            PerformanceMonitor.start(
                this@SeparationService, "separazione locale",
                EnginePrefs.get(this@SeparationService, spec.id).label)
            try {
                val modelFile = Models.file(this@SeparationService, spec)
                if (!Models.isDownloaded(this@SeparationService, spec)) {
                    throw IllegalStateException("Modello ${spec.label} non scaricato.")
                }
                if (instruments && !Edition.PERSONAL) {
                    throw IllegalStateException(
                        "Strumenti è disponibile solo nella build personale.")
                }
                if (instruments &&
                    !InstrumentModel.isDownloaded(this@SeparationService)) {
                    throw IllegalStateException(
                        "Modello Strumenti non scaricato: scaricalo in " +
                            "Motore/Server (136 MB, licenza personale) " +
                            "oppure disattiva Strumenti.")
                }
                if (keepChoirs &&
                    !Models.isDownloaded(this@SeparationService, Models.CORI)) {
                    throw IllegalStateException(
                        "Modello Cori non scaricato: scaricalo in " +
                            "Motore/Server oppure disattiva Mantieni i cori.")
                }
                val stamp = System.currentTimeMillis()
                val safeTitle = title.replace(Regex("[^A-Za-z0-9À-ÿ _-]"), "").trim()
                    .ifBlank { "Canzone" }.take(60)
                val outDir = File(filesDir, "separations/${stamp}_$safeTitle").apply { mkdirs() }
                File(outDir, "titolo.txt").writeText(safeTitle)
                File(outDir, "modello.txt").writeText(
                    if (instruments) "Strumenti personale HTDemucs 6s"
                    else spec.label + if (keepChoirs) " + Cori" else "")

                // Metadati sorgente (v1.7.0): tag del file o fallback
                // "Artista - Titolo" dal nome; persistiti nella cartella
                // separazione (meta.json + cover) per libreria/export/handoff.
                val metaWithCover = MetaReader.readFromUri(
                    this@SeparationService, uri, title)
                val meta = metaWithCover.meta
                runCatching {
                    File(outDir, "meta.json").writeText(metaToJson(meta))
                }.onFailure {
                    AppState.addLog("Metadati non salvati: ${it.message}")
                }
                val coverFile = MetaReader.saveCover(
                    outDir, metaWithCover.cover, metaWithCover.coverMime)
                AppState.addLog(
                    "Metadati (${metaWithCover.source}): " +
                        "${meta.displayTitle().ifBlank { safeTitle }}" +
                        (meta.detailLine().takeIf { it.isNotBlank() }
                            ?.let { " · $it" } ?: "") +
                        if (coverFile != null) " · copertina sì" else " · copertina no")
                val displayTitle = meta.displayTitle().ifBlank { safeTitle }

                AppState.addLog("Decodifica audio: $safeTitle")
                update("Decodifica audio…", 0.02f)
                AppState.work.value = WorkState.Running(0.02f, "Decodifica audio…")
                val rawMix = File(outDir, "mix.raw")
                val frames = decodeToRaw44100(
                    this@SeparationService, uri, rawMix,
                    onProgress = { p ->
                        AppState.work.value =
                            WorkState.Running(0.02f + p * 0.08f, "Decodifica audio…")
                    },
                    isCancelled = { AppState.cancelRequested },
                )
                val durationMs = frames * 1000 / TARGET_SR
                AppState.addLog(
                    "Audio pronto: ${durationMs / 1000}s, modello ${spec.label} (${spec.fileName})" +
                        if (keepChoirs)
                            " + Mantieni i cori sperimentale " +
                                "(${Models.CORI.fileName}, SHA-256 " +
                                "${Models.CORI.sha256.take(12)}…, " +
                                "n_fft ${Models.CORI.nFft}, dim_f ${Models.CORI.dimF}, " +
                                "dim_t ${Models.CORI.dimT}, comp ${Models.CORI.compensate})"
                        else "")

                if (instruments) {
                    PerformanceMonitor.setEngine(
                        "HTDemucs 6s CPU 2 thread, graph-opt OFF")
                    AppState.addLog(
                        "Strumenti personale: 6 stem, modello scaricato " +
                            "separatamente, ${InstrumentModel.LICENSE_NOTICE}")
                    val result = InstrumentEngine.separate(
                        rawMix = rawMix, frames = frames,
                        modelFile = InstrumentModel.file(this@SeparationService),
                        outDir = outDir,
                        onProgress = { p, label ->
                            val overall = 0.10f + p * 0.90f
                            AppState.work.value =
                                WorkState.Running(overall, label)
                            update(label, overall)
                        },
                        isCancelled = { AppState.cancelRequested },
                        onBlock = { done, total, elapsed ->
                            PerformanceMonitor.updateBlock(done, total, elapsed)
                        },
                    )
                    AppState.addLog(
                        "Strumenti completati in ${result.elapsedMs / 1000}s · " +
                            "${result.backend} · guadagno comune " +
                            "%.2f dB (rapporti invariati)"
                                .format(ChoirLogic.gainDb(result.commonScale)))
                    AppState.work.value = WorkState.Done(
                        SongResult(outDir, displayTitle, meta, coverFile,
                            result.baseWav, result.voceWav, null, null,
                            durationMs, "Strumenti personale HTDemucs 6s",
                            result.elapsedMs, result.stems))
                } else {
                val engine = EnginePrefs.get(this@SeparationService, spec.id)
                PerformanceMonitor.setEngine(engine.label)
                AppState.addLog("Motore: ${engine.label}" +
                    if (EnginePrefs.has(this@SeparationService, spec.id))
                        " (scelto dal benchmark)" else " (default v1.1)")
                val result = MdxEngine.separate(
                    rawMix = rawMix,
                    frames = frames,
                    modelFile = modelFile,
                    spec = spec,
                    outDir = outDir,
                    onProgress = { p, label ->
                        val overall = 0.10f + p * 0.90f
                        AppState.work.value = WorkState.Running(overall, label)
                        update(label, overall)
                    },
                    isCancelled = { AppState.cancelRequested },
                    config = engine,
                    onBlock = { done, total, elapsed ->
                        PerformanceMonitor.updateBlock(done, total, elapsed)
                    },
                    keepChoirs = keepChoirs,
                    choirModelFile = if (keepChoirs)
                        Models.file(this@SeparationService, Models.CORI) else null,
                    choirConfig = EnginePrefs.get(
                        this@SeparationService, Models.CORI.id),
                )
                AppState.addLog(
                    "Separazione completata in ${result.elapsedMs / 1000}s · ${result.backend}" +
                        if (keepChoirs)
                            " · passata cori ${result.choirElapsedMs / 1000}s" +
                                " · guadagno comune stem " +
                                "%.2f dB".format(
                                    ChoirLogic.gainDb(result.commonScale)) +
                                " (rapporti invariati, cori non alzati)"
                        else "")
                AppState.work.value = WorkState.Done(
                    SongResult(outDir, displayTitle, meta, coverFile,
                        result.baseWav, result.voceWav,
                        result.leadWav, result.coriWav,
                        durationMs,
                        spec.label + if (keepChoirs) " + Cori" else "",
                        result.elapsedMs))
                }
                notifyDone(displayTitle)
            } catch (e: InterruptedException) {
                AppState.addLog("Separazione annullata.")
                AppState.work.value = WorkState.Idle
            } catch (e: Exception) {
                AppState.addLog("Errore: ${e.message}")
                AppState.work.value = WorkState.Error(
                    e.message ?: "Errore sconosciuto durante la separazione.")
            } finally {
                AppState.localSeparationRunning.value = false
                PerformanceMonitor.stop()
                runCatching { wakeLock?.release() }
                wakeLock = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    /**
     * Motore remoto opzionale (v1.9.0): upload del file originale al
     * server tuo, polling del job, download di base/voce nella stessa
     * cartella libreria del percorso locale (metadati inclusi).
     * Avviato solo dopo consenso esplicito in UI, a ogni invio.
     */
    private fun runRemoteSeparation(uri: Uri, title: String, modelId: String, keepChoirs: Boolean = false, instruments: Boolean = false) {
        if (job?.isActive == true) return
        AppState.cancelRequested = false
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoceLibera:remoto")
            .apply { setReferenceCounted(false); acquire(60 * 60 * 1000L) }
        job = CoroutineScope(Dispatchers.IO).launch {
            val spec = Models.byId(modelId)
            var client: RemoteClient? = null
            var jobId: String? = null
            try {
                // Failover (v2.3.0): controllo breve principale ->
                // riserva prima di inviare il file. Il principale si
                // riprova a ogni separazione: se è tornato, si usa lui.
                val configs = RemotePrefs.configs(this@SeparationService)
                if (configs.none { it.configured }) {
                    throw IllegalStateException(
                        "Nessun server remoto configurato: imposta URL e " +
                            "token del principale (o della riserva) in " +
                            "Motore/Server.")
                }
                AppState.work.value = WorkState.Running(
                    0.01f, "Controllo server principale…")
                update("Controllo server principale…", 0.01f)
                val selection = selectRemoteServer(configs) { config ->
                    RemoteClient(config.normalizedUrl!!, config.token).probe()
                }
                val notice = remoteSelectionNotice(
                    selection,
                    RemotePrefs.lastActive(this@SeparationService)?.role,
                    modelId = spec.id)
                RemoteActiveState.publish(this@SeparationService, selection, notice)
                AppState.addLog("Failover: $notice")
                val chosen = selection.selected
                    ?: throw IllegalStateException(notice)
                if (instruments && !Edition.PERSONAL) {
                    throw IllegalStateException(
                        "Strumenti è disponibile solo nella build personale. " +
                            "Nessun file è stato inviato.")
                }
                if (instruments && chosen.capabilities?.instruments != true) {
                    throw IllegalStateException(
                        "Strumenti personale non supportato dal server scelto " +
                            "(${chosen.config.displayName()}): aggiorna il " +
                            "server di casa, usa l'altro server se lo supporta, " +
                            "separa in Locale o disattiva Strumenti. " +
                            "Nessun file è stato inviato.")
                }
                if (keepChoirs && chosen.capabilities?.keepChoirs != true) {
                    throw IllegalStateException(
                        "Mantieni i cori non supportato dal server scelto " +
                            "(${chosen.config.displayName()}): aggiorna il " +
                            "server di casa/telefono server, oppure separa " +
                            "in Locale o disattiva Mantieni i cori. " +
                            "Nessun file è stato inviato.")
                }
                val serverName = chosen.config.displayName()
                val engineName = chosen.capabilities?.engineLabel ?: "CPU"
                client = RemoteClient(
                    chosen.config.normalizedUrl!!, chosen.config.token)
                val t0 = System.currentTimeMillis()
                AppState.addLog("Motore remoto: $serverName · motore " +
                    "$engineName, modello ${spec.label}" +
                    (if (keepChoirs) " + Mantieni i cori sperimentale" else "") +
                    " (consenso dato in app)")
                if (selection.usedBackup) {
                    AppState.work.value = WorkState.Running(
                        0.01f, "Principale non raggiungibile: uso la riserva…")
                    update("Principale non raggiungibile: uso la riserva…", 0.01f)
                }

                val stamp = System.currentTimeMillis()
                val safeTitle = title.replace(Regex("[^A-Za-z0-9À-ÿ _-]"), "").trim()
                    .ifBlank { "Canzone" }.take(60)
                val outDir = File(filesDir, "separations/${stamp}_$safeTitle")
                    .apply { mkdirs() }
                File(outDir, "titolo.txt").writeText(safeTitle)
                File(outDir, "modello.txt").writeText(
                    (if (instruments) "Strumenti personale HTDemucs 6s"
                     else "${spec.label}" +
                         (if (keepChoirs) " + Cori" else "")) +
                        " (remoto ${chosen.config.role.label.lowercase()})")
                val metaWithCover = MetaReader.readFromUri(
                    this@SeparationService, uri, title)
                val meta = metaWithCover.meta
                runCatching { File(outDir, "meta.json").writeText(metaToJson(meta)) }
                val coverFile = MetaReader.saveCover(
                    outDir, metaWithCover.cover, metaWithCover.coverMime)
                val displayTitle = meta.displayTitle().ifBlank { safeTitle }

                fun progress(p: Float, label: String) {
                    AppState.work.value = WorkState.Running(p, label)
                    update(label, p)
                }
                // Nome/dimensione reali per upload con progresso.
                var fileName = title
                var sizeBytes = -1L
                runCatching {
                    contentResolver.query(uri, null, null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (ni >= 0) c.getString(ni)?.let { fileName = it }
                            val si = c.getColumnIndex(OpenableColumns.SIZE)
                            if (si >= 0 && !c.isNull(si)) sizeBytes = c.getLong(si)
                        }
                    }
                }
                progress(0.01f, "Invio al server ${chosen.config.role.label.lowercase()}…")
                jobId = client.uploadJob(
                    this@SeparationService, uri, fileName, displayTitle,
                    spec.id, sizeBytes,
                    onProgress = { p ->
                        progress(0.01f + p * 0.24f,
                            "Invio a ${chosen.config.role.label} " +
                                "(${chosen.config.host})… ${(p * 100).toInt()}%")
                    },
                    isCancelled = { AppState.cancelRequested },
                    keepChoirs = keepChoirs, instruments = instruments,
                )
                AppState.addLog("Job remoto creato su ${chosen.config.role.label} " +
                    "(${chosen.config.host}): ${jobId.take(8)}…")
                var status = client.jobStatus(jobId)
                while (status.state == "queued" || status.state == "running") {
                    if (AppState.cancelRequested) {
                        client.cancelJob(jobId)
                        throw InterruptedException("Separazione remota annullata")
                    }
                    val label = when (status.state) {
                        "queued" -> "In coda sul server…"
                        else -> status.label.ifBlank { "Separazione sul server…" }
                    }
                    progress(0.25f + status.progress * 0.65f, label)
                    delay(1500)
                    status = client.jobStatus(jobId)
                }
                when (status.state) {
                    "done" -> Unit
                    "cancelled" -> throw InterruptedException(
                        "Separazione remota annullata sul server")
                    else -> throw IllegalStateException(
                        status.error.ifBlank { "Errore sul server (${status.state})." })
                }
                val baseWav = File(outDir, "base.wav")
                val voceWav = File(outDir, "voce.wav")
                client.downloadResult(jobId, "base", baseWav,
                    onProgress = { p ->
                        progress(0.90f + p * 0.05f, "Scarico la base…")
                    },
                    isCancelled = { AppState.cancelRequested })
                client.downloadResult(jobId, "voce", voceWav,
                    onProgress = { p ->
                        progress(
                            if (keepChoirs) 0.93f + p * 0.02f
                            else 0.95f + p * 0.05f,
                            "Scarico la voce…")
                    },
                    isCancelled = { AppState.cancelRequested })
                var leadWav: File? = null
                var coriWav: File? = null
                if (keepChoirs) {
                    leadWav = File(outDir, ChoirLogic.Files.LEAD)
                    coriWav = File(outDir, ChoirLogic.Files.CORI)
                    client.downloadResult(jobId, "voce_principale", leadWav,
                        onProgress = { p ->
                            progress(0.95f + p * 0.025f,
                                "Scarico la voce principale…")
                        },
                        isCancelled = { AppState.cancelRequested })
                    client.downloadResult(jobId, "cori", coriWav,
                        onProgress = { p ->
                            progress(0.975f + p * 0.025f, "Scarico i cori…")
                        },
                        isCancelled = { AppState.cancelRequested })
                }
                val instrumentStems = mutableMapOf<String, File>()
                if (instruments) {
                    for ((index, stem) in InstrumentStems.ALL.withIndex()) {
                        val dest = File(outDir, stem.fileName)
                        client.downloadResult(jobId, stem.id, dest,
                            onProgress = { p ->
                                val baseP = 0.90f +
                                    index * (0.10f / InstrumentStems.ALL.size)
                                progress(baseP + p *
                                    (0.10f / InstrumentStems.ALL.size),
                                    "Scarico ${stem.label.lowercase()}…")
                            },
                            isCancelled = { AppState.cancelRequested })
                        instrumentStems[stem.id] = dest
                    }
                    InstrumentStems.writeManifest(
                        outDir, "server ${chosen.config.role.label}")
                }
                // Risultato sul telefono: il job sul server non serve più.
                client.deleteJob(jobId)
                val frames = (baseWav.length() - 44) / 4
                val durationMs = if (status.durationMs > 0) status.durationMs
                    else frames * 1000 / TARGET_SR
                val elapsed = System.currentTimeMillis() - t0
                AppState.addLog("Separazione remota completata in " +
                    "${elapsed / 1000}s · $serverName · motore " +
                    remoteEngineLabel(status.backend.ifBlank { engineName }))
                AppState.work.value = WorkState.Done(
                    SongResult(outDir, displayTitle, meta, coverFile,
                        baseWav, voceWav, leadWav, coriWav, durationMs,
                        (if (instruments)
                            "Strumenti personale HTDemucs 6s"
                         else "${spec.label}" +
                            (if (keepChoirs) " + Cori" else "")) +
                            " (remoto " +
                            "${chosen.config.role.label.lowercase()})",
                        elapsed, instrumentStems))
                notifyDone(displayTitle)
            } catch (e: InterruptedException) {
                jobId?.let { client?.cancelJob(it) }
                AppState.addLog("Separazione remota annullata.")
                AppState.work.value = WorkState.Idle
            } catch (e: Exception) {
                AppState.addLog("Errore remoto: ${e.message}")
                AppState.work.value = WorkState.Error(
                    e.message ?: "Errore sconosciuto del motore remoto.")
            } finally {
                runCatching { wakeLock?.release() }
                wakeLock = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun notification(text: String, progress: Float): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Separazione voce/base",
                    NotificationManager.IMPORTANCE_LOW))
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val cancelIntent = PendingIntent.getService(
            this, 1,
            Intent(this, SeparationService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("VoceLibera sta separando")
            .setContentText(text)
            .setProgress(100, (progress * 100).toInt(), progress <= 0f)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Annulla", cancelIntent)
            .build()
    }

    private fun update(text: String, progress: Float) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, notification(text, progress))
    }

    private fun notifyDone(title: String) {
        val nm = getSystemService(NotificationManager::class.java)
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Base pronta 🎤")
            .setContentText(title)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        nm.notify(NOTIF_ID + 1, n)
    }

    companion object {
        private const val CHANNEL = "separazione"
        private const val NOTIF_ID = 42
        const val ACTION_START = "com.davide.vocelibera.START"
        const val ACTION_CANCEL = "com.davide.vocelibera.CANCEL"
        const val EXTRA_URI = "uri"
        const val EXTRA_TITLE = "title"
        const val EXTRA_MODEL = "model"
        const val EXTRA_REMOTE = "remote"
        const val EXTRA_KEEP_CHOIRS = "keepChoirs"
        const val EXTRA_INSTRUMENTS = "instruments"

        fun start(ctx: Context, uri: Uri, title: String, modelId: String,
                  remote: Boolean = false, keepChoirs: Boolean = false,
                  instruments: Boolean = false) {
            val intent = Intent(ctx, SeparationService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URI, uri.toString())
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_MODEL, modelId)
                putExtra(EXTRA_REMOTE, remote)
                putExtra(EXTRA_KEEP_CHOIRS, keepChoirs)
                putExtra(EXTRA_INSTRUMENTS, instruments)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent)
            else ctx.startService(intent)
        }

        fun cancel(ctx: Context) {
            AppState.cancelRequested = true
            runCatching {
                ctx.startService(Intent(ctx, SeparationService::class.java)
                    .setAction(ACTION_CANCEL))
            }
        }
    }
}
