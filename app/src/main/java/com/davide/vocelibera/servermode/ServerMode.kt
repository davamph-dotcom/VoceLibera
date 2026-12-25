package com.davide.vocelibera.servermode

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.BatteryManager
import com.davide.vocelibera.AppState
import com.davide.vocelibera.Edition
import com.davide.vocelibera.EnginePrefs
import com.davide.vocelibera.audio.InstrumentEngine
import com.davide.vocelibera.audio.InstrumentModel
import com.davide.vocelibera.audio.MdxEngine
import com.davide.vocelibera.audio.Models
import com.davide.vocelibera.audio.TARGET_SR
import com.davide.vocelibera.audio.decodeToRaw44100
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Modalità Server Android (v2.0.0): questo telefono (vecchio top di gamma
 * a casa, in carica) separa per gli altri dispositivi — tablet/telefono
 * debole come "display" — con lo stesso protocollo del client v1.9.0.
 * Avvio solo esplicito con consenso in UI; token obbligatorio; indirizzi
 * LAN e Tailscale (100.64.0.0/10) rilevati e mostrati con QR.
 */

object ServerPrefs {
    const val DEFAULT_PORT = 8765
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("vocelibera", Context.MODE_PRIVATE)

    fun port(ctx: Context): Int =
        prefs(ctx).getInt("server_port", DEFAULT_PORT)

    /** Token persistito; generato la prima volta (32 caratteri casuali). */
    fun token(ctx: Context): String {
        val existing = prefs(ctx).getString("server_token", "") ?: ""
        if (existing.length >= 16) return existing
        val fresh = generateToken()
        prefs(ctx).edit().putString("server_token", fresh).apply()
        return fresh
    }

    fun regenerateToken(ctx: Context): String {
        val fresh = generateToken()
        prefs(ctx).edit().putString("server_token", fresh).apply()
        return fresh
    }

    private fun generateToken(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        val rnd = SecureRandom()
        return buildString { repeat(32) { append(alphabet[rnd.nextInt(alphabet.length)]) } }
    }
}

enum class AddressKind(val label: String) {
    TAILSCALE("Tailscale · da ovunque"),
    LAN("Rete locale · casa"),
    ALTRO("Altra rete"),
}

data class ServerAddress(val ip: String, val kind: AddressKind, val iface: String) {
    fun url(port: Int): String = "http://$ip:$port"
}

/** true per 100.64.0.0/10, la rete privata Tailscale (CGNAT). */
fun isTailscaleIp(ip: String): Boolean {
    val p = ip.split('.').mapNotNull { it.toIntOrNull() }
    return p.size == 4 && p[0] == 100 && p[1] in 64..127
}

private fun isPrivateLan(ip: String): Boolean {
    val p = ip.split('.').mapNotNull { it.toIntOrNull() }
    if (p.size != 4) return false
    return p[0] == 10 || (p[0] == 192 && p[1] == 168) ||
        (p[0] == 172 && p[1] in 16..31)
}

/**
 * Indirizzi IPv4 raggiungibili di questo telefono: Tailscale prima
 * (funziona da ovunque senza aprire porte), poi LAN di casa.
 */
fun detectServerAddresses(): List<ServerAddress> {
    val found = mutableListOf<ServerAddress>()
    runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        for (iface in ifaces) {
            if (!iface.isUp || iface.isLoopback) continue
            for (addr in iface.inetAddresses) {
                if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                val ip = addr.hostAddress ?: continue
                val kind = when {
                    isTailscaleIp(ip) -> AddressKind.TAILSCALE
                    isPrivateLan(ip) -> AddressKind.LAN
                    else -> AddressKind.ALTRO
                }
                found += ServerAddress(ip, kind, iface.name)
            }
        }
    }
    return found.distinctBy { it.ip }
        .sortedBy { it.kind.ordinal }
}

