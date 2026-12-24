package com.davide.vocelibera.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import java.util.EnumSet
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos

data class SeparationResult(
    val baseWav: File,
    val voceWav: File,
    val frames: Long,
    val elapsedMs: Long,
    val backend: String,
    /** Solo "Mantieni i cori": voce principale e cori/seconde voci. */
    val leadWav: File? = null,
    val coriWav: File? = null,
    /** Guadagno comune applicato agli stem (1 = nessuno), dichiarato. */
    val commonScale: Float = 1f,
    val choirElapsedMs: Long = 0,
)

/** Configurazioni motore provabili dal benchmark interno. */
enum class EngineConfig(val label: String) {
    CPU_ALL("CPU tutti i core"),
    CPU_4("CPU 4 thread"),
    XNN_ALL("XNNPACK tutti i core"),
    XNN_4("XNNPACK 4 thread"),
    NNAPI_FP16("NNAPI/NPU FP16"),
}

/**
 * Motore MDX-Net locale: STFT -> rete ONNX -> iSTFT, a blocchi con margine
 * di contesto (come UVR). Tutto su disco in streaming, RAM contenuta.
 * Il modello prevede la base; voce = mix - base * compensate.
 */
object MdxEngine {
    private const val HOP = 1024
    private const val DIM_T = 256
    private const val CHUNK = HOP * (DIM_T - 1) // 261120 campioni (~5,9 s)
    // Margine di contesto dal ModelSpec: Rapido 0,5 s/lato (meno blocchi,
    // qualità quasi identica nelle prove), HQ e Cori 1 s/lato.
    private fun marginFor(spec: ModelSpec) = spec.margin

