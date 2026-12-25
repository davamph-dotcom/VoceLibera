package com.davide.vocelibera.remote

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Motore remoto opzionale (v1.9.0): separazione su un server VoceLibera
 * tuo (PC di casa, Cloud Run…) per dispositivi poco potenti. Il default
 * resta Locale/offline; il file lascia il telefono solo in modalità
 * Remoto e dopo consenso esplicito a ogni invio (vedi UI).
 *
 * Protocollo: GET /health, GET /capabilities, POST /jobs (upload grezzo),
 * GET /jobs/{id} (poll), POST /jobs/{id}/cancel,
 * GET /jobs/{id}/result/base.wav|voce.wav, DELETE /jobs/{id}.
 * Autenticazione Bearer token su tutto tranne /health.
 */
object RemotePrefs {
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE)

    fun isRemote(ctx: Context): Boolean =
        prefs(ctx).getString("engine_mode", "locale") == "remoto"
    fun setRemote(ctx: Context, remote: Boolean) {
        prefs(ctx).edit()
            .putString("engine_mode", if (remote) "remoto" else "locale").apply()
    }
    fun url(ctx: Context): String = prefs(ctx).getString("remote_url", "") ?: ""
    fun token(ctx: Context): String = prefs(ctx).getString("remote_token", "") ?: ""
    fun save(ctx: Context, url: String, token: String) {
        prefs(ctx).edit().putString("remote_url", url.trim())
            .putString("remote_token", token.trim()).apply()
    }

    // Server di riserva (v2.3.0): URL/token propri, separati dal
    // principale. Le chiavi remote_url/remote_token restano il
    // principale: le configurazioni esistenti non si perdono.
    fun backupUrl(ctx: Context): String =
        prefs(ctx).getString("remote_backup_url", "") ?: ""
    fun backupToken(ctx: Context): String =
        prefs(ctx).getString("remote_backup_token", "") ?: ""
    fun saveBackup(ctx: Context, url: String, token: String) {
        prefs(ctx).edit().putString("remote_backup_url", url.trim())
            .putString("remote_backup_token", token.trim()).apply()
    }

    fun primary(ctx: Context) =
        RemoteServerConfig(RemoteServerRole.PRIMARY, url(ctx), token(ctx))
    fun backup(ctx: Context) =
        RemoteServerConfig(RemoteServerRole.BACKUP, backupUrl(ctx), backupToken(ctx))
    /** Ordine di prova failover: sempre prima il principale. */
    fun configs(ctx: Context): List<RemoteServerConfig> =
        listOf(primary(ctx), backup(ctx))

    /** Ultimo server risultato attivo: per mostrare lo stato e
     *  accorgersi del ritorno al principale (v2.3.0). */
    fun lastActive(ctx: Context): RemoteActiveStatus? {
        val p = prefs(ctx)
        val role = p.getString("remote_active_role", null) ?: return null
        return RemoteActiveStatus(
            role = runCatching { RemoteServerRole.valueOf(role) }
                .getOrNull() ?: return null,
            host = p.getString("remote_active_host", "") ?: "",
            engineLabel = p.getString("remote_active_engine", "") ?: "",
            notice = p.getString("remote_active_notice", null),
            checkedAtMs = p.getLong("remote_active_at", 0L),
        )
    }
    fun saveLastActive(ctx: Context, status: RemoteActiveStatus) {
        prefs(ctx).edit()
            .putString("remote_active_role", status.role.name)
            .putString("remote_active_host", status.host)
            .putString("remote_active_engine", status.engineLabel)
            .putString("remote_active_notice", status.notice)
            .putLong("remote_active_at", status.checkedAtMs)
            .apply()
    }
}

/** URL normalizzato senza slash finale; null se non valido. */
fun normalizeRemoteUrl(raw: String): String? {
    val s = raw.trim().trimEnd('/')
    if (s.isBlank()) return null
    val withScheme = if (s.startsWith("http://") || s.startsWith("https://")) s
        else "http://$s"
    return runCatching {
        val u = URL(withScheme)
        if (u.host.isNullOrBlank()) null else withScheme
    }.getOrNull()
}

fun remoteHostLabel(url: String): String =
    runCatching { URL(url).host }.getOrDefault(url)

fun isCleartextHttp(url: String): Boolean = url.startsWith("http://")

