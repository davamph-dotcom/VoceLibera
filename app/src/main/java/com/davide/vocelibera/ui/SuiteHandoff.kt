package com.davide.vocelibera.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import com.davide.vocelibera.AppState
import com.davide.vocelibera.meta.MusicMeta
import com.davide.vocelibera.meta.WavTagWriter
import com.davide.vocelibera.meta.exportFileName
import java.io.File

/**
 * Interconnessione suite audio (v1.3): invio diretto di un WAV separato
 * a un'altra app della suite (AudioLibera per modificare, TrascriviLibera
 * per trascrivere la voce) senza passare dal selettore di condivisione.
 *
 * Contratto: ACTION_SEND esplicito verso il package di destinazione,
 * mime audio/wav, stream via FileProvider con grant di lettura, extra
 * com.davide.suite.ORIGIN / TITLE / ARTIST e, da v1.7.0, ALBUM / YEAR /
 * TRACK / GENRE / COVER_URI (tutti opzionali: i riceventi vecchi li
 * ignorano, quelli nuovi li usano). Il WAV inviato porta anche i tag
 * LIST INFO + id3 con copertina. Entrambe le app di destinazione
 * dichiarano un intent-filter SEND per audio.
 */

const val PKG_AUDIOLIBERA = "com.davide.audiolibera"
const val PKG_TRASCRIVILIBERA = "com.davide.trascrivilibera"
const val PKG_VIDEOLIBERA = "com.davide.videolibera"
const val PKG_KARAOKELIBERA = "com.davide.karaokelibera"

/** true se l'app della suite è installata (dichiarata in <queries>). */
fun isSuiteAppInstalled(ctx: Context, pkg: String): Boolean = try {
    ctx.packageManager.getPackageInfo(pkg, 0)
    true
} catch (e: PackageManager.NameNotFoundException) {
    false
}

/**
 * Copia il WAV nella cache condivisa (cache-path del FileProvider) con un
 * nome leggibile, così l'app di destinazione riceve un file stabile con
 * titolo sensato anche se l'originale viene poi eliminato dalla libreria.
 * Da chiamare su dispatcher IO.
 */
fun prepareHandoffFile(ctx: Context, src: File, displayName: String): File {
    val dir = File(ctx.cacheDir, "suite_handoff").apply { mkdirs() }
    val safe = displayName.replace(Regex("[^\\p{L}\\p{N} _\\-.]"), "_")
        .trim().ifBlank { "audio" }
    val out = File(dir, if (safe.endsWith(".wav", ignoreCase = true)) safe else "$safe.wav")
    src.inputStream().buffered().use { input ->
        out.outputStream().buffered().use { input.copyTo(it) }
    }
    return out
}

/**
 * Come [prepareHandoffFile] ma scrive il WAV con metadati (LIST INFO +
 * chunk id3 con copertina) e nome "Artista - Titolo (base).wav".
 * Da chiamare su dispatcher IO. Se la scrittura tag fallisce, ripiega
 * sulla copia semplice e lo dichiara nel log (mai silenzioso).
 */
fun prepareTaggedHandoffFile(
    ctx: Context, src: File, meta: MusicMeta, suffix: String,
    coverFile: File?,
): File {
    val dir = File(ctx.cacheDir, "suite_handoff").apply { mkdirs() }
    val out = File(dir, exportFileName(meta, suffix))
    val cover = coverFile?.takeIf { it.exists() }?.readBytes()
    val mime = if (coverFile?.name?.endsWith(".png", true) == true)
        "image/png" else "image/jpeg"
    return try {
        val tagged = meta.withTitleSuffix(suffix)
        val res = WavTagWriter.writeTaggedWav(src, out, tagged, cover, mime)
        AppState.addLog(
            "Export taggato \"${out.name}\": LIST INFO + id3" +
                if (res.coverInId3) " con copertina" else " senza copertina")
        out
    } catch (e: Exception) {
        AppState.addLog("Scrittura tag fallita (${e.message}): invio WAV semplice")
        prepareHandoffFile(ctx, src, exportFileName(meta, suffix).removeSuffix(".wav"))
    }
}

/** Extra metadati suite (opzionali, retrocompatibili) + copertina. */
private fun Intent.putMetaExtras(
    ctx: Context, meta: MusicMeta?, coverFile: File?,
): android.net.Uri? {
    if (meta == null) return null
    if (meta.title.isNotBlank()) putExtra("com.davide.suite.TITLE", meta.title)
    if (meta.artist.isNotBlank()) putExtra("com.davide.suite.ARTIST", meta.artist)
    if (meta.album.isNotBlank()) putExtra("com.davide.suite.ALBUM", meta.album)
    if (meta.year.isNotBlank()) putExtra("com.davide.suite.YEAR", meta.year)
    if (meta.track.isNotBlank()) putExtra("com.davide.suite.TRACK", meta.track)
    if (meta.genre.isNotBlank()) putExtra("com.davide.suite.GENRE", meta.genre)
    if (coverFile != null && coverFile.exists()) {
        val coverUri = FileProvider.getUriForFile(
            ctx, "${ctx.packageName}.fileprovider", coverFile)
        putExtra("com.davide.suite.COVER_URI", coverUri)
        return coverUri
    }
    return null
}

