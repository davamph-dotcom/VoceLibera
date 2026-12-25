package com.davide.vocelibera.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.davide.vocelibera.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Player mixer: legge base.wav + voce.wav (PCM16 stereo 44.1k) e li miscela
 * in tempo reale con guadagni separati. Loop A-B per esercitarsi.
 *
 * Fase 2: tonalità ±12 semitoni e tempo 50–150% in tempo reale sul mix
 * (base + voce guida insieme, coerenti) con il motore locale WSOLA
 * [PitchTempoStream]. Latenza algoritmica dichiarata ~60 ms a 44.1 kHz
 * più il buffer AudioTrack: cambiando tonalità/tempo in ascolto c'è una
 * breve ripresa dal punto corrente. Posizione/durata restano in tempo
 * "brano originale" (seek e loop coerenti); la durata reale cambia col
 * tempo ed è dichiarata in UI.
 *
 * v2.0.1 (media session suite): l'istanza vive nel singleton
 * [com.davide.vocelibera.MixerHub], NON nella UI: uscire dalla schermata
 * o chiudere l'app dalla schermata recenti non ferma la riproduzione,
 * che continua nel foreground service mediaPlayback con notifica,
 * schermata di blocco e cuffie/Bluetooth.
 *
 * Stati distinti:
 * - [isPlaying]: sta suonando adesso;
 * - [paused]: sessione viva ma in pausa (posizione conservata, servizio
 *   e notifica restano, con timeout su pausa lunga gestito dal servizio);
 * - [active]: sessione viva (playing o paused) => il servizio deve
 *   esistere. A fine brano, stop o errore [active] torna false e il
 *   servizio si chiude: niente zombie.
 */
class MixerPlayer {
    val isPlaying = MutableStateFlow(false)
    val paused = MutableStateFlow(false)
    val active = MutableStateFlow(false)
    val positionMs = MutableStateFlow(0L)
    val durationMs = MutableStateFlow(0L)
    val voiceGain = MutableStateFlow(0f)   // default karaoke: solo base
    val baseGain = MutableStateFlow(1f)
    /** Solo progetti "Mantieni i cori": voce principale e cori. */
    val leadGain = MutableStateFlow(0f)
    val coriGain = MutableStateFlow(1f)
    val mutedStems = MutableStateFlow<Set<ChoirLogic.Stem>>(emptySet())
    val soloStems = MutableStateFlow<Set<ChoirLogic.Stem>>(emptySet())
    val hasChoirs = MutableStateFlow(false)
    /** Strumenti personale: gain/mute/solo per id stem. */
    val instrumentGains = MutableStateFlow<Map<String, Float>>(
        InstrumentStems.ALL.associate { it.id to 1f })
    val instrumentMuted = MutableStateFlow<Set<String>>(emptySet())
    val instrumentSolo = MutableStateFlow<Set<String>>(emptySet())
    val hasInstruments = MutableStateFlow(false)
    val loopA = MutableStateFlow<Long?>(null)
    val loopB = MutableStateFlow<Long?>(null)
    val semitones = MutableStateFlow(0)
    val tempoPercent = MutableStateFlow(100)
    val error = MutableStateFlow<String?>(null)

    private var baseFile: File? = null
    private var voceFile: File? = null
    private var leadFile: File? = null
    private var coriFile: File? = null
    private var instrumentFiles: Map<String, File> = emptyMap()
    private var frames: Long = 0
    @Volatile private var seekFrame: Long = -1
    @Volatile private var currentFrame: Long = 0
    @Volatile private var resetProcessor = false
    private var job: Job? = null
    private var track: AudioTrack? = null
    private val scope = CoroutineScope(Dispatchers.IO)

    /** Ducking audio focus (0.2) / volume pieno (1): applicato all'AudioTrack. */
    @Volatile private var volumeFactor = 1f

    /**
     * Generazione di riproduzione: play/stop/seek da fermo la incrementano
     * (la pausa no, così il loop in uscita conserva la posizione udibile),
     * così un loop precedente ancora in chiusura (write bloccante) non
     * può sovrascrivere posizione/stato della sessione nuova.
     */
    @Volatile private var generation = 0

    /** Notifica cambi di stato al servizio (refresh/chiusura). */
    @Volatile var onStateChanged: (() -> Unit)? = null