/**
 * Failover principale + riserva (v2.3.0): il principale (notebook) si
 * prova sempre per primo con un controllo breve; se non risponde si
 * passa automaticamente alla riserva (Sony in modalità Server
 * Android, token/QR propri). A ogni test/separazione il principale
 * viene riprovato: appena torna raggiungibile si ritorna a lui.
 */
enum class RemoteServerRole(val label: String, val deviceHint: String) {
    PRIMARY("Principale", "notebook"),
    BACKUP("Riserva", "Sony al TV"),
}

data class RemoteServerConfig(
    val role: RemoteServerRole,
    val url: String,
    val token: String,
) {
    val normalizedUrl: String? get() = normalizeRemoteUrl(url)
    val configured: Boolean
        get() = normalizedUrl != null && token.isNotBlank()
    val host: String get() = normalizedUrl?.let { remoteHostLabel(it) } ?: url
    /** Es. "Principale (notebook) · 100.100.1.2". */
    fun displayName(): String = "${role.label} (${role.deviceHint}) · $host"
}

/** Nome leggibile del motore dai provider ONNX / backend del job. */
fun remoteEngineLabel(raw: String?): String {
    val r = raw?.trim().orEmpty()
    if (r.isBlank()) return "CPU"
    return when {
        r.startsWith("Android", ignoreCase = true) -> r
        r.contains("Dml", ignoreCase = true) ||
            r.contains("DirectML", ignoreCase = true) -> "DirectML"
        r.contains("CUDA", ignoreCase = true) -> "CUDA"
        r.contains("CoreML", ignoreCase = true) -> "CoreML"
        r.contains("NNAPI", ignoreCase = true) -> "Android · NNAPI"
        r.contains("XNNPACK", ignoreCase = true) -> "Android · XNNPACK"
        r.contains("CPU", ignoreCase = true) -> "CPU"
        else -> r.removeSuffix("ExecutionProvider")
    }
}

data class RemoteProbeOutcome(
    val config: RemoteServerConfig,
    val capabilities: RemoteCapabilities?,
    val error: String?,
) {
    val ok: Boolean get() = capabilities != null
}

data class RemoteSelection(
    val selected: RemoteProbeOutcome?,
    val attempts: List<RemoteProbeOutcome>,
) {
    val usedBackup: Boolean
        get() = selected?.config?.role == RemoteServerRole.BACKUP
    val primaryError: String?
        get() = attempts.firstOrNull {
            it.config.role == RemoteServerRole.PRIMARY }?.error
}

/**
 * Sceglie il server da usare provando le configurazioni in ordine
 * (principale, poi riserva) e fermandosi al primo che risponde.
 * Le configurazioni vuote/incomplete vengono saltate senza probe.
 * [probe] deve lanciare eccezione se il server non è utilizzabile.
 */
fun selectRemoteServer(
    configs: List<RemoteServerConfig>,
    probe: (RemoteServerConfig) -> RemoteCapabilities,
): RemoteSelection {
    val attempts = mutableListOf<RemoteProbeOutcome>()
    for (config in configs) {
        if (!config.configured) continue
        val outcome = try {
            RemoteProbeOutcome(config, probe(config), null)
        } catch (e: Exception) {
            RemoteProbeOutcome(config, null,
                e.message?.takeIf { it.isNotBlank() }
                    ?: e.javaClass.simpleName)
        }
        attempts += outcome
        if (outcome.ok) return RemoteSelection(outcome, attempts)
    }
    return RemoteSelection(null, attempts)
}

/**
 * Avviso chiaro per UI/log sull'esito del failover. [previousRole] è
 * l'ultimo server attivo noto: serve a dire "torno al principale".
 * [modelId] facoltativo: avvisa se il modello non è scaricato sul
 * server scelto (sulla riserva Android va scaricato lì).
 */
