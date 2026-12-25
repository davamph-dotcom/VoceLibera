package com.davide.vocelibera.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.davide.vocelibera.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Strumenti — SOLO build personale.
 *
 * I pesi HTDemucs hanno licenza non chiara/non commerciale secondo la
 * verifica registrata da Davide: non viaggiano in APK/repo, non sono
 * presentati come MIT/GPL e vengono scaricati separatamente solo dopo
 * avviso esplicito in UI. Il codice di integrazione è originale.
 */
object InstrumentModel {
    const val ID = "strumenti"
    const val FILE_NAME = "htdemucs_6s_fp16weights.onnx"
    const val URL_DOWNLOAD =
        "https://huggingface.co/StemSplitio/htdemucs-6s-onnx/resolve/main/" + FILE_NAME
    const val SIZE_BYTES = 136_428_532L
    const val SHA256 =
        "7ce55792e2231c93fbf92de95f5fd5b3a5e6c89f7db690dfd693e8f1dce56869"
    const val SEGMENT = 343_980
    const val OVERLAP = SEGMENT / 4
    const val LICENSE_NOTICE =
        "Pesi HTDemucs di terzi con licenza non chiara/non commerciale " +
            "(ricerca/uso personale): non sono GPL/MIT, non sono inclusi " +
            "nell'APK e non vanno ridistribuiti."

    fun file(ctx: Context): File = File(Models.dir(ctx), FILE_NAME)
    fun isDownloaded(ctx: Context): Boolean {
        val f = file(ctx)
        return f.exists() && f.length() == SIZE_BYTES
    }

    suspend fun download(ctx: Context): Result<File> = withContext(Dispatchers.IO) {
        Models.downloadCancelled = false
        val dest = file(ctx)
        val part = File(Models.dir(ctx), "$FILE_NAME.part")
        try {
            Models.downloadProgress.value =
                Models.downloadProgress.value + (ID to 0f)
            val conn = URL(URL_DOWNLOAD).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("User-Agent", "VoceLibera-personale Android")
            if (conn.responseCode !in 200..299) {
                return@withContext Result.failure(IllegalStateException(
                    "Download modello Strumenti: HTTP ${conn.responseCode}"))
            }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: SIZE_BYTES
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                part.outputStream().buffered().use { out ->
                    val buf = ByteArray(128 * 1024)
                    var done = 0L
                    while (true) {
                        if (Models.downloadCancelled)
                            throw InterruptedException("Download annullato")
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        digest.update(buf, 0, r)
                        done += r
                        Models.downloadProgress.value =
                            Models.downloadProgress.value +
                                (ID to (done.toFloat() / total))
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (part.length() != SIZE_BYTES || !hash.equals(SHA256, true)) {
                part.delete()
                return@withContext Result.failure(IllegalStateException(
                    "Modello Strumenti non integro: dimensione/hash diversi. " +
                        "File cancellato, riprova."))
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true); part.delete()
            }
            Models.downloadProgress.value = Models.downloadProgress.value - ID
            Result.success(dest)
        } catch (e: Exception) {
            Models.downloadProgress.value = Models.downloadProgress.value - ID
            Result.failure(e)
        }
    }

    fun delete(ctx: Context) {
        file(ctx).delete()
        File(Models.dir(ctx), "$FILE_NAME.part").delete()
    }
}

data class InstrumentStem(val id: String, val label: String, val fileName: String)

object InstrumentStems {
    // Ordine output HTDemucs 6s: drums, bass, other, vocals, guitar, piano.
    val ALL = listOf(
        InstrumentStem("batteria", "Batteria", "batteria.wav"),
        InstrumentStem("basso", "Basso", "basso.wav"),
        InstrumentStem("altro", "Altro", "altro.wav"),
        InstrumentStem("voce_strumenti", "Voce", "voce_strumenti.wav"),
        InstrumentStem("chitarra", "Chitarra", "chitarra.wav"),
        InstrumentStem("pianoforte", "Pianoforte", "pianoforte.wav"),
    )
    val IDS = ALL.map { it.id }.toSet()
    fun byId(id: String) = ALL.firstOrNull { it.id == id }

    /** File corrente dello stem: versione migliorata se presente. */
    fun currentFile(dir: File, stem: InstrumentStem): File? {
        val versions = versionFiles(dir, stem)
        return versions.maxByOrNull { it.first }?.second
            ?: File(dir, stem.fileName).takeIf { it.exists() }
    }

    fun versionFiles(dir: File, stem: InstrumentStem): List<Pair<Int, File>> =
        dir.listFiles()?.mapNotNull { f ->
            val m = Regex("^${stem.id}_v(\\d+)\\.wav$").matchEntire(f.name)
            m?.groupValues?.get(1)?.toIntOrNull()?.let { it to f }
        }?.sortedBy { it.first } ?: emptyList()

