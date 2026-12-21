package com.davide.vocelibera.remote

import android.content.Context
import android.net.Uri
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
) {
    fun summary(): String {
        val prov = providers.firstOrNull()?.removeSuffix("ExecutionProvider")
            ?: "CPU"
        val models = modelsDownloaded.entries.joinToString(", ") {
            "${it.key}${if (it.value) " pronto" else " da scaricare"}"
        }
        return "Server v$version · motore $prov · " +
            (if (ffmpeg) "tutti i formati" else "solo WAV (manca ffmpeg)") +
            " · modelli: $models · coda: $running in corso, $queued in attesa"
    }
}

class RemoteClient(private val baseUrl: String, private val token: String) {

    private fun conn(path: String, method: String = "GET"): HttpURLConnection {
        val c = URL(baseUrl + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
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

    /** Test connessione: health (senza token) + capabilities (col token). */
    fun testConnection(): RemoteCapabilities {
        val health = try {
            readJson(conn("/health"))
        } catch (e: Exception) {
            throw IllegalStateException(
                "Server non raggiungibile a $baseUrl. Controlla URL, che il " +
                    "server sia avviato e di essere sulla stessa rete. " +
                    "(${e.message})")
        }
        if (!health.optBoolean("ok")) {
            throw IllegalStateException("A quell'indirizzo non risponde un VoceLibera Server.")
        }
        val cap = readJson(conn("/capabilities"))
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
    ): String {
        val q = "?model=${URLEncoder.encode(modelId, "UTF-8")}" +
            "&title=${URLEncoder.encode(title, "UTF-8")}"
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
}