fun remoteSelectionNotice(
    selection: RemoteSelection,
    previousRole: RemoteServerRole?,
    modelId: String? = null,
): String {
    val sel = selection.selected
    if (sel == null) {
        if (selection.attempts.isEmpty()) {
            return "⚠️ Nessun server remoto configurato: imposta URL e " +
                "token del principale (o della riserva) in Motore/Server."
        }
        val detail = selection.attempts.joinToString(" · ") {
            "${it.config.role.label} (${it.config.host}): ${it.error}"
        }
        return "⚠️ Nessun server raggiungibile. $detail"
    }
    val engine = sel.capabilities?.engineLabel ?: "CPU"
    val base = when {
        sel.config.role == RemoteServerRole.BACKUP &&
            selection.primaryError != null ->
            "⚠️ Server principale non raggiungibile " +
                "(${selection.primaryError}). Passo alla riserva: " +
                "${sel.config.displayName()} · motore $engine."
        sel.config.role == RemoteServerRole.BACKUP ->
            "Server attivo: ${sel.config.displayName()} · motore " +
                "$engine (principale non configurato)."
        previousRole == RemoteServerRole.BACKUP ->
            "✅ Server principale di nuovo raggiungibile: torno al " +
                "principale · ${sel.config.host} · motore $engine."
        else ->
            "Server attivo: ${sel.config.displayName()} · motore $engine."
    }
    val modelMissing = modelId != null &&
        sel.capabilities?.modelsDownloaded?.get(modelId) == false
    return if (modelMissing) {
        base + " Attenzione: il modello scelto non risulta scaricato " +
            "su questo server" +
            if (sel.config.role == RemoteServerRole.BACKUP)
                ": scaricalo sul Sony in Motore/Server prima di separare."
            else ": verrà scaricato dal server al primo job."
    } else base
}

/** Stato "server attivo" mostrato sempre in Separa e Motore/Server. */
data class RemoteActiveStatus(
    val role: RemoteServerRole,
    val host: String,
    val engineLabel: String,
    val notice: String?,
    val checkedAtMs: Long,
    val reachable: Boolean = true,
) {
    fun line(): String = if (!reachable) {
        "Nessun server raggiungibile al controllo"
    } else {
        "Server attivo: ${role.label} (${role.deviceHint}) · $host" +
            if (engineLabel.isNotBlank()) " · motore $engineLabel" else ""
    }
}

object RemoteActiveState {
    val status = MutableStateFlow<RemoteActiveStatus?>(null)

    /** Registra l'esito di una selezione e lo rende visibile in UI. */
    fun publish(
        ctx: Context, selection: RemoteSelection, notice: String,
    ): RemoteActiveStatus? {
        val sel = selection.selected ?: run {
            // Nessun server raggiungibile: l'avviso resta visibile,
            // ma non fingiamo un server attivo.
            status.value = RemoteActiveStatus(
                role = RemoteServerRole.PRIMARY, host = "",
                engineLabel = "", notice = notice,
                checkedAtMs = System.currentTimeMillis(),
                reachable = false)
            return null
        }
        val st = RemoteActiveStatus(
            role = sel.config.role, host = sel.config.host,
            engineLabel = sel.capabilities?.engineLabel ?: "",
            notice = notice, checkedAtMs = System.currentTimeMillis())
        status.value = st
        RemotePrefs.saveLastActive(ctx, st)
        return st
    }
}

/** Sicurezza del collegamento verso il server, per l'avviso sotto il campo URL. */
enum class ServerUrlSafety { TAILSCALE, HTTPS, LAN, PUBLIC_HTTP }

/**
 * Classifica l'URL server: Tailscale (IPv4 100.64.0.0/10 o *.ts.net) e
 * HTTPS sono cifrati; HTTP su LAN privata è accettabile solo a casa;
 * HTTP verso IP/host pubblico espone token e file. Null se vuoto/non valido.
 */
fun classifyServerUrl(raw: String): ServerUrlSafety? {
    var url = raw.trim()
    if (url.isBlank()) return null
    if (!url.startsWith("http://") && !url.startsWith("https://")) url = "http://$url"
    val scheme = url.substringBefore("://").lowercase()
    val authority = url.substringAfter("://").substringBefore('/').substringAfter('@')
    val host = (if (authority.startsWith("[")) {
        authority.substringBefore(']').removePrefix("[")
    } else {
        authority.substringBefore(':')
    }).lowercase().trimEnd('.')
    if (host.isBlank() || host.contains(' ')) return null
    if (scheme == "https") return ServerUrlSafety.HTTPS
    if (scheme != "http") return null
    if (host == "ts.net" || host.endsWith(".ts.net")) return ServerUrlSafety.TAILSCALE
    val octets = host.split('.').map { it.toIntOrNull() }
    if (octets.size == 4 && octets.all { it != null && it in 0..255 }) {
        val (a, b) = octets[0]!! to octets[1]!!
        return when {
            a == 100 && b in 64..127 -> ServerUrlSafety.TAILSCALE
            a == 10 || a == 127 || (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) -> ServerUrlSafety.LAN
            else -> ServerUrlSafety.PUBLIC_HTTP
        }
    }
    if (host == "localhost" || host.endsWith(".local") || !host.contains('.')) {
        return ServerUrlSafety.LAN
    }
    return ServerUrlSafety.PUBLIC_HTTP
}