    fun currentVersion(dir: File, stem: InstrumentStem): Int =
        versionFiles(dir, stem).maxOfOrNull { it.first } ?: 1

    fun filesIn(dir: File): Map<String, File> =
        ALL.mapNotNull { stem -> currentFile(dir, stem)?.let { stem.id to it } }
            .toMap()

    fun hasAll(dir: File): Boolean = filesIn(dir).size == ALL.size

    /** Manifest stems.json: versioni e origine, senza toccare gli originali. */
    fun writeManifest(dir: File, source: String) {
        val stems = JSONObject()
        for (stem in ALL) {
            val current = currentFile(dir, stem) ?: continue
            stems.put(stem.id, JSONObject()
                .put("label", stem.label)
                .put("file", current.name)
                .put("original", stem.fileName)
                .put("version", currentVersion(dir, stem)))
        }
        val root = JSONObject()
            .put("kind", "strumenti")
            .put("source", source)
            .put("model", "HTDemucs 6s (build personale)")
            .put("stems", stems)
        File(dir, "stems.json").writeText(root.toString(2))
    }

    fun effectiveGain(
        id: String, gains: Map<String, Float>,
        muted: Set<String>, solo: Set<String>,
    ): Float = when {
        id in muted -> 0f
        solo.isNotEmpty() && id !in solo -> 0f
        else -> (gains[id] ?: 1f).coerceIn(0f, 2f)
    }

    data class Preset(val label: String, val gains: Map<String, Float>)
    val PRESETS = listOf(
        Preset("Tutto", ALL.associate { it.id to 1f }),
        Preset("Senza voce", ALL.associate {
            it.id to if (it.id == "voce_strumenti") 0f else 1f }),
        Preset("Solo voce", ALL.associate {
            it.id to if (it.id == "voce_strumenti") 1f else 0f }),
        Preset("Ritmica", mapOf(
            "batteria" to 1f, "basso" to 1f, "altro" to 0.35f,
            "voce_strumenti" to 0f, "chitarra" to 0.35f,
            "pianoforte" to 0.35f)),
        Preset("Base + voce guida", ALL.associate {
            it.id to if (it.id == "voce_strumenti") 0.25f else 1f }),
    )
}

data class InstrumentResult(
    val stems: Map<String, File>,
    val baseWav: File,
    val voceWav: File,
    val elapsedMs: Long,
    val backend: String,
    val commonScale: Float,
)

/**
 * Separazione HTDemucs streaming su disco.
 *
 * Memoria: input raw già su disco, accumulo overlap-add in 6 file raw
 * temporanei + pesi, mai 6 stem interi in RAM. Sessione ORT con
 * ottimizzazione grafo DISATTIVATA (nella prova Luce l'ottimizzazione
 * causava OOM), arena/mem-pattern off, 2 thread intra-op.
 */
object InstrumentEngine {
    fun separate(
        rawMix: File,
        frames: Long,
        modelFile: File,
        outDir: File,
        onProgress: (Float, String) -> Unit,
        isCancelled: () -> Boolean,
        onBlock: (Int, Int, Long) -> Unit = { _, _, _ -> },
    ): InstrumentResult {
        val t0 = System.currentTimeMillis()
        outDir.mkdirs()
        val seg = InstrumentModel.SEGMENT
        val stride = seg - InstrumentModel.OVERLAP
        val chunks = maxOf(1, ((frames + stride - 1) / stride).toInt())
        val window = FloatArray(seg) { i ->
            when {
                i < InstrumentModel.OVERLAP ->
                    i.toFloat() / InstrumentModel.OVERLAP
                i >= seg - InstrumentModel.OVERLAP ->
                    (seg - 1 - i).toFloat() / InstrumentModel.OVERLAP
                else -> 1f
            }
        }
        val rawStems = InstrumentStems.ALL.map {
            File(outDir, it.id + ".raw").apply { if (exists()) delete() }
        }
        val weightRaw = File(outDir, "strumenti_pesi.raw").apply {
            if (exists()) delete()
        }
        // Prealloca accumuli a zero (6 stem + pesi), poi accesso casuale.
        for (f in rawStems + weightRaw) {
            RandomAccessFile(f, "rw").use { it.setLength(frames * 8) }
        }
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
            setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
        }
        AppState.addLog(
            "Strumenti: HTDemucs 6s personale, segmento $seg, overlap 25%, " +
                "ORT graph-opt OFF, arena/pattern OFF, 2 thread")
        val input = FloatArray(2 * seg)
        try {
            env.createSession(modelFile.absolutePath, opts).use { session ->
                RandomAccessFile(rawMix, "r").use { mixRaf ->
                    val stemRafs = rawStems.map { RandomAccessFile(it, "rw") }
                    val weightRaf = RandomAccessFile(weightRaw, "rw")
                    try {
                        for (chunk in 0 until chunks) {
                            if (isCancelled())
                                throw InterruptedException("Separazione annullata")
                            val blockStart = System.currentTimeMillis()
                            val start = chunk.toLong() * stride
                            val count = min(seg.toLong(), frames - start).toInt()
                            input.fill(0f)
                            // rawMix interleaved L,R -> input [1,2,seg]
                            val bytes = ByteArray(count * 8)
                            mixRaf.seek(start * 8)
                            var got = 0
                            while (got < bytes.size) {
                                val r = mixRaf.read(bytes, got, bytes.size - got)
                                if (r < 0) break
                                got += r
                            }
                            val fb = ByteBuffer.wrap(bytes)
                                .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                            for (i in 0 until count) {
                                input[i] = fb.get(i * 2)
                                input[seg + i] = fb.get(i * 2 + 1)
                            }
                            val shape = longArrayOf(1, 2, seg.toLong())
                            val stems: Array<Array<Array<FloatArray>>> =
                                OnnxTensor.createTensor(
                                    env, FloatBuffer.wrap(input), shape).use { tensor ->
                                    session.run(mapOf("mix" to tensor)).use { result ->
                                        @Suppress("UNCHECKED_CAST")
                                        result[0].value as Array<Array<Array<FloatArray>>>
                                    }
                                }
                            val rows = stems[0]
                            require(rows.size == 6) {
                                "Output HTDemucs inatteso: ${rows.size} stem" }
                            // Overlap-add su disco per stem.
                            for (s in 0 until 6) {
                                accumulate(stemRafs[s], start, count, window,
                                    rows[s][0], rows[s][1])
                            }
                            accumulateWeight(weightRaf, start, count, window)
                            val done = chunk + 1
                            onBlock(done, chunks,
                                System.currentTimeMillis() - blockStart)
                            onProgress(done.toFloat() / chunks,
                                "Strumenti: blocco $done/$chunks")
                        }
                    } finally {
                        stemRafs.forEach { runCatching { it.close() } }
                        runCatching { weightRaf.close() }
                    }
                }
            }
        } catch (e: OutOfMemoryError) {
            throw IllegalStateException(
                "Memoria insufficiente per Strumenti sul telefono: chiudi altre " +
                    "app o usa Server casa. Nessun ripiego silenzioso.", e)
        }

