package com.davide.vocelibera.audio

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Modelli MDX-Net di Ultimate Vocal Remover (UVR), scaricati una volta dal
 * repository pubblico dei modelli UVR e poi usati offline sul telefono.
 * Entrambi prevedono la BASE (strumentale); la voce è mix - base*compensate.
 * Parametri STFT dalla tabella modelli UVR, verificati sul campo.
 */
data class ModelSpec(
    val id: String,
    val label: String,
    val description: String,
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val nFft: Int,
    val dimF: Int,
    val compensate: Float,
) {
    val sizeMb: String get() = "%.0f MB".format(sizeBytes / 1_000_000.0)
}

object Models {
    private const val BASE =
        "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/"

    val RAPIDO = ModelSpec(
        id = "rapido",
        label = "Rapido",
        description = "Consigliato sul telefono: base pulita, elaborazione più veloce.",
        fileName = "UVR-MDX-NET-Inst_Main.onnx",
        url = BASE + "UVR-MDX-NET-Inst_Main.onnx",
        sizeBytes = 52_786_726L,
        sha256 = "8ab401dfe4a548b87deb64f975294bd56ff946aa32903f53b4b24bb13b2cce1e",
        nFft = 5120, dimF = 2048, compensate = 1.025f,
    )
    val HQ = ModelSpec(
        id = "hq",
        label = "Qualità HQ",
        description = "Più dettaglio e meno residui di voce nella base, ma più lento.",
        fileName = "UVR-MDX-NET-Inst_HQ_3.onnx",
        url = BASE + "UVR-MDX-NET-Inst_HQ_3.onnx",
        sizeBytes = 66_759_214L,
        sha256 = "317554b07fe1ea5279a77f2b1520a41ea4b93432560c4ffd08792c30fddf9adc",
        nFft = 6144, dimF = 3072, compensate = 1.022f,
    )
    val ALL = listOf(RAPIDO, HQ)
    fun byId(id: String) = ALL.firstOrNull { it.id == id } ?: RAPIDO

    fun dir(ctx: Context): File = File(ctx.filesDir, "models").apply { mkdirs() }
    fun file(ctx: Context, spec: ModelSpec): File = File(dir(ctx), spec.fileName)
    fun isDownloaded(ctx: Context, spec: ModelSpec): Boolean {
        val f = file(ctx, spec)
        return f.exists() && f.length() > 10_000_000L
    }

    /** Stato download per modello: 0..1, -1 = errore/assente. */
    val downloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    @Volatile var downloadCancelled = false

    suspend fun download(ctx: Context, spec: ModelSpec): Result<File> = withContext(Dispatchers.IO) {
        downloadCancelled = false
        val dest = file(ctx, spec)
        val part = File(dir(ctx), spec.fileName + ".part")
        try {
            downloadProgress.value = downloadProgress.value + (spec.id to 0f)
            var conn = URL(spec.url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "VoceLibera/1.0 Android")
            if (conn.responseCode !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("Download modello: HTTP ${conn.responseCode}"))
            }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: spec.sizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                part.outputStream().buffered().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        if (downloadCancelled) throw InterruptedException("Download annullato")
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        digest.update(buf, 0, r)
                        done += r
                        downloadProgress.value =
                            downloadProgress.value + (spec.id to (done.toFloat() / total))
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!hash.equals(spec.sha256, ignoreCase = true)) {
                part.delete()
                return@withContext Result.failure(
                    IllegalStateException("Modello scaricato non integro (hash diverso). Riprova."))
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true); part.delete()
            }
            downloadProgress.value = downloadProgress.value - spec.id
            Result.success(dest)
        } catch (e: Exception) {
            downloadProgress.value = downloadProgress.value - spec.id
            Result.failure(e)
        }
    }

    fun delete(ctx: Context, spec: ModelSpec) {
        file(ctx, spec).delete()
        File(dir(ctx), spec.fileName + ".part").delete()
    }
}