    val hasTrack: Boolean get() = baseFile != null && voceFile != null

    /**
     * Carica base/voce. Se sono gli stessi file già caricati (rientro
     * in UI, "Apri mixer" sullo stesso brano) NON ferma né azzera:
     * la sessione in corso sopravvive. Ritorna true in quel caso.
     * Con file diversi ferma la sessione precedente senza notificare
     * il servizio: ci pensa il ticker del servizio (o il play subito
     * dopo, che aggiorna titolo/stato) — niente flicker di notifica.
     */
    fun load(
        base: File, voce: File,
        lead: File? = null, cori: File? = null,
        instruments: Map<String, File> = emptyMap(),
    ): Boolean {
        val validInstruments = instruments.filterValues { it.exists() }
        if (baseFile?.absolutePath == base.absolutePath &&
            voceFile?.absolutePath == voce.absolutePath &&
            leadFile?.absolutePath == lead?.absolutePath &&
            coriFile?.absolutePath == cori?.absolutePath &&
            instrumentFiles.mapValues { it.value.absolutePath } ==
                validInstruments.mapValues { it.value.absolutePath } &&
            frames > 0) {
            return true
        }
        stopInternal()
        baseFile = base; voceFile = voce
        leadFile = lead?.takeIf { it.exists() }
        coriFile = cori?.takeIf { it.exists() }
        instrumentFiles = validInstruments
        hasInstruments.value = validInstruments.size == InstrumentStems.ALL.size
        instrumentMuted.value = emptySet()
        instrumentSolo.value = emptySet()
        if (hasInstruments.value) {
            instrumentGains.value =
                InstrumentStems.ALL.associate { it.id to 1f }
        }
        hasChoirs.value = leadFile != null && coriFile != null
        mutedStems.value = emptySet()
        soloStems.value = emptySet()
        if (hasChoirs.value) {
            // Default "Mantieni i cori": canta lui sopra base + cori.
            baseGain.value = 1f; voiceGain.value = 0f
            leadGain.value = 0f; coriGain.value = 1f
        }
        frames = ((base.length() - 44) / 4).coerceAtLeast(0)
        durationMs.value = frames * 1000 / TARGET_SR
        currentFrame = 0
        positionMs.value = 0
        loopA.value = null; loopB.value = null
        error.value = null
        return false
    }

    /** Volume di ducking da audio focus: 1 = pieno, 0.2 = abbassato. */
    fun setVolume(factor: Float) {
        volumeFactor = factor.coerceIn(0f, 1f)
        runCatching { track?.setVolume(volumeFactor) }
    }

    /** Imposta tonalità/tempo (chiamata da UI, anche in ascolto). */
    fun setPitchTempo(st: Int, tempoPct: Int) {
        val newSt = st.coerceIn(-12, 12)
        val newTempo = tempoPct.coerceIn(50, 150)
        if (newSt == semitones.value && newTempo == tempoPercent.value) return
        semitones.value = newSt
        tempoPercent.value = newTempo
        resetProcessor = true
        AppState.addLog("Mixer: tonalità ${if (newSt > 0) "+" else ""}$newSt st, " +
            "tempo $newTempo% (latenza ~${PitchTempo.latencyMs(TARGET_SR)} ms)")
    }