data class BatteryInfo(val percent: Int, val tempC: Float, val charging: Boolean) {
    fun label(): String = buildString {
        append("Batteria $percent%")
        append(if (charging) " · in carica" else " · NON in carica")
        if (tempC > 0) append(" · %.1f °C".format(tempC))
    }
}

fun batteryInfo(ctx: Context): BatteryInfo? {
    val intent = ctx.registerReceiver(
        null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
    val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    return BatteryInfo(percent, tempC, charging)
}

/** Payload QR di configurazione client: URL + token in un colpo solo. */
fun qrPayload(url: String, token: String): String =
    "vocelibera://server?v=1&url=" + URLEncoder.encode(url, "UTF-8") +
        "&token=" + URLEncoder.encode(token, "UTF-8")

/** Decodifica payload QR; null se non è un QR VoceLibera valido. */
fun parseQrPayload(text: String): Pair<String, String>? {
    val t = text.trim()
    if (!t.startsWith("vocelibera://server")) return null
    val query = t.substringAfter('?', "")
    val params = HashMap<String, String>()
    for (pair in query.split('&')) {
        val k = pair.substringBefore('=')
        val v = pair.substringAfter('=', "")
        if (k.isNotBlank()) {
            params[k] = runCatching { URLDecoder.decode(v, "UTF-8") }
                .getOrDefault(v)
        }
    }
    val url = params["url"]?.takeIf { it.isNotBlank() } ?: return null
    val token = params["token"]?.takeIf { it.length >= 16 } ?: return null
    return url to token
}

fun qrBitmap(text: String, sizePx: Int = 720): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    for (x in 0 until sizePx) {
        for (y in 0 until sizePx) {
            bmp.setPixel(x, y,
                if (matrix[x, y]) android.graphics.Color.BLACK
                else android.graphics.Color.WHITE)
        }
    }
    bmp
}.getOrNull()

/** Legge un QR da una foto/screenshot (fotocamera di sistema o galleria). */
fun decodeQrBitmap(bitmap: Bitmap): String? {
    // Ridimensiona se enorme: ZXing lavora meglio e più in fretta.
    val scaled = if (bitmap.width > 1600 || bitmap.height > 1600) {
        val ratio = 1600f / maxOf(bitmap.width, bitmap.height)
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1), true)
    } else bitmap
    val pixels = IntArray(scaled.width * scaled.height)
    scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
    val source = RGBLuminanceSource(scaled.width, scaled.height, pixels)
    val binary = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader().apply {
        setHints(mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        ))
    }
    return runCatching { reader.decode(binary).text }.getOrNull()
        ?: runCatching { reader.decodeWithState(binary).text }.getOrNull()
}

/** Stato osservabile della modalità server per UI e notifica. */
object ServerModeState {
    val running = MutableStateFlow(false)
    val status = MutableStateFlow("Server spento")
    val currentJob = MutableStateFlow<String?>(null)
    val jobProgress = MutableStateFlow(0f)
    val log = MutableStateFlow<List<String>>(emptyList())
    @Volatile var startedAtMs: Long = 0

    fun addLog(line: String) {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ITALY)
            .format(java.util.Date())
        log.value = (log.value + "[$time] $line").takeLast(80)
        AppState.addLog("Server: $line")
    }

    fun clearLog() { log.value = emptyList() }
}

/** Capabilities reali di questo telefono per /capabilities. */
fun androidCapabilities(ctx: Context): ServerCapabilities {
    val models = Models.ALL.associate { spec ->
        spec.id to ModelCapability(
            label = spec.label,
            downloaded = Models.isDownloaded(ctx, spec),
            sizeMb = spec.sizeBytes / 1_000_000,
        )
    }
    val engine = EnginePrefs.get(ctx, Models.RAPIDO.id)
    return ServerCapabilities(
        version = "2.5.0-android",
        onnxruntime = true,
        providers = listOf("Android · ${engine.label}"),
        // Sul telefono decodifica MediaCodec: tutti i formati comuni.
        ffmpeg = true,
        models = models,
        maxUploadMb = 500,
        keepChoirs = true,
        // Riserva Strumenti solo se build personale E modello già
        // scaricato su questo telefono: niente download a sorpresa.
        instruments = Edition.PERSONAL &&
            InstrumentModel.isDownloaded(ctx),
        instrumentsModelDownloaded = InstrumentModel.isDownloaded(ctx),
    )
}