        // Normalizzazione comune: picco massimo tra stem e base/voce.
        var peak = 0f
        for (f in rawStems) {
            peak = maxOf(peak, scanPeak(f, weightRaw, frames))
        }
        // Base = somma non-voce: picco calcolato in scrittura con scala
        // prudente aggiuntiva se serve, dichiarata nel log.
        val scale = if (peak > 0.891f) 0.891f / peak else 1f
        val stemFiles = mutableMapOf<String, File>()
        InstrumentStems.ALL.forEachIndexed { idx, stem ->
            val out = File(outDir, stem.fileName)
            writeWavFromRaw(rawStems[idx], weightRaw, frames, scale, out)
            stemFiles[stem.id] = out
        }
        val voce = File(outDir, "voce.wav")
        stemFiles["voce_strumenti"]!!.copyTo(voce, overwrite = true)
        val base = File(outDir, "base.wav")
        writeBaseWav(rawStems, weightRaw, frames, scale, base)
        rawStems.forEach { it.delete() }
        weightRaw.delete()
        InstrumentStems.writeManifest(outDir, "telefono")
        return InstrumentResult(
            stems = stemFiles, baseWav = base, voceWav = voce,
            elapsedMs = System.currentTimeMillis() - t0,
            backend = "HTDemucs 6s CPU 2 thread, graph-opt OFF",
            commonScale = scale,
        )
    }

