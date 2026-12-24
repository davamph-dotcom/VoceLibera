package com.davide.vocelibera.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

const val TARGET_SR = 44100

data class AudioInfo(val title: String, val durationMs: Long, val sampleRate: Int, val channels: Int)

/** Legge titolo/durata senza decodificare tutto. */
fun probeAudio(ctx: Context, uri: Uri, fallbackTitle: String): AudioInfo {
    val ex = MediaExtractor()
    try {
        ex.setDataSource(ctx, uri, null)
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (!mime.startsWith("audio/")) continue
            val dur = if (f.containsKey(MediaFormat.KEY_DURATION))
                f.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L
            val sr = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else TARGET_SR
            val ch = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            return AudioInfo(fallbackTitle, dur, sr, ch)
        }
        throw IllegalStateException("Nessuna traccia audio nel file scelto.")
    } finally {
        ex.release()
    }
}

/**
 * Decodifica qualsiasi formato supportato da Android (MP3, M4A/AAC, FLAC, WAV,
 * OGG/Opus...) in un file raw float32 stereo interleaved a 44.1 kHz.
 * Streaming su disco: la RAM resta bassa anche con canzoni lunghe.
 * Ritorna il numero di frame (campioni per canale).
 */
fun decodeToRaw44100(
    ctx: Context, uri: Uri, outRaw: File,
    onProgress: (Float) -> Unit = {},
    isCancelled: () -> Boolean = { false },
): Long {
    val nativeRaw = File(outRaw.parentFile, outRaw.name + ".native")
    var nativeSr = TARGET_SR
    var nativeFrames = 0L

    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(ctx, uri, null)
        var track = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) { track = i; format = f; break }
        }
        if (track < 0 || format == null) throw IllegalStateException("Nessuna traccia audio nel file.")
        extractor.selectTrack(track)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        nativeSr = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE))
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else TARGET_SR
        var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION))
            format.getLong(MediaFormat.KEY_DURATION) else 0L

        codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        val out = BufferedOutputStream(nativeRaw.outputStream(), 64 * 1024)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var pcmFloat = false
        val byteBuf = ByteBuffer.allocate(8192 * 4).order(ByteOrder.LITTLE_ENDIAN)

        fun writeStereo(l: Float, r: Float) {
            if (byteBuf.remaining() < 8) {
                out.write(byteBuf.array(), 0, byteBuf.position()); byteBuf.clear()
            }
            byteBuf.putFloat(l); byteBuf.putFloat(r)
            nativeFrames++
        }

        while (!outputDone) {
            if (isCancelled()) throw InterruptedException("Annullato")
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)!!
                    val size = extractor.readSampleData(inBuf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val of = codec.outputFormat
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                        nativeSr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING))
                        pcmFloat = of.getInteger(MediaFormat.KEY_PCM_ENCODING) ==
                            android.media.AudioFormat.ENCODING_PCM_FLOAT
                }
                outIdx >= 0 -> {
                    val buf = codec.getOutputBuffer(outIdx)!!
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    buf.order(ByteOrder.LITTLE_ENDIAN)
                    if (pcmFloat) {
                        val fb = buf.asFloatBuffer()
                        val total = fb.remaining()
                        var i = 0
                        while (i + channels <= total) {
                            val l = fb.get(i)
                            val r = if (channels > 1) fb.get(i + 1) else l
                            writeStereo(l, r)
                            i += channels
                        }
                    } else {
                        val sb = buf.asShortBuffer()
                        val total = sb.remaining()
                        var i = 0
                        while (i + channels <= total) {
                            val l = sb.get(i) / 32768f
                            val r = if (channels > 1) sb.get(i + 1) / 32768f else l
                            writeStereo(l, r)
                            i += channels
                        }
                    }
                    if (durationUs > 0 && info.presentationTimeUs > 0) {
                        onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
        if (byteBuf.position() > 0) out.write(byteBuf.array(), 0, byteBuf.position())
        out.flush(); out.close()
    } finally {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        extractor.release()
    }

    if (nativeFrames == 0L) throw IllegalStateException("Decodifica audio vuota: formato non supportato?")

    if (nativeSr == TARGET_SR) {
        if (outRaw.exists()) outRaw.delete()
        nativeRaw.renameTo(outRaw)
        return nativeFrames
    }
    // Ricampionamento lineare in streaming (44.1k è il riferimento del modello).
    val outFrames = (nativeFrames.toDouble() * TARGET_SR / nativeSr).toLong()
    RandomAccessFile(nativeRaw, "r").use { raf ->
        BufferedOutputStream(outRaw.outputStream(), 64 * 1024).use { out ->
            val bb = ByteBuffer.allocate(8192 * 4).order(ByteOrder.LITTLE_ENDIAN)
            val cache = FloatArray(2 * 4096)
            var cacheStart = -1L
            fun sample(frame: Long, ch: Int): Float {
                val f = frame.coerceIn(0, nativeFrames - 1)
                if (cacheStart < 0 || f < cacheStart || f >= cacheStart + 4096) {
                    cacheStart = f
                    raf.seek(f * 8)
                    val bytes = ByteArray(4096 * 8)
                    val read = raf.read(bytes)
                    val fb = ByteBuffer.wrap(bytes, 0, maxOf(0, read))
                        .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    cache.fill(0f)
                    fb.get(cache, 0, min(cache.size, fb.remaining()))
                }
                return cache[((f - cacheStart) * 2 + ch).toInt()]
            }
            val ratio = nativeSr.toDouble() / TARGET_SR
            for (i in 0 until outFrames) {
                val pos = i * ratio
                val i0 = pos.toLong()
                val frac = (pos - i0).toFloat()
                for (ch in 0..1) {
                    val a = sample(i0, ch)
                    val b = sample(i0 + 1, ch)
                    if (bb.remaining() < 4) { out.write(bb.array(), 0, bb.position()); bb.clear() }
                    bb.putFloat(a + (b - a) * frac)
                }
                if (i % 44100L == 0L) onProgress(i.toFloat() / outFrames)
            }
            if (bb.position() > 0) out.write(bb.array(), 0, bb.position())
        }
    }
    nativeRaw.delete()
    return outFrames
}