/**
 * Executor dei job sul telefono server: stesso motore locale dell'app
 * (decodifica Android + MDX + modello scaricato su QUESTO telefono;
 * se manca, lo scarica una volta con verifica SHA-256).
 */
fun androidJobExecutor(ctx: Context): JobExecutor = JobExecutor { job, onProgress, isCancelled ->
    val appCtx = ctx.applicationContext
    // Solo il motore locale blocca: AppState.work è Running anche quando
    // questo stesso telefono è il client remoto, e in quel caso il job
    // deve partire (test client+server sullo stesso dispositivo).
    if (AppState.localSeparationRunning.value || AppState.benchRunning.value) {
        throw IllegalStateException(
            "Il telefono server è occupato in una separazione locale: riprova dopo.")
    }
    val spec = Models.byId(job.modelId)
    val needed = if (job.keepChoirs) listOf(spec, Models.CORI) else listOf(spec)
    for (need in needed) {
        if (!Models.isDownloaded(appCtx, need)) {
            onProgress(0.01f, "Scarico il modello ${need.label} sul telefono server…")
            val result = runBlocking { Models.download(appCtx, need) }
            result.getOrElse {
                throw IllegalStateException(
                    "Modello ${need.label} non presente sul telefono server e " +
                        "download fallito: ${it.message}")
            }
            if (isCancelled()) throw InterruptedException("Annullato")
        }
    }
    val modelFile = Models.file(appCtx, spec)
    onProgress(0.10f, "Decodifica audio sul telefono server…")
    val rawMix = File(job.dir, "mix.raw")
    val frames = decodeToRaw44100(
        appCtx, Uri.fromFile(job.inputFile), rawMix,
        onProgress = { p ->
            onProgress(0.10f + p * 0.08f, "Decodifica audio sul telefono server…")
        },
        isCancelled = isCancelled,
    )
    val durationMs = frames * 1000 / TARGET_SR
    if (job.instruments) {
        if (!Edition.PERSONAL ||
            !InstrumentModel.isDownloaded(appCtx)) {
            throw IllegalStateException(
                "Strumenti personale non pronto sul telefono server: " +
                    "build personale e modello scaricato richiesti.")
        }
        val result = InstrumentEngine.separate(
            rawMix = rawMix, frames = frames,
            modelFile = InstrumentModel.file(appCtx),
            outDir = job.dir,
            onProgress = { p, label ->
                onProgress(0.18f + p * 0.80f, label) },
            isCancelled = isCancelled,
        )
        runCatching { rawMix.delete() }
        runCatching { File(job.dir, "mix.raw.native").delete() }
        return@JobExecutor JobOutcome(
            backend = "Android · ${result.backend}",
            durationMs = durationMs,
        )
    }
    val engine = EnginePrefs.get(appCtx, spec.id)
    val result = MdxEngine.separate(
        rawMix = rawMix,
        frames = frames,
        modelFile = modelFile,
        spec = spec,
        outDir = job.dir,
        onProgress = { p, label -> onProgress(0.18f + p * 0.80f, label) },
        isCancelled = isCancelled,
        config = engine,
        keepChoirs = job.keepChoirs,
        choirModelFile = if (job.keepChoirs) Models.file(appCtx, Models.CORI) else null,
        choirConfig = EnginePrefs.get(appCtx, Models.CORI.id),
    )
    runCatching { rawMix.delete() }
    runCatching { File(job.dir, "mix.raw.native").delete() }
    JobOutcome(
        backend = "Android · ${result.backend}",
        durationMs = durationMs,
    )
}
