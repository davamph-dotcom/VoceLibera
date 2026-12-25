package com.davide.vocelibera

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableStateOf
import android.widget.Toast
import com.davide.vocelibera.audio.InstrumentStems
import com.davide.vocelibera.audio.TARGET_SR
import com.davide.vocelibera.audio.decodeToRaw44100
import com.davide.vocelibera.ui.VoceLiberaApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val incomingUri = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (!handleStemReturn(intent)) incomingUri.value = extractUri(intent)
        setContent {
            // Tema/sfondo suite gestiti in VoceLiberaApp(); superficie
            // trasparente per lo sfondo vetro a tutto schermo.
            Surface(color = Color.Transparent) { VoceLiberaApp(incomingUri.value) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!handleStemReturn(intent)) {
            extractUri(intent)?.let { incomingUri.value = it }
        }
    }

    /**
     * Ritorno stem da AudioLibera: salva come nuova versione
     * <stem>_vN.wav nella cartella progetto, originale preservato.
     * Ritorna true se l'intent era un ritorno stem (anche se fallito,
     * con errore dichiarato: non deve diventare una nuova separazione).
     */
    private fun handleStemReturn(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_SEND) return false
        val origin = intent.getStringExtra("com.davide.suite.ORIGIN")
        val stemId = intent.getStringExtra("com.davide.suite.STEM_ID")
        val token = intent.getStringExtra("com.davide.suite.PROJECT_TOKEN")
        if (origin != "AudioLibera" || stemId.isNullOrBlank() ||
            token.isNullOrBlank()) return false
        val uri = extractUri(intent)
        val safeToken = token.replace(Regex("[^A-Za-z0-9À-ÿ _-]"), "")
        val known = stemId in InstrumentStems.IDS ||
            stemId in setOf("base", "voce", "voce_principale", "cori")
        if (uri == null || safeToken != token || !known) {
            AppState.addLog("Ritorno stem AudioLibera rifiutato: dati non validi")
            Toast.makeText(this,
                "Ritorno stem non valido: progetto o stem sconosciuto.",
                Toast.LENGTH_LONG).show()
            return true
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dir = File(filesDir, "separations/$safeToken")
                if (!dir.isDirectory) throw IllegalStateException(
                    "Progetto VoceLibera non trovato: $safeToken")
                val stem = InstrumentStems.byId(stemId)
                val version = if (stem != null)
                    InstrumentStems.currentVersion(dir, stem) + 1 else 2
                val out = File(dir, "${stemId}_v$version.wav")
                // Normalizza a WAV PCM16 stereo 44.1k header 44 byte,
                // formato interno mixer/libreria, anche se AudioLibera
                // ha esportato tag o sample rate diversi.
                val raw = File(dir, "${stemId}_v$version.raw")
                val frames = decodeToRaw44100(
                    this@MainActivity, uri, raw)
                writePcm16Wav(raw, frames, out)
                raw.delete()
                if (stem != null) InstrumentStems.writeManifest(
                    dir, "AudioLibera")
                val label = intent.getStringExtra(
                    "com.davide.suite.STEM_LABEL") ?: stemId
                AppState.addLog(
                    "Stem $label rimandato da AudioLibera: nuova versione " +
                        "v$version, originale preservato")
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity,
                        "Stem $label aggiornato (v$version). " +
                            "Riapri il progetto in Libreria.",
                        Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                AppState.addLog("Ritorno stem AudioLibera fallito: ${e.message}")
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity,
                        "Ritorno stem fallito: ${e.message}",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
        return true
    }

    private fun writePcm16Wav(raw: File, frames: Long, out: File) {
        RandomAccessFile(raw, "r").use { raf ->
            BufferedOutputStream(out.outputStream()).use { os ->
                val dataBytes = frames * 4
                os.write(ByteBuffer.allocate(44)
                    .order(ByteOrder.LITTLE_ENDIAN).apply {
                        put("RIFF".toByteArray())
                        putInt((36 + dataBytes).toInt())
                        put("WAVE".toByteArray()); put("fmt ".toByteArray())
                        putInt(16); putShort(1); putShort(2)
                        putInt(TARGET_SR); putInt(TARGET_SR * 4)
                        putShort(4); putShort(16)
                        put("data".toByteArray()); putInt(dataBytes.toInt())
                    }.array())
                var pos = 0L
                val buf = ByteBuffer.allocate(8192 * 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                while (pos < frames) {
                    val count = min(8192L, frames - pos).toInt()
                    val bytes = ByteArray(count * 8)
                    raf.seek(pos * 8)
                    var got = 0
                    while (got < bytes.size) {
                        val r = raf.read(bytes, got, bytes.size - got)
                        if (r < 0) break
                        got += r
                    }
                    val fb = ByteBuffer.wrap(bytes)
                        .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    buf.clear()
                    for (i in 0 until count * 2) {
                        buf.putShort((fb.get(i) * 32767f).roundToInt()
                            .coerceIn(-32768, 32767).toShort())
                    }
                    os.write(buf.array(), 0, buf.position())
                    pos += count
                }
            }
        }
    }

    private fun extractUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            else -> null
        }
    }
}