    fun play() {
        val base = baseFile ?: return
        val voce = voceFile ?: return
        val lead = leadFile
        val cori = coriFile
        val instruments = instrumentFiles
        if (isPlaying.value) return
        error.value = null
        val gen = ++generation
        active.value = true
        paused.value = false
        isPlaying.value = true
        val startFrame = currentFrame
        val prevJob = job
        job = scope.launch {
            // Aspetta la chiusura del loop precedente (pausa/stop):
            // mai due AudioTrack insieme. Se nel frattempo è arrivato
            // un play/pausa/stop più nuovo, questa generazione è morta.
            prevJob?.join()
            if (gen != generation || !isPlaying.value) return@launch
            val minBuf = AudioTrack.getMinBufferSize(
                TARGET_SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val at = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(TARGET_SR)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build())
                .setBufferSizeInBytes(maxOf(minBuf, 64 * 1024))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = at
            // Ducking già attivo (focus abbassato) anche sul track nuovo.
            runCatching { at.setVolume(volumeFactor) }
            at.play()
            var rafBase: RandomAccessFile? = null
            var rafVoce: RandomAccessFile? = null
            var rafLead: RandomAccessFile? = null
            var rafCori: RandomAccessFile? = null
            var rafInstruments: Map<String, RandomAccessFile> = emptyMap()
            try {
                rafBase = RandomAccessFile(base, "r")
                rafVoce = RandomAccessFile(voce, "r")
                rafLead = lead?.let { RandomAccessFile(it, "r") }
                rafCori = cori?.let { RandomAccessFile(it, "r") }
                rafInstruments = instruments.mapValues {
                    RandomAccessFile(it.value, "r") }
                playLoop(at, rafBase, rafVoce, rafLead, rafCori,
                    rafInstruments, gen, startFrame)
            } catch (e: Exception) {
                if (gen == generation && isPlaying.value) {
                    val msg = "Errore riproduzione mixer: ${e.message}"
                    error.value = msg
                    AppState.addLog(msg)
                    // Errore = sessione chiusa: il servizio si spegne.
                    isPlaying.value = false
                    paused.value = false
                    active.value = false
                    volumeFactor = 1f
                    onStateChanged?.invoke()
                }
            } finally {
                runCatching { rafBase?.close() }
                runCatching { rafVoce?.close() }
                runCatching { rafLead?.close() }
                runCatching { rafCori?.close() }
                rafInstruments.values.forEach { runCatching { it.close() } }
                runCatching { at.pause(); at.flush(); at.release() }
                if (track === at) track = null
            }
        }
    }

