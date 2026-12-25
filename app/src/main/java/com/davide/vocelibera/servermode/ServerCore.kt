package com.davide.vocelibera.servermode

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Core HTTP originale della modalità Server Android (v2.0.0).
 *
 * Stesso protocollo del client v1.9.0 e del server PC:
 *   GET    /health                          (senza token)
 *   GET    /capabilities                    (Bearer)
 *   POST   /jobs?model=rapido&title=...     (Bearer, upload grezzo)
 *   GET    /jobs/{id}                       (Bearer, poll)
 *   POST   /jobs/{id}/cancel                (Bearer)
 *   GET    /jobs/{id}/result/base.wav       (Bearer)
 *   GET    /jobs/{id}/result/voce.wav       (Bearer)
 *   GET    /jobs/{id}/result/voce_principale.wav|cori.wav
 *          (Bearer, solo job keepChoirs=1, v2.4.0)
 *   DELETE /jobs/{id}                       (Bearer)
 *
 * Nessuna dipendenza Android in questo file: la separazione vera è
 * iniettata come [JobExecutor] (sul telefono usa il motore locale),
 * così il protocollo è validabile anche fuori dal telefono.
 * Sicurezza: token Bearer obbligatorio (confronto a tempo costante),
 * limite upload, coda di 1 job, TTL risultati, rate-limit sui tentativi
 * di autenticazione falliti. Il server parte solo su avvio esplicito
 * dell'utente dal servizio in primo piano (vedi ServerService).
 */

data class ModelCapability(val label: String, val downloaded: Boolean, val sizeMb: Long)

data class ServerCapabilities(
    val version: String,
    val onnxruntime: Boolean,
    val onnxruntimeError: String = "",
    val providers: List<String>,
    /** true = decodifica tutti i formati comuni (sul telefono: MediaCodec). */
    val ffmpeg: Boolean,
    val models: Map<String, ModelCapability>,
    val maxUploadMb: Int,
    val keepChoirs: Boolean = false,
    val instruments: Boolean = false,
    val instrumentsModelDownloaded: Boolean = false,
)

data class JobOutcome(val backend: String, val durationMs: Long)

fun interface JobExecutor {
    /** Esegue la separazione; base.wav e voce.wav in job.dir (+ voce_principale/cori se keepChoirs). */
    fun execute(
        job: ServerJob,
        onProgress: (Float, String) -> Unit,
        isCancelled: () -> Boolean,
    ): JobOutcome
}

class ServerJob(
    val id: String,
    val modelId: String,
    val title: String,
    val dir: File,
    val inputFile: File,
    val clientIp: String,
    val keepChoirs: Boolean = false,
    val instruments: Boolean = false,
) {
    @Volatile var state: String = "queued" // queued|running|done|error|cancelled
    @Volatile var progress: Float = 0f
    @Volatile var label: String = "In coda…"
    @Volatile var error: String = ""
    @Volatile var backend: String = ""
    @Volatile var durationMs: Long = 0
    @Volatile var cancelRequested: Boolean = false
    val createdMs: Long = System.currentTimeMillis()
    @Volatile var finishedMs: Long = 0

    fun publicJson(): String = buildString {
        append("{\"id\":").append(jsonString(id))
        append(",\"state\":").append(jsonString(state))
        append(",\"progress\":").append(
            String.format(java.util.Locale.US, "%.4f", progress.coerceIn(0f, 1f)))
        append(",\"label\":").append(jsonString(label))
        append(",\"error\":").append(jsonString(error))
        append(",\"model\":").append(jsonString(modelId))
        append(",\"backend\":").append(jsonString(backend))
        append(",\"durationMs\":").append(durationMs)
        append(",\"keepChoirs\":").append(keepChoirs)
        append(",\"instruments\":").append(instruments)
        append('}')
    }
}

internal fun jsonString(s: String): String = buildString {
    append('"')
    for (c in s) when (c) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (c.code < 0x20) append(String.format("\\u%04x", c.code)) else append(c)
    }
    append('"')
}