data class RemoteCapabilities(
    val version: String,
    val providers: List<String>,
    val ffmpeg: Boolean,
    val modelsDownloaded: Map<String, Boolean>,
    val queued: Int,
    val running: Int,
    val maxUploadMb: Int,
    /** Server aggiornato con seconda passata cori (v2.4.0). */
    val keepChoirs: Boolean = false,
    /** Server con Strumenti personale (solo build personale). */
    val instruments: Boolean = false,
    val instrumentsModelDownloaded: Boolean = false,
) {
    /** Motore leggibile: DirectML/CPU sul notebook, Android sul Sony. */
    val engineLabel: String get() = remoteEngineLabel(providers.firstOrNull())

    fun summary(): String {
        val prov = engineLabel
        val models = modelsDownloaded.entries.joinToString(", ") {
            "${it.key}${if (it.value) " pronto" else " da scaricare"}"
        }
        return "Server v$version · motore $prov · " +
            (if (ffmpeg) "tutti i formati" else "solo WAV (manca ffmpeg)") +
            " · modelli: $models · coda: $running in corso, $queued in attesa" +
            (if (keepChoirs) " · Mantieni i cori: sì" else " · Mantieni i cori: no (server da aggiornare)") +
            if (instruments) " · Strumenti personale: sì" +
                if (instrumentsModelDownloaded) " (modello pronto)"
                else " (modello da scaricare sul server)"
            else " · Strumenti personale: no"
    }
}

class RemoteClient(private val baseUrl: String, private val token: String) {