    private fun accumulate(
        raf: RandomAccessFile, start: Long, count: Int,
        window: FloatArray, left: FloatArray, right: FloatArray,
    ) {
        val bytes = ByteArray(count * 8)
        raf.seek(start * 8)
        var got = 0
        while (got < bytes.size) {
            val r = raf.read(bytes, got, bytes.size - got)
            if (r < 0) break
            got += r
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val fb = buf.asFloatBuffer()
        for (i in 0 until count) {
            val w = window[i]
            fb.put(i * 2, fb.get(i * 2) + left[i] * w)
            fb.put(i * 2 + 1, fb.get(i * 2 + 1) + right[i] * w)
        }
        raf.seek(start * 8)
        raf.write(bytes)
    }

    private fun accumulateWeight(
        raf: RandomAccessFile, start: Long, count: Int, window: FloatArray,
    ) {
        // Pesi duplicati L/R per riusare lo stesso layout interleaved.
        val ones = FloatArray(count) { 1f }
        accumulate(raf, start, count, window, ones, ones)
    }

    private fun readBlock(
        raf: RandomAccessFile, pos: Long, count: Int,
    ): FloatArray {
        val bytes = ByteArray(count * 8)
        raf.seek(pos * 8)
        var got = 0
        while (got < bytes.size) {
            val r = raf.read(bytes, got, bytes.size - got)
            if (r < 0) break
            got += r
        }
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer()
        return FloatArray(count * 2) { fb.get(it) }
    }

    private fun scanPeak(raw: File, weightRaw: File, frames: Long): Float {
        var peak = 0f
        RandomAccessFile(raw, "r").use { raf ->
            RandomAccessFile(weightRaw, "r").use { wraf ->
                var pos = 0L
                while (pos < frames) {
                    val count = min(8192L, frames - pos).toInt()
                    val data = readBlock(raf, pos, count)
                    val weights = readBlock(wraf, pos, count)
                    for (i in data.indices) {
                        val w = weights[i].coerceAtLeast(1e-8f)
                        peak = maxOf(peak, abs(data[i] / w))
                    }
                    pos += count
                }
            }
        }
        return peak
    }

    private fun wavHeader(frames: Long): ByteArray {
        val dataBytes = frames * 4
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt())
            put("WAVE".toByteArray()); put("fmt ".toByteArray())
            putInt(16); putShort(1); putShort(2)
            putInt(TARGET_SR); putInt(TARGET_SR * 4); putShort(4); putShort(16)
            put("data".toByteArray()); putInt(dataBytes.toInt())
        }.array()
    }

    private fun writeWavFromRaw(
        raw: File, weightRaw: File, frames: Long, scale: Float, out: File,
    ) {
        RandomAccessFile(raw, "r").use { raf ->
            RandomAccessFile(weightRaw, "r").use { wraf ->
                BufferedOutputStream(out.outputStream()).use { os ->
                    os.write(wavHeader(frames))
                    var pos = 0L
                    val buf = ByteBuffer.allocate(8192 * 4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                    while (pos < frames) {
                        val count = min(8192L, frames - pos).toInt()
                        val data = readBlock(raf, pos, count)
                        val weights = readBlock(wraf, pos, count)
                        buf.clear()
                        for (i in data.indices) {
                            val v = data[i] /
                                weights[i].coerceAtLeast(1e-8f) * scale
                            buf.putShort((v * 32767f).roundToInt()
                                .coerceIn(-32768, 32767).toShort())
                        }
                        os.write(buf.array(), 0, buf.position())
                        pos += count
                    }
                }
            }
        }
    }

    private fun writeBaseWav(
        rawStems: List<File>, weightRaw: File, frames: Long,
        scale: Float, out: File,
    ) {
        // Indice 3 = voce: base = batteria+basso+altro+chitarra+pianoforte.
        val indexes = listOf(0, 1, 2, 4, 5)
        val rafs = indexes.map { RandomAccessFile(rawStems[it], "r") }
        try {
            RandomAccessFile(weightRaw, "r").use { wraf ->
                // Picco base per eventuale scala extra dichiarata.
                var peak = 0f
                var pos = 0L
                while (pos < frames) {
                    val count = min(8192L, frames - pos).toInt()
                    val weights = readBlock(wraf, pos, count)
                    val blocks = rafs.map { readBlock(it, pos, count) }
                    for (i in 0 until count * 2) {
                        var v = 0f
                        for (b in blocks) v += b[i]
                        peak = maxOf(peak,
                            abs(v / weights[i].coerceAtLeast(1e-8f) * scale))
                    }
                    pos += count
                }
                val extra = if (peak > 0.891f) 0.891f / peak else 1f
                if (extra < 1f) AppState.addLog(
                    "Strumenti: base con guadagno sicurezza %.2f dB"
                        .format(ChoirLogic.gainDb(extra)))
                BufferedOutputStream(out.outputStream()).use { os ->
                    os.write(wavHeader(frames))
                    pos = 0L
                    val buf = ByteBuffer.allocate(8192 * 4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                    while (pos < frames) {
                        val count = min(8192L, frames - pos).toInt()
                        val weights = readBlock(wraf, pos, count)
                        val blocks = rafs.map { readBlock(it, pos, count) }
                        buf.clear()
                        for (i in 0 until count * 2) {
                            var v = 0f
                            for (b in blocks) v += b[i]
                            v = v / weights[i].coerceAtLeast(1e-8f) *
                                scale * extra
                            buf.putShort((v * 32767f).roundToInt()
                                .coerceIn(-32768, 32767).toShort())
                        }
                        os.write(buf.array(), 0, buf.position())
                        pos += count
                    }
                }
            }
        } finally {
            rafs.forEach { runCatching { it.close() } }
        }
    }
}