    private fun CoroutineScope.playLoop(
        at: AudioTrack, rafBase: RandomAccessFile, rafVoce: RandomAccessFile,
        rafLead: RandomAccessFile?, rafCori: RandomAccessFile?,
        rafInstruments: Map<String, RandomAccessFile>,
        gen: Int, startFrame: Long,
    ) {
        val block = 4096
        val bytesBase = ByteArray(block * 4)
        val bytesVoce = ByteArray(block * 4)
        val bytesLead = ByteArray(block * 4)
        val bytesCori = ByteArray(block * 4)
        val mixed = FloatArray(block * 2)
        val outFloat = FloatArray(block * 2)
        val out = ByteBuffer.allocate(block * 4).order(ByteOrder.LITTLE_ENDIAN)

        var inputCursor = startFrame
        var processor: PitchTempoStream? = null
        var procStartFrame = startFrame
        var procOutPulled = 0L
        var flushed = false

        fun newProcessor(fromFrame: Long): PitchTempoStream? {
            procStartFrame = fromFrame
            procOutPulled = 0
            flushed = false
            inputCursor = fromFrame
            val st = semitones.value; val tp = tempoPercent.value
            return if (st == 0 && tp == 100) null
            else PitchTempoStream(2, TARGET_SR, st, tp / 100.0)
        }
        processor = newProcessor(startFrame)
        resetProcessor = false

        fun audibleFrame(): Long {
            val p = processor ?: return inputCursor
            return (procStartFrame +
                procOutPulled * tempoPercent.value / 100.0).toLong()
                .coerceIn(0, frames)
        }

        fun writePcm(floats: FloatArray, count: Int) {
            out.clear()
            for (i in 0 until count * 2) {
                var v = floats[i]
                if (v > 0.95f || v < -0.95f)
                    v = (kotlin.math.tanh(v.toDouble() / 0.95) * 0.95).toFloat()
                out.putShort((v * 32767f).roundToInt()
                    .coerceIn(-32768, 32767).toShort())
            }
            at.write(out.array(), 0, count * 4)
        }

        fun readMixed(fromFrame: Long, count: Int) {
            fun readInto(raf: RandomAccessFile?, bytes: ByteArray) {
                if (raf == null) { bytes.fill(0); return }
                raf.seek(44 + fromFrame * 4)
                val want = count * 4
                var got = 0
                while (got < want) {
                    val r = raf.read(bytes, got, want - got)
                    if (r < 0) {
                        java.util.Arrays.fill(bytes, got, want, 0)
                        break
                    }
                    got += r
                }
            }
            readInto(rafBase, bytesBase)
            readInto(rafVoce, bytesVoce)
            readInto(rafLead, bytesLead)
            readInto(rafCori, bytesCori)
            fun shorts(bytes: ByteArray) =
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val sb = shorts(bytesBase); val sv = shorts(bytesVoce)
            val sl = shorts(bytesLead); val sc = shorts(bytesCori)
            if (rafInstruments.size == InstrumentStems.ALL.size) {
                // Progetto Strumenti: suonano solo i 6 stem (base/voce
                // compatibilità non vengono sommati, niente doppio).
                val gainsI = instrumentGains.value
                val mutedI = instrumentMuted.value
                val soloI = instrumentSolo.value
                mixed.fill(0f)
                for (stem in InstrumentStems.ALL) {
                    val g = InstrumentStems.effectiveGain(
                        stem.id, gainsI, mutedI, soloI)
                    if (g == 0f) continue
                    val bytes = ByteArray(count * 4)
                    readInto(rafInstruments[stem.id], bytes)
                    val sbI = ByteBuffer.wrap(bytes)
                        .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    for (i in 0 until count * 2)
                        mixed[i] += sbI.get(i) * g / 32768f
                }
                return
            }
            val gains = ChoirLogic.Gains(
                baseGain.value, voiceGain.value, leadGain.value, coriGain.value)
            val muted = mutedStems.value; val solo = soloStems.value
            val gBase = ChoirLogic.effectiveGain(
                ChoirLogic.Stem.BASE, gains, muted, solo)
            // Con cori, la voce completa non suona nel mixer a tre
            // tracce (sarebbe principale+cori già sommati): suonano
            // principale e cori separati. Senza cori, voce completa.
            val gVoce = if (rafLead != null && rafCori != null) 0f else
                ChoirLogic.effectiveGain(ChoirLogic.Stem.VOCE, gains, muted, solo)
            val gLead = ChoirLogic.effectiveGain(
                ChoirLogic.Stem.LEAD, gains, muted, solo)
            val gCori = ChoirLogic.effectiveGain(
                ChoirLogic.Stem.CORI, gains, muted, solo)
            for (i in 0 until count * 2)
                mixed[i] = (sb.get(i) * gBase + sv.get(i) * gVoce +
                    sl.get(i) * gLead + sc.get(i) * gCori) / 32768f
        }

        var finished = false
        while (isActive && isPlaying.value && gen == generation) {
            if (seekFrame >= 0) {
                val target = seekFrame.coerceIn(0, frames)
                seekFrame = -1
                processor = newProcessor(target)
                runCatching { at.pause(); at.flush(); at.play() }
            }
            if (resetProcessor) {
                resetProcessor = false
                processor = newProcessor(audibleFrame())
                runCatching { at.pause(); at.flush(); at.play() }
            }
            val a = loopA.value; val b = loopB.value
            val pos = audibleFrame()
            if (a != null && b != null && b > a &&
                pos >= b * TARGET_SR / 1000) {
                processor = newProcessor(a * TARGET_SR / 1000)
                runCatching { at.pause(); at.flush(); at.play() }
                continue
            }
            val p = processor
            if (p == null) {
                // Percorso diretto originale (0 st, 100%).
                if (inputCursor >= frames) {
                    finished = true
                    break
                }
                val count = min(block.toLong(), frames - inputCursor).toInt()
                readMixed(inputCursor, count)
                writePcm(mixed, count)
                inputCursor += count
                currentFrame = inputCursor
                positionMs.value = inputCursor * 1000 / TARGET_SR
            } else {
                // Percorso WSOLA: alimenta finché c'è uscita pronta.
                var got = p.pull(outFloat, block)
                while (got == 0) {
                    if (inputCursor < frames) {
                        val count = min(block.toLong(),
                            frames - inputCursor).toInt()
                        readMixed(inputCursor, count)
                        p.feed(mixed, 0, count)
                        inputCursor += count
                    } else if (!flushed) {
                        p.flush(); flushed = true
                    } else break
                    got = p.pull(outFloat, block)
                }
                if (got == 0) {
                    // Fine brano (coda drenata).
                    finished = true
                    break
                }
                writePcm(outFloat, got)
                procOutPulled += got
                currentFrame = audibleFrame()
                positionMs.value = currentFrame * 1000 / TARGET_SR
            }
        }
        if (gen == generation) {
            if (finished) {
                // Fine brano: sessione chiusa, posizione azzerata, il
                // servizio viene avvisato e si spegne (niente zombie).
                currentFrame = 0
                positionMs.value = 0
                isPlaying.value = false
                paused.value = false
                active.value = false
                volumeFactor = 1f
                AppState.addLog("Mixer: fine brano, sessione chiusa")
                onStateChanged?.invoke()
            } else {
                // Pausa: conserva la posizione udibile per riprendere.
                currentFrame = audibleFrame()
                positionMs.value = currentFrame * 1000 / TARGET_SR
            }
        }
    }