    private fun createSession(
        env: OrtEnvironment, modelFile: File, config: EngineConfig,
    ): OrtSession {
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setExecutionMode(OrtSession.SessionOptions.ExecutionMode.PARALLEL)
            setInterOpNumThreads(2)
            when (config) {
                EngineConfig.CPU_ALL -> setIntraOpNumThreads(cores)
                EngineConfig.CPU_4 -> setIntraOpNumThreads(4)
                EngineConfig.XNN_ALL -> {
                    setIntraOpNumThreads(cores)
                    addXnnpack(mapOf("intra_op_num_threads" to cores.toString()))
                }
                EngineConfig.XNN_4 -> {
                    setIntraOpNumThreads(4)
                    addXnnpack(mapOf("intra_op_num_threads" to "4"))
                }
                EngineConfig.NNAPI_FP16 -> {
                    setIntraOpNumThreads(cores)
                    addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                }
            }
        }
        return env.createSession(modelFile.absolutePath, opts)
    }

    /**
     * Benchmark reale: un'inferenza completa per configurazione.
     * Ritorna (configurazione, millisecondi) solo per quelle riuscite.
     */
    fun benchmark(
        modelFile: File, spec: ModelSpec,
        onLine: (String) -> Unit = {},
    ): List<Pair<EngineConfig, Long>> {
        val env = OrtEnvironment.getEnvironment()
        val input = FloatArray(4 * spec.dimF * DIM_T) { i ->
            ((i % 997) - 498) / 4980f
        }
        val shape = longArrayOf(1, 4, spec.dimF.toLong(), DIM_T.toLong())
        val results = mutableListOf<Pair<EngineConfig, Long>>()
        for (config in EngineConfig.entries) {
            try {
                createSession(env, modelFile, config).use { session ->
                    val t = System.nanoTime()
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
                        session.run(mapOf("input" to tensor)).use { it[0] }
                    }
                    val ms = (System.nanoTime() - t) / 1_000_000
                    results += config to ms
                    onLine("Benchmark ${config.label}: ${ms} ms/blocco")
                }
            } catch (e: Exception) {
                onLine("Benchmark ${config.label}: non disponibile (${e.message?.take(80)})")
            }
        }
        return results.sortedBy { it.second }
    }

    /**
     * Una passata MDX: raw float stereo in -> raw float stereo out
     * (output diretto del modello, nessuna normalizzazione).
     * Ritorna (backend, millisecondi).
     */
    private fun runModel(
        rawInput: File,
        frames: Long,
        modelFile: File,
        spec: ModelSpec,
        rawOutput: File,
        onProgress: (Float, String) -> Unit,
        isCancelled: () -> Boolean,
        config: EngineConfig,
        onBlock: (done: Int, total: Int, elapsedMs: Long) -> Unit,
        labelPrefix: String,
    ): Pair<String, Long> {
        val t0 = System.currentTimeMillis()
        val nFft = spec.nFft
        val dimF = spec.dimF
        val dimT = spec.dimT
        val chunk = HOP * (dimT - 1)
        val fft = Fft(nFft)
        val window = FloatArray(nFft) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i / nFft)).toFloat() // Hann periodica
        }
        val winSq = FloatArray(nFft) { window[it] * window[it] }
        val margin = marginFor(spec)
        val gen = chunk - 2 * margin
        require(gen > 0) { "Margine modello non valido per ${spec.label}" }

        val env = OrtEnvironment.getEnvironment()
        var backend = config.label
        val session: OrtSession = try {
            createSession(env, modelFile, config)
        } catch (e: Exception) {
            backend = EngineConfig.CPU_ALL.label + " (ripiego)"
            createSession(env, modelFile, EngineConfig.CPU_ALL)
        }

        val input = FloatArray(4 * dimF * dimT)
        val re = FloatArray(nFft)
        val im = FloatArray(nFft)
        val totalChunks = ((frames + gen - 1) / gen).toInt().coerceAtLeast(1)

        try {
            RandomAccessFile(rawInput, "r").use { raf ->
                BufferedOutputStream(rawOutput.outputStream(), 64 * 1024).use { out ->
                    val bb = ByteBuffer.allocate(gen * 8).order(ByteOrder.LITTLE_ENDIAN)
                    for (chunkIdx in 0 until totalChunks) {
                        if (isCancelled()) throw InterruptedException("Separazione annullata")
                        val genStart = chunkIdx.toLong() * gen
                        val seg = readRawSegment(raf, genStart - margin, chunk, frames)

                        // ---- STFT -> tensore [1,4,dimF,dimT] ----
                        input.fill(0f)
                        for (ch in 0..1) {
                            for (frame in 0 until dimT) {
                                val center = frame * HOP
                                for (i in 0 until nFft) {
                                    val idx = center - nFft / 2 + i
                                    val src = when {
                                        idx < 0 -> -idx
                                        idx >= chunk -> 2 * (chunk - 1) - idx
                                        else -> idx
                                    }.coerceIn(0, chunk - 1)
                                    re[i] = seg[ch][src] * window[i]
                                    im[i] = 0f
                                }
                                fft.forward(re, im)
                                val planeRe = (ch * 2) * dimF * dimT
                                val planeIm = (ch * 2 + 1) * dimF * dimT
                                for (bin in 3 until dimF) { // bin 0..2 azzerati come UVR
                                    input[planeRe + bin * dimT + frame] = re[bin]
                                    input[planeIm + bin * dimT + frame] = im[bin]
                                }
                            }
                        }

                        // ---- Inferenza ONNX ----
                        val shape = longArrayOf(1, 4, dimF.toLong(), dimT.toLong())
                        val output: FloatArray = OnnxTensor.createTensor(
                            env, FloatBuffer.wrap(input), shape
                        ).use { tensor ->
                            session.run(mapOf("input" to tensor)).use { result ->
                                val outTensor = result[0] as OnnxTensor
                                val fb = outTensor.floatBuffer
                                val arr = FloatArray(fb.remaining())
                                fb.get(arr)
                                arr
                            }
                        }

                        // ---- iSTFT con overlap-add ----
                        val acc = Array(2) { FloatArray(chunk + nFft) }
                        val wsum = FloatArray(chunk + nFft)
                        for (ch in 0 until 2) {
                            for (frame in 0 until dimT) {
                                re.fill(0f); im.fill(0f)
                                val planeRe = (ch * 2) * dimF * dimT
                                val planeIm = (ch * 2 + 1) * dimF * dimT
                                for (bin in 0 until dimF) {
                                    re[bin] = output[planeRe + bin * dimT + frame]
                                    im[bin] = output[planeIm + bin * dimT + frame]
                                }
                                for (bin in 1 until nFft / 2) {
                                    re[nFft - bin] = re[bin]
                                    im[nFft - bin] = -im[bin]
                                }
                                fft.inverse(re, im)
                                val start = frame * HOP
                                for (i in 0 until nFft) {
                                    acc[ch][start + i] += re[i] * window[i]
                                    if (ch == 0) wsum[start + i] += winSq[i]
                                }
                            }
                        }
                        bb.clear()
                        for (i in 0 until gen) {
                            val idx = margin + nFft / 2 + i
                            val w = if (wsum[idx] > 1e-8f) wsum[idx] else 1f
                            if (bb.remaining() < 8) {
                                out.write(bb.array(), 0, bb.position()); bb.clear()
                            }
                            bb.putFloat(acc[0][idx] / w)
                            bb.putFloat(acc[1][idx] / w)
                        }
                        if (bb.position() > 0) out.write(bb.array(), 0, bb.position())

                        val done = chunkIdx + 1
                        onBlock(done, totalChunks,
                            System.currentTimeMillis() - t0)
                        val elapsed = (System.currentTimeMillis() - t0) / 1000.0
                        val eta = if (done > 0) elapsed / done * (totalChunks - done) else 0.0
                        onProgress(
                            done.toFloat() / totalChunks,
                            labelPrefix + "Blocco $done di $totalChunks · " +
                                "trascorsi ${elapsed.toInt()}s" +
                                if (eta > 1) " · restano circa ${eta.toInt()}s" else ""
                        )
                    }
                }
            }
        } finally {
            runCatching { session.close() }
        }
        return backend to (System.currentTimeMillis() - t0)
    }

    fun separate(
        rawMix: File,
        frames: Long,
        modelFile: File,
        spec: ModelSpec,
        outDir: File,
        onProgress: (Float, String) -> Unit,
        isCancelled: () -> Boolean,
        config: EngineConfig = EngineConfig.CPU_ALL,
        onBlock: (done: Int, total: Int, elapsedMs: Long) -> Unit = { _, _, _ -> },
        keepChoirs: Boolean = false,
        choirModelFile: File? = null,
        choirConfig: EngineConfig = EngineConfig.CPU_ALL,
    ): SeparationResult {
        val t0 = System.currentTimeMillis()
        outDir.mkdirs()
        val rawBase = File(outDir, "base.raw")
        val baseWav = File(outDir, ChoirLogic.Files.BASE)
        val voceWav = File(outDir, ChoirLogic.Files.VOCE)

        if (!keepChoirs) {
            // Percorso predefinito invariato: base prevista, voce residuo,
            // normalizzazione comune a -1 dBFS.
            val (backend, _) = runModel(
                rawMix, frames, modelFile, spec, rawBase,
                onProgress, isCancelled, config, onBlock, "")
            val (peakBase, peakVoc) = peaks(rawMix, rawBase, frames, spec.compensate)
            val scale = ChoirLogic.commonScale(listOf(peakBase, peakVoc))
            writeWavMix(baseWav, frames, rawBase, 1f, scale = scale)
            writeWavMix(voceWav, frames, rawMix, 1f, rawBase,
                subtractBCompensate = spec.compensate, scale = scale)
            return SeparationResult(
                baseWav, voceWav, frames,
                System.currentTimeMillis() - t0, backend,
                commonScale = scale,
            )
        }

        // "Mantieni i cori" (v2.4.0): prima passata base/voci complete,
        // seconda passata KARA_2 sulle voci complete. Output diretto
        // KARA_2 = cori/seconde voci; voce principale = voci - cori*1.065.
        val kara = Models.CORI
        val karaFile = choirModelFile
            ?: throw IllegalStateException(
                "Modello Cori non scaricato: scaricalo in Motore/Server " +
                    "oppure disattiva Mantieni i cori.")
        val (backend, _) = runModel(
            rawMix, frames, modelFile, spec, rawBase,
            { p, label -> onProgress(p * 0.52f, "Passata 1/2 base e voci · $label") },
            isCancelled, config, onBlock, "")
        if (isCancelled()) throw InterruptedException("Separazione annullata")
        val rawVoce = File(outDir, "voce.raw")
        writeRawDerived(rawVoce, frames, rawMix, 1f, rawBase, spec.compensate)
        val rawCori = File(outDir, "cori.raw")
        val (choirBackend, choirMs) = runModel(
            rawVoce, frames, karaFile, kara, rawCori,
            { p, label ->
                onProgress(0.52f + p * 0.43f,
                    "Passata 2/2 cori (sperimentale) · $label")
            },
            isCancelled, choirConfig, onBlock, "")
        onProgress(0.97f, "Scrivo base, voce principale e cori…")
        // Guadagno comune a stem e mix preset: rapporti invariati,
        // cori mai alzati in silenzio, niente clipping duro.
        val pk = choirPeaks(rawBase, rawVoce, rawCori, frames)
        val scale = ChoirLogic.commonScale(pk.all())
        writeWavMix(baseWav, frames, rawBase, 1f, scale = scale)
        writeWavMix(voceWav, frames, rawVoce, 1f, scale = scale)
        val leadWav = File(outDir, ChoirLogic.Files.LEAD)
        val coriWav = File(outDir, ChoirLogic.Files.CORI)
        writeWavMix(leadWav, frames, rawVoce, 1f, rawCori,
            subtractBCompensate = ChoirLogic.COMPENSATION, scale = scale)
        writeWavMix(coriWav, frames, rawCori, 1f, scale = scale)
        onProgress(1f, "Base, voce principale e cori pronti")
        return SeparationResult(
            baseWav, voceWav, frames,
            System.currentTimeMillis() - t0,
            "$backend + cori $choirBackend",
            leadWav = leadWav, coriWav = coriWav,
            commonScale = scale, choirElapsedMs = choirMs,
        )
    }
}