/**
 * Invia [file] (già in cache condivisa) all'app [targetPkg] della suite.
 * Ritorna true se l'intent è partito; false se l'app manca o l'avvio
 * fallisce. Ogni esito viene scritto nel log tecnico.
 */
fun sendToSuiteApp(
    ctx: Context,
    file: File,
    title: String,
    targetPkg: String,
    targetName: String,
    meta: MusicMeta? = null,
    coverFile: File? = null,
    stemId: String? = null,
    stemLabel: String? = null,
    projectToken: String? = null,
): Boolean {
    if (!isSuiteAppInstalled(ctx, targetPkg)) {
        AppState.addLog("Suite: $targetName non installata, invio diretto impossibile ($title)")
        return false
    }
    return try {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            setPackage(targetPkg)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra("com.davide.suite.ORIGIN", "VoceLibera")
            putExtra("com.davide.suite.TITLE", title)
            stemId?.let { putExtra("com.davide.suite.STEM_ID", it) }
            stemLabel?.let { putExtra("com.davide.suite.STEM_LABEL", it) }
            projectToken?.let {
                putExtra("com.davide.suite.PROJECT_TOKEN", it)
                putExtra("com.davide.suite.RETURN_PACKAGE", ctx.packageName)
            }
            val coverUri = putMetaExtras(ctx, meta, coverFile)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // ClipData: rende il grant URI affidabile anche con intent
            // esplicito, e copre anche COVER_URI (extra custom da solo
            // non riceve il grant: lezione GUIDE_URI).
            clipData = ClipData.newRawUri(title, uri).apply {
                coverUri?.let { addItem(ClipData.Item(it)) }
            }
        }
        ctx.startActivity(intent)
        AppState.addLog("Suite: inviato \"$title\" a $targetName (${file.length() / 1024} KB)")
        true
    } catch (e: Exception) {
        AppState.addLog("Suite: invio a $targetName fallito: ${e.message}")
        false
    }
}

/**
 * Ponte karaoke (v1.4): invia base + voce guida a VideoLibera con
 * titolo/artista/durata per la ricerca del testo sincronizzato.
 * Contratto extra documentato in VideoLibera (SuiteContract).
 */
fun sendKaraokeToVideoLibera(
    ctx: Context,
    baseFile: File,
    guideFile: File?,
    title: String,
    artist: String,
    durationMs: Long,
    targetPkg: String = PKG_VIDEOLIBERA,
    targetName: String = "VideoLibera",
    meta: MusicMeta? = null,
    coverFile: File? = null,
): Boolean {
    if (!isSuiteAppInstalled(ctx, targetPkg)) {
        AppState.addLog("Suite: $targetName non installata, invio karaoke impossibile ($title)")
        return false
    }
    return try {
        val baseUri = FileProvider.getUriForFile(
            ctx, "${ctx.packageName}.fileprovider", baseFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            setPackage(targetPkg)
            putExtra(Intent.EXTRA_STREAM, baseUri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra("com.davide.suite.ORIGIN", "VoceLibera")
            putExtra("com.davide.suite.TITLE", title)
            putExtra("com.davide.suite.ARTIST", artist)
            putExtra("com.davide.suite.DURATION_MS", durationMs)
            putExtra("com.davide.suite.MODE", "karaoke")
            // Metadati estesi v1.7.0 (ALBUM/YEAR/TRACK/GENRE/COVER_URI):
            // TITLE/ARTIST restano quelli passati (titolo brano pulito).
            val coverUri = putMetaExtras(ctx,
                meta?.copy(title = title, artist = artist), coverFile)
            if (guideFile != null) {
                val guideUri = FileProvider.getUriForFile(
                    ctx, "${ctx.packageName}.fileprovider", guideFile)
                putExtra("com.davide.suite.GUIDE_URI", guideUri)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // Entrambi gli URI in ClipData: il grant di lettura copre
            // EXTRA_STREAM e gli URI in ClipData, NON un extra custom
            // come GUIDE_URI da solo (causa crash VideoLibera v1.0:
            // SecurityException leggendo la voce guida).
            clipData = ClipData.newRawUri(title, baseUri).apply {
                if (guideFile != null) {
                    val guideUri = FileProvider.getUriForFile(
                        ctx, "${ctx.packageName}.fileprovider", guideFile)
                    addItem(ClipData.Item(guideUri))
                }
                // Copertina per ultima: i riceventi che deducono la guida
                // dal secondo item ClipData non si rompono.
                coverUri?.let { addItem(ClipData.Item(it)) }
            }
        }
        ctx.startActivity(intent)
        AppState.addLog("Suite: base+voce guida inviate a $targetName (\"$title\")")
        true
    } catch (e: Exception) {
        AppState.addLog("Suite: invio karaoke a $targetName fallito: ${e.message}")
        false
    }
}