    private fun conn(
        path: String, method: String = "GET",
        connectTimeoutMs: Int = 15_000, readTimeoutMs: Int = 60_000,
    ): HttpURLConnection {
        val c = URL(baseUrl + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = connectTimeoutMs
        c.readTimeout = readTimeoutMs
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("User-Agent", "VoceLibera/2.0 Android")
        return c
    }

    private fun readJson(c: HttpURLConnection): JSONObject {
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.readText().orEmpty()
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (code !in 200..299) {
            throw IllegalStateException(
                json?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "Il server ha risposto HTTP $code.")
        }
        return json ?: throw IllegalStateException("Risposta del server non valida.")
    }

    /**
     * Test connessione: health (senza token) + capabilities (col token).
     * Con timeout brevi è il controllo failover prima di test e
     * separazione: un server spento non deve bloccare a lungo.
     */
    fun testConnection(
        connectTimeoutMs: Int = 15_000, readTimeoutMs: Int = 60_000,
    ): RemoteCapabilities {
        val health = try {
            readJson(conn("/health", connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs))
        } catch (e: Exception) {
            throw IllegalStateException(
                "Server non raggiungibile a $baseUrl. Controlla URL, che il " +
                    "server sia avviato e di essere sulla stessa rete. " +
                    "(${e.message})")
        }
        if (!health.optBoolean("ok")) {
            throw IllegalStateException("A quell'indirizzo non risponde un VoceLibera Server.")
        }
        val cap = readJson(conn("/capabilities",
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs))
        if (!cap.optBoolean("onnxruntime")) {
            throw IllegalStateException(
                "Server raggiunto ma manca onnxruntime: sul PC esegui " +
                    "pip install -r requirements.txt. " +
                    cap.optString("onnxruntimeError"))
        }
        val providers = mutableListOf<String>()
        cap.optJSONArray("providers")?.let { arr ->
            for (i in 0 until arr.length()) providers += arr.optString(i)
        }
        val models = mutableMapOf<String, Boolean>()
        cap.optJSONObject("models")?.let { m ->
            m.keys().forEach { k ->
                models[k] = m.optJSONObject(k)?.optBoolean("downloaded") ?: false
            }
        }
        val queue = cap.optJSONObject("queue")
        return RemoteCapabilities(
            version = cap.optString("version", "?"),
            providers = providers,
            ffmpeg = cap.optBoolean("ffmpeg"),
            modelsDownloaded = models,
            queued = queue?.optInt("queued") ?: 0,
            running = queue?.optInt("running") ?: 0,
            maxUploadMb = cap.optInt("maxUploadMb", 500),
            keepChoirs = cap.optBoolean("keepChoirs", false),
            instruments = cap.optBoolean("instruments", false),
            instrumentsModelDownloaded =
                cap.optBoolean("instrumentsModelDownloaded", false),
        )
    }

    /**
     * Upload del file originale con progresso 0..1. Ritorna l'id del job.
     * Streaming: il file non viene caricato tutto in RAM.
     */
    fun uploadJob(
        ctx: Context, uri: Uri, fileName: String, title: String,
        modelId: String, sizeBytes: Long,
        onProgress: (Float) -> Unit, isCancelled: () -> Boolean,
        keepChoirs: Boolean = false, instruments: Boolean = false,
    ): String {
        val q = "?model=${URLEncoder.encode(modelId, "UTF-8")}" +
            "&title=${URLEncoder.encode(title, "UTF-8")}" +
            (if (keepChoirs) "&keepChoirs=1" else "") +
            if (instruments) "&instruments=1" else ""
        val c = conn("/jobs$q", "POST")
        c.doOutput = true
        c.readTimeout = 120_000
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setRequestProperty("X-Filename", fileName)
        if (sizeBytes > 0) c.setFixedLengthStreamingMode(sizeBytes)
        else c.setChunkedStreamingMode(256 * 1024)
        val input: InputStream = ctx.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Impossibile leggere il file scelto.")
        input.use { inp ->
            c.outputStream.buffered().use { out ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                while (true) {
                    if (isCancelled()) throw InterruptedException("Invio annullato")
                    val r = inp.read(buf)
                    if (r < 0) break
                    out.write(buf, 0, r)
                    done += r
                    if (sizeBytes > 0) {
                        onProgress((done.toFloat() / sizeBytes).coerceIn(0f, 1f))
                    }
                }
            }
        }
        val json = readJson(c)
        return json.optString("id").takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Il server non ha restituito l'id del job.")
    }

    data class JobStatus(
        val state: String, val progress: Float, val label: String,
        val error: String, val backend: String, val durationMs: Long,
    )

    fun jobStatus(jobId: String): JobStatus {
        val j = readJson(conn("/jobs/$jobId"))
        return JobStatus(
            state = j.optString("state", "?"),
            progress = j.optDouble("progress", 0.0).toFloat(),
            label = j.optString("label", ""),
            error = j.optString("error", ""),
            backend = j.optString("backend", ""),
            durationMs = j.optLong("durationMs", 0),
        )
    }

    fun cancelJob(jobId: String) {
        runCatching { readJson(conn("/jobs/$jobId/cancel", "POST")) }
    }

    fun deleteJob(jobId: String) {
        runCatching { readJson(conn("/jobs/$jobId", "DELETE")) }
    }

    /** Scarica base.wav/voce.wav con progresso; verifica dimensione > header. */
    fun downloadResult(
        jobId: String, name: String, dest: File,
        onProgress: (Float) -> Unit, isCancelled: () -> Boolean,
    ) {
        val c = conn("/jobs/$jobId/result/$name.wav")
        c.readTimeout = 120_000
        if (c.responseCode !in 200..299) {
            val text = c.errorStream?.bufferedReader()?.readText().orEmpty()
            val msg = runCatching { JSONObject(text).optString("error") }
                .getOrNull()?.takeIf { it.isNotBlank() }
            throw IllegalStateException(msg ?: "Download $name fallito (HTTP ${c.responseCode}).")
        }
        val total = c.contentLengthLong
        val part = File(dest.parentFile, dest.name + ".part")
        c.inputStream.use { inp ->
            part.outputStream().buffered().use { out ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                while (true) {
                    if (isCancelled()) throw InterruptedException("Download annullato")
                    val r = inp.read(buf)
                    if (r < 0) break
                    out.write(buf, 0, r)
                    done += r
                    if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        if (part.length() <= 44) {
            part.delete()
            throw IllegalStateException("File $name scaricato vuoto o incompleto.")
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true); part.delete()
        }
    }

    /** Controllo breve failover: health + capabilities, timeout corto. */
    fun probe(): RemoteCapabilities = testConnection(
        connectTimeoutMs = PROBE_TIMEOUT_MS, readTimeoutMs = PROBE_TIMEOUT_MS)

    companion object {
        /** Timeout del controllo principale/riserva (v2.3.0). */
        const val PROBE_TIMEOUT_MS = 5_000
    }
}