/** Legge un segmento stereo dal raw float (zero-padding fuori dai bordi). */
fun readRawSegment(raf: RandomAccessFile, startFrame: Long, frames: Int, totalFrames: Long): Array<FloatArray> {
    val left = FloatArray(frames)
    val right = FloatArray(frames)
    val from = maxOf(0L, startFrame)
    val to = min(totalFrames, startFrame + frames)
    if (to > from) {
        val count = (to - from).toInt()
        val bytes = ByteArray(count * 8)
        raf.seek(from * 8)
        raf.readFully(bytes)
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val dst = (from - startFrame).toInt()
        for (i in 0 until count) {
            left[dst + i] = fb.get(i * 2)
            right[dst + i] = fb.get(i * 2 + 1)
        }
    }
    return arrayOf(left, right)
}

private fun wavHeader(dataBytes: Long, sampleRate: Int = TARGET_SR, channels: Int = 2): ByteArray {
    val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray()); bb.putInt((36 + dataBytes).toInt())
    bb.put("WAVE".toByteArray()); bb.put("fmt ".toByteArray())
    bb.putInt(16); bb.putShort(1); bb.putShort(channels.toShort())
    bb.putInt(sampleRate); bb.putInt(sampleRate * channels * 2)
    bb.putShort((channels * 2).toShort()); bb.putShort(16)
    bb.put("data".toByteArray()); bb.putInt(dataBytes.toInt())
    return bb.array()
}

/**
 * Scrive un WAV PCM16 mixando fino a due sorgenti raw float con guadagni.
 * Se la seconda sorgente è null, scrive solo la prima.
 */
fun writeWavMix(
    outFile: File, frames: Long,
    rawA: File, gainA: Float,
    rawB: File? = null, gainB: Float = 0f,
    subtractBCompensate: Float = 0f, // se >0: out = A - B*compensate (voce da mix-base)
    scale: Float = 1f,
) {
    val rafA = RandomAccessFile(rawA, "r")
    val rafB = rawB?.let { RandomAccessFile(it, "r") }
    try {
        BufferedOutputStream(outFile.outputStream(), 64 * 1024).use { out ->
            out.write(wavHeader(frames * 4))
            val block = 16384
            var pos = 0L
            val bb = ByteBuffer.allocate(block * 4).order(ByteOrder.LITTLE_ENDIAN)
            while (pos < frames) {
                val count = min(block.toLong(), frames - pos).toInt()
                val a = readRawSegment(rafA, pos, count, frames)
                val b = rafB?.let { readRawSegment(it, pos, count, frames) }
                bb.clear()
                for (i in 0 until count) {
                    for (ch in 0..1) {
                        var v = a[ch][i] * gainA
                        if (b != null) {
                            v = if (subtractBCompensate > 0f)
                                v - b[ch][i] * subtractBCompensate
                            else v + b[ch][i] * gainB
                        }
                        v *= scale
                        val s = (v.coerceIn(-1f, 1f) * 32767f).roundToInt()
                        bb.putShort(s.toShort())
                    }
                }
                out.write(bb.array(), 0, bb.position())
                pos += count
            }
        }
    } finally {
        rafA.close(); rafB?.close()
    }
}