class HttpSeparationServer(
    private val port: Int,
    private val token: String,
    private val workRoot: File,
    private val capabilities: () -> ServerCapabilities,
    private val executor: JobExecutor,
    private val log: (String) -> Unit = {},
    private val maxUploadBytes: Long = 500_000_000L,
    private val jobTtlMs: Long = 3_600_000L,
    /** Notifica cambiamenti di stato job (per UI/notifica del servizio). */
    private val onJobChanged: (ServerJob?) -> Unit = {},
) {
    private val jobs = ConcurrentHashMap<String, ServerJob>()
    private val queue = LinkedBlockingQueue<ServerJob>()
    private val connPool = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "vocelibera-server-conn").apply { isDaemon = true }
    }
    @Volatile private var running = false
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerThread: Thread? = null

    // Rate-limit autenticazione: IP -> timestamp tentativi falliti recenti.
    private val authFailures = ConcurrentHashMap<String, MutableList<Long>>()

    val isRunning: Boolean get() = running
    fun queuedCount(): Int = jobs.values.count { it.state == "queued" }
    fun runningCount(): Int = jobs.values.count { it.state == "running" }
    fun currentJob(): ServerJob? =
        jobs.values.firstOrNull { it.state == "running" }
            ?: jobs.values.filter { it.state == "queued" }
                .minByOrNull { it.createdMs }

    fun start() {
        check(!running) { "Server già avviato" }
        require(token.length >= 16) { "Token troppo corto" }
        workRoot.mkdirs()
        // Pulizia di eventuali job rimasti da un avvio precedente.
        workRoot.listFiles()?.forEach { it.deleteRecursively() }
        val ss = ServerSocket(port)
        ss.reuseAddress = true
        serverSocket = ss
        running = true
        workerThread = thread(name = "vocelibera-server-worker", isDaemon = true) {
            workerLoop()
        }
        acceptThread = thread(name = "vocelibera-server-accept", isDaemon = true) {
            while (running) {
                try {
                    val socket = ss.accept()
                    connPool.execute { handle(socket) }
                } catch (e: Exception) {
                    if (running) log("Server: errore accept: ${e.message}")
                }
            }
        }
        log("Server VoceLibera avviato sulla porta $port")
    }

    /** Arresto completo: chiude la porta, annulla il job e cancella i file. */
    fun stop() {
        if (!running) return
        running = false
        jobs.values.forEach { it.cancelRequested = true }
        runCatching { serverSocket?.close() }
        serverSocket = null
        queue.clear()
        jobs.values.forEach { runCatching { it.dir.deleteRecursively() } }
        jobs.clear()
        onJobChanged(null)
        log("Server VoceLibera arrestato, job e file rimossi")
    }

    private fun workerLoop() {
        while (running) {
            val job = try {
                queue.poll(1, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                null
            } ?: continue
            if (!running) break
            if (job.cancelRequested || job.state == "cancelled") {
                finishCancelled(job)
                continue
            }
            job.state = "running"
            job.label = "Preparazione sul telefono server…"
            onJobChanged(job)
            log("Job ${job.id.take(8)} avviato: \"${job.title}\" " +
                "(modello ${job.modelId}, da ${job.clientIp})")
            try {
                val outcome = executor.execute(
                    job,
                    onProgress = { p, label ->
                        job.progress = p.coerceIn(0f, 1f)
                        job.label = label
                        onJobChanged(job)
                    },
                    isCancelled = { job.cancelRequested || !running },
                )
                if (job.cancelRequested || !running) {
                    finishCancelled(job)
                } else {
                    val base = File(job.dir, "base.wav")
                    val voce = File(job.dir, "voce.wav")
                    val lead = File(job.dir, "voce_principale.wav")
                    val cori = File(job.dir, "cori.wav")
                    val instrumentFiles = listOf(
                        "batteria", "basso", "altro", "voce_strumenti",
                        "chitarra", "pianoforte").map {
                        File(job.dir, "$it.wav") }
                    if (base.length() <= 44 || voce.length() <= 44 ||
                        (job.keepChoirs &&
                            (lead.length() <= 44 || cori.length() <= 44)) ||
                        (job.instruments &&
                            instrumentFiles.any { it.length() <= 44 })) {
                        throw IllegalStateException(
                            "Separazione senza risultato valido sul server.")
                    }
                    job.backend = outcome.backend
                    job.durationMs = outcome.durationMs
                    job.progress = 1f
                    job.label = "Completato"
                    job.state = "done"
                    job.finishedMs = System.currentTimeMillis()
                    // L'input non serve più: privacy e spazio.
                    runCatching { job.inputFile.delete() }
                    log("Job ${job.id.take(8)} completato (${outcome.backend}, " +
                        "${outcome.durationMs / 1000}s di audio)")
                    onJobChanged(job)
                }
            } catch (e: InterruptedException) {
                finishCancelled(job)
            } catch (e: Exception) {
                if (job.cancelRequested || !running) {
                    finishCancelled(job)
                } else {
                    job.state = "error"
                    job.error = e.message ?: "Errore sconosciuto sul server."
                    job.label = "Errore"
                    job.finishedMs = System.currentTimeMillis()
                    runCatching { job.inputFile.delete() }
                    log("Job ${job.id.take(8)} errore: ${job.error}")
                    onJobChanged(job)
                }
            }
        }
    }

    private fun finishCancelled(job: ServerJob) {
        job.state = "cancelled"
        job.label = "Annullato"
        job.finishedMs = System.currentTimeMillis()
        runCatching { job.dir.deleteRecursively() }
        log("Job ${job.id.take(8)} annullato, file rimossi")
        onJobChanged(currentJob())
    }

    private fun cleanupOldJobs() {
        val now = System.currentTimeMillis()
        val old = jobs.values.filter {
            it.state in setOf("done", "error", "cancelled") &&
                now - it.createdMs > jobTtlMs
        }
        old.forEach {
            jobs.remove(it.id)
            runCatching { it.dir.deleteRecursively() }
            log("Job ${it.id.take(8)} rimosso (scaduto, TTL)")
        }
    }

    // ---------------------------------------------------------------- HTTP

    private class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: InputStream,
    ) {
        fun header(name: String): String? = headers[name.lowercase()]
    }

    private fun handle(socket: Socket) {
        val clientIp = socket.inetAddress?.hostAddress ?: "?"
        try {
            socket.soTimeout = 120_000
            val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
            val output = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
            val req = readRequest(input) ?: run {
                sendJson(output, 400, "{\"error\":\"Richiesta non valida.\"}")
                return
            }
            cleanupOldJobs()
            route(req, output, clientIp)
            output.flush()
        } catch (e: Exception) {
            log("Server: connessione da $clientIp interrotta: ${e.message}")
        } finally {
            runCatching { socket.close() }
        }
    }

    /** Legge request-line e header (max 64 KB); il body resta in streaming. */
    private fun readRequest(input: BufferedInputStream): Request? {
        val headerBytes = ArrayList<Byte>(1024)
        var matched = 0 // avanzamento verso \r\n\r\n
        while (headerBytes.size < 65_536) {
            val b = input.read()
            if (b < 0) return null
            headerBytes.add(b.toByte())
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        if (matched != 4) return null
        val text = String(headerBytes.toByteArray(), Charsets.ISO_8859_1)
        val lines = text.split("\r\n")
        val first = lines.firstOrNull()?.split(' ') ?: return null
        if (first.size < 2) return null
        val method = first[0].uppercase()
        val target = first[1]
        val headers = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] =
                line.substring(i + 1).trim()
        }
        val pathPart = target.substringBefore('?')
        val queryPart = target.substringAfter('?', "")
        val query = HashMap<String, String>()
        if (queryPart.isNotBlank()) {
            for (pair in queryPart.split('&')) {
                val k = pair.substringBefore('=')
                val v = pair.substringAfter('=', "")
                query[URLDecoder.decode(k, "UTF-8")] =
                    URLDecoder.decode(v, "UTF-8")
            }
        }
        val body: InputStream = when {
            headers["transfer-encoding"]?.contains("chunked", true) == true ->
                ChunkedInputStream(input)
            else -> {
                val len = headers["content-length"]?.toLongOrNull() ?: 0L
                LimitedInputStream(input, len)
            }
        }
        return Request(method, URLDecoder.decode(pathPart, "UTF-8"), query, headers, body)
    }

    private fun route(req: Request, out: OutputStream, clientIp: String) {
        val path = req.path
        when {
            req.method == "GET" && path == "/health" -> {
                val cap = capabilities()
                sendJson(out, 200,
                    "{\"ok\":true,\"app\":\"VoceLiberaServer\",\"version\":" +
                        jsonString(cap.version) + "}")
            }
            req.method == "GET" && path == "/capabilities" -> {
                if (!requireAuth(req, out, clientIp)) return
                val cap = capabilities()
                val models = cap.models.entries.joinToString(",") { (id, m) ->
                    jsonString(id) + ":{\"label\":" + jsonString(m.label) +
                        ",\"downloaded\":" + m.downloaded +
                        ",\"sizeMb\":" + m.sizeMb + "}"
                }
                val providers = cap.providers.joinToString(",") { jsonString(it) }
                sendJson(out, 200, buildString {
                    append("{\"version\":").append(jsonString(cap.version))
                    append(",\"onnxruntime\":").append(cap.onnxruntime)
                    append(",\"onnxruntimeError\":").append(jsonString(cap.onnxruntimeError))
                    append(",\"providers\":[").append(providers).append(']')
                    append(",\"ffmpeg\":").append(cap.ffmpeg)
                    append(",\"models\":{").append(models).append('}')
                    append(",\"queue\":{\"queued\":").append(queuedCount())
                    append(",\"running\":").append(runningCount()).append('}')
                    append(",\"maxUploadMb\":").append(cap.maxUploadMb)
                    append(",\"keepChoirs\":").append(cap.keepChoirs)
                    append(",\"instruments\":").append(cap.instruments)
                    append(",\"instrumentsModelDownloaded\":")
                        .append(cap.instrumentsModelDownloaded)
                    append('}')
                })
            }
            req.method == "POST" && path == "/jobs" -> {
                if (!requireAuth(req, out, clientIp)) return
                createJob(req, out, clientIp)
            }
            else -> {
                val jobMatch = Regex("^/jobs/([0-9a-f-]+)$").matchEntire(path)
                val cancelMatch = Regex("^/jobs/([0-9a-f-]+)/cancel$").matchEntire(path)
                val resultMatch =
                    Regex("^/jobs/([0-9a-f-]+)/result/(base|voce|voce_principale|cori|batteria|basso|altro|voce_strumenti|chitarra|pianoforte)\\.wav$").matchEntire(path)
                when {
                    req.method == "GET" && jobMatch != null -> {
                        if (!requireAuth(req, out, clientIp)) return
                        val job = jobs[jobMatch.groupValues[1]]
                        if (job == null) sendError(out, 404,
                            "Job non trovato (scaduto o già scaricato).")
                        else sendJson(out, 200, job.publicJson())
                    }
                    req.method == "POST" && cancelMatch != null -> {
                        if (!requireAuth(req, out, clientIp)) return
                        val job = jobs[cancelMatch.groupValues[1]]
                        if (job == null) {
                            sendError(out, 404, "Job non trovato.")
                        } else {
                            job.cancelRequested = true
                            if (job.state == "queued") {
                                job.state = "cancelled"
                                job.label = "Annullato"
                                job.finishedMs = System.currentTimeMillis()
                                runCatching { job.dir.deleteRecursively() }
                            }
                            log("Job ${job.id.take(8)}: annullamento richiesto dal client")
                            onJobChanged(currentJob())
                            sendJson(out, 200, job.publicJson())
                        }
                    }
                    req.method == "GET" && resultMatch != null -> {
                        if (!requireAuth(req, out, clientIp)) return
                        val job = jobs[resultMatch.groupValues[1]]
                        if (job == null || job.state != "done") {
                            sendError(out, 404, "Risultato non pronto o job scaduto.")
                            return
                        }
                        val f = File(job.dir, resultMatch.groupValues[2] + ".wav")
                        if (!f.exists()) {
                            sendError(out, 404, "File risultato mancante sul server.")
                            return
                        }
                        sendFile(out, f, "audio/wav")
                    }
                    req.method == "DELETE" && jobMatch != null -> {
                        if (!requireAuth(req, out, clientIp)) return
                        val job = jobs.remove(jobMatch.groupValues[1])
                        if (job != null) {
                            job.cancelRequested = true
                            runCatching { job.dir.deleteRecursively() }
                            log("Job ${job.id.take(8)} cancellato dal client")
                            onJobChanged(currentJob())
                        }
                        sendJson(out, 200, "{\"ok\":true}")
                    }
                    else -> sendError(out, 404, "Percorso non trovato.")
                }
            }
        }
    }

    private fun createJob(req: Request, out: OutputStream, clientIp: String) {
        val cap = capabilities()
        if (!cap.onnxruntime) {
            sendError(out, 503, "Sul telefono server il motore non è pronto: " +
                cap.onnxruntimeError)
            return
        }
        val modelId = req.query["model"] ?: "rapido"
        if (modelId !in cap.models || modelId == "cori") {
            sendError(out, 400, "Modello sconosciuto: $modelId")
            return
        }
        val keepChoirs = req.query["keepChoirs"] in setOf("1", "true")
        val instruments = req.query["instruments"] in setOf("1", "true") ||
            req.query["mode"] == "instruments"
        if (instruments && !cap.instruments) {
            sendError(out, 400,
                "Questo server non supporta Strumenti personale: " +
                    "serve la build personale con modello scaricato sul " +
                    "telefono server.")
            return
        }
        if (keepChoirs && !cap.keepChoirs) {
            sendError(out, 400,
                "Questo server non supporta Mantieni i cori: aggiorna VoceLibera sul telefono server.")
            return
        }
        val declared = req.header("content-length")?.toLongOrNull()
        if (declared != null && declared <= 0) {
            sendError(out, 400, "Upload vuoto.")
            return
        }
        if (declared != null && declared > maxUploadBytes) {
            sendError(out, 413, "File troppo grande: massimo " +
                "${maxUploadBytes / 1_000_000} MB.")
            return
        }
        val rawName = req.header("x-filename") ?: "canzone.audio"
        val ext = rawName.substringAfterLast('.', "")
            .replace(Regex("[^A-Za-z0-9]"), "").take(9)
            .let { if (it.isBlank()) ".audio" else ".$it" }
        val id = UUID.randomUUID().toString().replace("-", "")
        val dir = File(workRoot, id).apply { mkdirs() }
        val inputFile = File(dir, "input$ext")
        var written = 0L
        try {
            inputFile.outputStream().buffered(256 * 1024).use { fos ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val r = req.body.read(buf)
                    if (r < 0) break
                    written += r
                    if (written > maxUploadBytes) {
                        throw UploadTooLarge()
                    }
                    fos.write(buf, 0, r)
                }
            }
        } catch (e: UploadTooLarge) {
            runCatching { dir.deleteRecursively() }
            sendError(out, 413, "File troppo grande: massimo " +
                "${maxUploadBytes / 1_000_000} MB.")
            return
        } catch (e: Exception) {
            runCatching { dir.deleteRecursively() }
            sendError(out, 400, "Upload interrotto: riprova. (${e.message})")
            return
        }
        if (written <= 0 || (declared != null && written < declared)) {
            runCatching { dir.deleteRecursively() }
            sendError(out, 400, "Upload interrotto: riprova.")
            return
        }
        val title = (req.query["title"] ?: "Canzone").take(120)
        val job = ServerJob(id, modelId, title, dir, inputFile, clientIp, keepChoirs, instruments)
        jobs[id] = job
        queue.put(job)
        log("Job ${id.take(8)} in coda: \"$title\" " +
            "(${written / 1_000_000} MB, da $clientIp)")
        onJobChanged(currentJob())
        sendJson(out, 202, job.publicJson())
    }

    private class UploadTooLarge : Exception()

    private fun requireAuth(req: Request, out: OutputStream, clientIp: String): Boolean {
        // Rate-limit: troppi token sbagliati dallo stesso IP -> pausa.
        val now = System.currentTimeMillis()
        val failures = authFailures.getOrPut(clientIp) { mutableListOf() }
        synchronized(failures) {
            failures.removeAll { now - it > 300_000 }
            if (failures.size >= 20) {
                sendError(out, 429,
                    "Troppi tentativi con token errato: riprova tra qualche minuto.")
                return false
            }
        }
        val header = req.header("authorization") ?: ""
        val presented = if (header.startsWith("Bearer ")) header.substring(7) else ""
        val ok = presented.isNotEmpty() && MessageDigest.isEqual(
            presented.toByteArray(Charsets.UTF_8),
            token.toByteArray(Charsets.UTF_8))
        if (!ok) {
            synchronized(failures) { failures.add(now) }
            log("Server: token mancante/errato da $clientIp (${req.method} ${req.path})")
            sendError(out, 401,
                "Token mancante o errato. Controlla il token impostato in VoceLibera.")
            return false
        }
        return true
    }

    private fun sendJson(out: OutputStream, code: Int, json: String) {
        val body = json.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code ${reason(code)}\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
    }

    private fun sendError(out: OutputStream, code: Int, message: String) =
        sendJson(out, code, "{\"error\":" + jsonString(message) + "}")

    private fun sendFile(out: OutputStream, file: File, contentType: String) {
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${file.length()}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        file.inputStream().buffered(256 * 1024).use { it.copyTo(out, 256 * 1024) }
    }

    private fun reason(code: Int): String = when (code) {
        200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"
        401 -> "Unauthorized"; 404 -> "Not Found"; 413 -> "Payload Too Large"
        429 -> "Too Many Requests"; 503 -> "Service Unavailable"
        else -> "Error"
    }

    /** Body con Content-Length: non legge mai oltre il dichiarato. */
    private class LimitedInputStream(
        private val inner: InputStream, private var remaining: Long,
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val b = inner.read()
            if (b >= 0) remaining--
            return b
        }
        override fun read(buf: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val r = inner.read(buf, off, minOf(len.toLong(), remaining).toInt())
            if (r > 0) remaining -= r
            return r
        }
    }

    /** Body chunked (il client lo usa se non conosce la dimensione). */
    private class ChunkedInputStream(private val inner: InputStream) : InputStream() {
        private var chunkRemaining = 0L
        private var done = false

        private fun readLine(): String {
            val sb = StringBuilder()
            while (true) {
                val b = inner.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code) sb.append(b.toChar())
                if (sb.length > 128) break
            }
            return sb.toString()
        }

        private fun nextChunk(): Boolean {
            if (done) return false
            val size = readLine().substringBefore(';').trim()
                .toLongOrNull(16) ?: run { done = true; return false }
            if (size <= 0) {
                // Trailer fino a riga vuota.
                while (readLine().isNotEmpty()) { /* scarta */ }
                done = true
                return false
            }
            chunkRemaining = size
            return true
        }

        override fun read(): Int {
            val one = ByteArray(1)
            val r = read(one, 0, 1)
            return if (r < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(buf: ByteArray, off: Int, len: Int): Int {
            if (chunkRemaining <= 0 && !nextChunk()) return -1
            val r = inner.read(buf, off, minOf(len.toLong(), chunkRemaining).toInt())
            if (r < 0) { done = true; return -1 }
            chunkRemaining -= r
            if (chunkRemaining == 0L) readLine() // CRLF dopo il chunk
            return r
        }
    }
}