    fun toggleMute(stem: ChoirLogic.Stem) {
        mutedStems.value =
            if (stem in mutedStems.value) mutedStems.value - stem
            else mutedStems.value + stem
    }

    fun toggleSolo(stem: ChoirLogic.Stem) {
        soloStems.value =
            if (stem in soloStems.value) soloStems.value - stem
            else soloStems.value + stem
    }

    fun applyPreset(preset: ChoirLogic.Preset) {
        baseGain.value = preset.gains.base
        voiceGain.value = preset.gains.voce
        leadGain.value = preset.gains.lead
        coriGain.value = preset.gains.cori
        mutedStems.value = emptySet()
        soloStems.value = emptySet()
        AppState.addLog("Mixer: preset ${preset.label}")
    }

    fun setInstrumentGain(id: String, gain: Float) {
        instrumentGains.value = instrumentGains.value +
            (id to gain.coerceIn(0f, 2f))
    }
    fun toggleInstrumentMute(id: String) {
        instrumentMuted.value =
            if (id in instrumentMuted.value) instrumentMuted.value - id
            else instrumentMuted.value + id
    }
    fun toggleInstrumentSolo(id: String) {
        instrumentSolo.value =
            if (id in instrumentSolo.value) instrumentSolo.value - id
            else instrumentSolo.value + id
    }
    fun applyInstrumentPreset(preset: InstrumentStems.Preset) {
        instrumentGains.value = preset.gains
        instrumentMuted.value = emptySet()
        instrumentSolo.value = emptySet()
        AppState.addLog("Mixer Strumenti: preset ${preset.label}")
    }

    /**
     * Pausa: la sessione resta viva ([active] true, [paused] true),
     * posizione conservata, servizio/notifica restano per riprendere
     * da notifica, schermata di blocco o cuffie.
     */
    fun pause() {
        if (!isPlaying.value) return
        isPlaying.value = false
        if (active.value) paused.value = true
        // Sblocca un eventuale write in attesa sul buffer pieno.
        runCatching { track?.pause(); track?.flush() }
        job?.cancel()
        onStateChanged?.invoke()
    }

    /** Stop esplicito: sessione chiusa, posizione azzerata. */
    fun stop() {
        stopInternal()
        onStateChanged?.invoke()
    }

    private fun stopInternal() {
        generation++
        isPlaying.value = false
        paused.value = false
        active.value = false
        volumeFactor = 1f
        runCatching { track?.pause(); track?.flush() }
        job?.cancel()
        currentFrame = 0
        positionMs.value = 0
        seekFrame = -1
    }

    /**
     * Timeout pausa lunga (dal servizio): chiude sessione e servizio
     * ma conserva posizione e brano caricato, così Play in app riprende
     * da lì e riavvia il servizio.
     */
    fun expirePausedSession() {
        if (isPlaying.value || !active.value) return
        generation++
        paused.value = false
        active.value = false
        volumeFactor = 1f
        job?.cancel()
        onStateChanged?.invoke()
    }

    fun seekTo(ms: Long) {
        seekFrame = (ms * TARGET_SR / 1000).coerceIn(0, frames)
        positionMs.value = ms.coerceIn(0, durationMs.value)
        if (!isPlaying.value) {
            // Invalida l'eventuale loop in chiusura: non deve
            // sovrascrivere la posizione appena cercata.
            generation++
            currentFrame = seekFrame
            seekFrame = -1
        }
        onStateChanged?.invoke()
    }

    /** Salto relativo ±10s da notifica/cuffie/schermata di blocco. */
    fun seekBy(deltaMs: Long) {
        seekTo((positionMs.value + deltaMs).coerceIn(0, durationMs.value))
    }

    fun setLoopA() { loopA.value = positionMs.value }
    fun setLoopB() { loopB.value = positionMs.value }
    fun clearLoop() { loopA.value = null; loopB.value = null }
}