/** Picco massimo di (A) e di (A - B*compensate), per normalizzare senza clipping. */
fun peaks(rawMix: File, rawBase: File, frames: Long, compensate: Float): Pair<Float, Float> {
    var peakBase = 0f
    var peakVoc = 0f
    RandomAccessFile(rawMix, "r").use { rafMix ->
        RandomAccessFile(rawBase, "r").use { rafBase ->
            var pos = 0L
            val block = 16384
            while (pos < frames) {
                val count = min(block.toLong(), frames - pos).toInt()
                val mix = readRawSegment(rafMix, pos, count, frames)
                val base = readRawSegment(rafBase, pos, count, frames)
                for (ch in 0..1) for (i in 0 until count) {
                    peakBase = maxOf(peakBase, abs(base[ch][i]))
                    peakVoc = maxOf(peakVoc, abs(mix[ch][i] - base[ch][i] * compensate))
                }
                pos += count
            }
        }
    }
    return peakBase to peakVoc
}

/**
 * Scrive un raw float derivato: out = A*gainA - B*subtractB (se B c'è).
 * Usato per la traccia voci complete (mix - base*comp) da dare in pasto
 * alla seconda passata cori, senza normalizzazione intermedia: i livelli
 * relativi restano quelli reali e il guadagno comune si applica solo
 * agli WAV finali, dichiarato nel log.
 */
fun writeRawDerived(
    outFile: File, frames: Long,
    rawA: File, gainA: Float,
    rawB: File? = null, subtractB: Float = 0f,
) {
    val rafA = RandomAccessFile(rawA, "r")
    val rafB = rawB?.let { RandomAccessFile(it, "r") }
    try {
        BufferedOutputStream(outFile.outputStream(), 64 * 1024).use { out ->
            val block = 16384
            var pos = 0L
            val bb = ByteBuffer.allocate(block * 8).order(ByteOrder.LITTLE_ENDIAN)
            while (pos < frames) {
                val count = min(block.toLong(), frames - pos).toInt()
                val a = readRawSegment(rafA, pos, count, frames)
                val b = rafB?.let { readRawSegment(it, pos, count, frames) }
                bb.clear()
                for (i in 0 until count) {
                    for (ch in 0..1) {
                        var v = a[ch][i] * gainA
                        if (b != null) v -= b[ch][i] * subtractB
                        bb.putFloat(v)
                    }
                }
                out.write(bb.array(), 0, bb.position())
                pos += count
            }
        }
    } finally {
        rafA.close(); rafB?.close()
    }
}

data class ChoirPeaks(
    val base: Float,
    val voce: Float,
    val lead: Float,
    val cori: Float,
    val baseCori: Float,
    val baseLead: Float,
    val tutto: Float,
) {
    fun all(): List<Float> =
        listOf(base, voce, lead, cori, baseCori, baseLead, tutto)
}

/**
 * Picchi di stem e mix preset "Mantieni i cori" dai raw float:
 * base, voci complete, cori diretti KARA_2, voce principale residuo
 * (voci - cori*1.065) e somme base+cori / base+principale / tutto.
 * Serve al guadagno comune anti-clipping senza alterare i rapporti.
 */
fun choirPeaks(
    rawBase: File, rawVoce: File, rawCori: File, frames: Long,
): ChoirPeaks {
    var pBase = 0f; var pVoce = 0f; var pLead = 0f; var pCori = 0f
    var pBaseCori = 0f; var pBaseLead = 0f; var pTutto = 0f
    RandomAccessFile(rawBase, "r").use { rafBase ->
        RandomAccessFile(rawVoce, "r").use { rafVoce ->
            RandomAccessFile(rawCori, "r").use { rafCori ->
                var pos = 0L
                val block = 16384
                while (pos < frames) {
                    val count = min(block.toLong(), frames - pos).toInt()
                    val base = readRawSegment(rafBase, pos, count, frames)
                    val voce = readRawSegment(rafVoce, pos, count, frames)
                    val cori = readRawSegment(rafCori, pos, count, frames)
                    for (ch in 0..1) for (i in 0 until count) {
                        val b = base[ch][i]
                        val v = voce[ch][i]
                        val c = cori[ch][i]
                        val lead = ChoirLogic.leadSample(v, c)
                        pBase = maxOf(pBase, abs(b))
                        pVoce = maxOf(pVoce, abs(v))
                        pLead = maxOf(pLead, abs(lead))
                        pCori = maxOf(pCori, abs(c))
                        pBaseCori = maxOf(pBaseCori, abs(b + c))
                        pBaseLead = maxOf(pBaseLead, abs(b + lead))
                        pTutto = maxOf(pTutto, abs(b + lead + c))
                    }
                    pos += count
                }
            }
        }
    }
    return ChoirPeaks(pBase, pVoce, pLead, pCori, pBaseCori, pBaseLead, pTutto)
}
