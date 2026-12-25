package com.davide.vocelibera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.davide.vocelibera.audio.MixerPlayer
import java.io.File

/**
 * Media session suite (v2.0.1), stesso schema di AudioLibera/KaraokeLibera:
 * il mixer sopravvive all'uscita dalla UI. [MixerHub] è il singleton che
 * possiede il [MixerPlayer] e il brano corrente; [PlaybackService] è il
 * foreground service mediaPlayback con notifica da lettore musicale
 * (-10s, Play/Pausa, +10s, Stop), MediaSession per schermata di blocco e
 * cuffie/Bluetooth, audio focus (pausa su chiamata/altra app, ducking
 * sulle notifiche, ripresa a focus riacquistato) e pausa automatica
 * quando le cuffie vengono scollegate (AUDIO_BECOMING_NOISY).
 *
 * Fine brano, Stop o errore chiudono il servizio: niente zombie.
 * In pausa prolungata (>5 min) il servizio si chiude conservando la
 * posizione: Play in app riprende da lì e riavvia il servizio.
 * Framework MediaSession, nessuna dipendenza nuova (niente media3).
 */
object MixerHub {
    val player = MixerPlayer()

    /** Brano caricato nel mixer (result appena separato o item libreria). */
    @Volatile var result: SongResult? = null
        private set

    /** Refresh del servizio a ogni cambio di stato del player. */
    @Volatile var onStateChanged: (() -> Unit)? = null

    /** True solo per interruzione temporanea di focus (chiamata ecc.):
     *  la pausa manuale dell'utente lo azzera, niente riprese a sorpresa. */
    @Volatile var resumeOnFocusGain = false

    @Volatile internal var serviceRunning = false

    /** Ultimo result auto-caricato a fine separazione: rientrando in UI
     *  non deve ricaricare (e fermare) un altro brano in riproduzione. */
    private var lastAutoResultDir: String? = null

    init {
        player.onStateChanged = { onStateChanged?.invoke() }
    }

    /**
     * Carica un result/item nel mixer. Stesso brano già caricato: la
     * sessione (anche in riproduzione) non viene toccata, si aggiorna
     * solo la notifica. Brano diverso: la sessione precedente si ferma
     * e il servizio si chiude da solo (ticker) o si aggiorna al Play.
     */
    fun load(item: SongResult) {
        result = item
        val sameTrack = player.load(item.baseWav, item.voceWav, item.leadWav, item.coriWav,
            item.instrumentStems)
        if (sameTrack) onStateChanged?.invoke()
    }

    /** Metadati corretti in UI: aggiorna titolo/artista in notifica. */
    fun updateResult(item: SongResult) {
        if (result?.dir?.absolutePath == item.dir.absolutePath) {
            result = item
            onStateChanged?.invoke()
        }
    }

    fun clearResultIf(dir: File) {
        if (result?.dir?.absolutePath == dir.absolutePath) result = null
    }

    /** True solo la prima volta per ogni separazione completata. */
    fun consumeAutoResult(item: SongResult): Boolean {
        if (lastAutoResultDir == item.dir.absolutePath) return false
        lastAutoResultDir = item.dir.absolutePath
        return true
    }

    fun play(ctx: Context) {
        if (!player.hasTrack) return
        resumeOnFocusGain = false
        player.play()
        val intent = Intent(ctx, PlaybackService::class.java)
            .setAction(PlaybackService.ACTION_START)
        runCatching { ContextCompat.startForegroundService(ctx, intent) }
            .onFailure {
                AppState.addLog("MediaSession: servizio non avviato: ${it.message}")
            }
        onStateChanged?.invoke()
    }

    fun pause() {
        resumeOnFocusGain = false
        player.pause()
        onStateChanged?.invoke()
    }

    fun toggle(ctx: Context) {
        if (player.isPlaying.value) pause() else play(ctx)
    }

    /**
     * Stop esplicito (UI, eliminazione brano, nuova separazione):
     * chiude sessione e servizio. Se il servizio non è attivo non lo
     * avvia solo per fermarlo: niente zombie neanche transitori.
     */
    fun stop(ctx: Context? = null) {
        resumeOnFocusGain = false
        player.stop()
        if (ctx != null && serviceRunning) {
            runCatching {
                ctx.startService(Intent(ctx, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_STOP))
            }
        }
        onStateChanged?.invoke()
    }

    fun seekBy(deltaMs: Long) = player.seekBy(deltaMs)
    fun seekTo(ms: Long) = player.seekTo(ms)
}

class PlaybackService : Service() {
    companion object {
        const val ACTION_START = "com.davide.vocelibera.PLAYBACK_START"
        const val ACTION_TOGGLE = "com.davide.vocelibera.PLAYBACK_TOGGLE"
        const val ACTION_PAUSE = "com.davide.vocelibera.PLAYBACK_PAUSE"
        const val ACTION_STOP = "com.davide.vocelibera.PLAYBACK_STOP"
        const val ACTION_REW = "com.davide.vocelibera.PLAYBACK_REW"
        const val ACTION_FF = "com.davide.vocelibera.PLAYBACK_FF"
        private const val CHANNEL = "riproduzione"
        private const val NOTIF_ID = 43 // 42 è della separazione
        private const val PAUSED_TIMEOUT_MS = 5 * 60 * 1000L
        private const val SEEK_STEP_MS = 10_000L
    }

    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var pausedSince = 0L
    private var focusRequest: AudioFocusRequest? = null
    private var shuttingDown = false
    private var lastNotifSecond = -1L
    private var lastNotifPlaying: Boolean? = null
    private var lastNotifTitle: String? = null
    private var coverCacheKey: String? = null
    private var coverCache: Bitmap? = null

    private val stateCallback: () -> Unit = { handler.post { refresh() } }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        val p = MixerHub.player
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                MixerHub.resumeOnFocusGain = false
                if (p.isPlaying.value) p.pause()
                AppState.addLog("AudioFocus: perso, pausa")
                refresh()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val wasPlaying = p.isPlaying.value
                if (wasPlaying) p.pause()
                // Solo questa pausa riprende da sola a focus riacquistato;
                // una pausa manuale successiva azzera il flag (MixerHub).
                MixerHub.resumeOnFocusGain = wasPlaying
                AppState.addLog(
                    "AudioFocus: interruzione temporanea (chiamata/altra app), pausa")
                refresh()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                p.setVolume(0.2f)
                AppState.addLog("AudioFocus: ducking volume 20%")
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                p.setVolume(1f)
                if (MixerHub.resumeOnFocusGain && p.paused.value) {
                    MixerHub.resumeOnFocusGain = false
                    p.play()
                    AppState.addLog("AudioFocus: riacquistato, riprendo")
                }
                refresh()
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (MixerHub.player.isPlaying.value) {
                MixerHub.pause()
                AppState.addLog("Audio: cuffie scollegate, pausa")
                refresh()
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (shuttingDown) return
            val p = MixerHub.player
            if (!p.active.value) { shutdown(); return }
            if (p.paused.value) {
                if (pausedSince == 0L) pausedSince = System.currentTimeMillis()
                else if (System.currentTimeMillis() - pausedSince >
                    PAUSED_TIMEOUT_MS) {
                    AppState.addLog(
                        "MediaSession: pausa >5 min, chiudo servizio " +
                            "(posizione conservata)")
                    p.expirePausedSession()
                    shutdown()
                    return
                }
            } else pausedSince = 0L
            refresh()
            handler.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(
            CHANNEL, "Riproduzione VoceLibera",
            NotificationManager.IMPORTANCE_LOW).apply {
            description = "Controlli di riproduzione come lettore musicale"
            setShowBadge(false)
        })
        val s = MediaSession(this, "VoceLibera")
        s.setCallback(object : MediaSession.Callback() {
            override fun onPlay() {
                if (!MixerHub.player.hasTrack) return
                MixerHub.resumeOnFocusGain = false
                requestFocus()
                MixerHub.player.play()
                refresh()
            }
            override fun onPause() { MixerHub.pause(); refresh() }
            override fun onStop() { MixerHub.player.stop(); shutdown() }
            override fun onSeekTo(pos: Long) {
                MixerHub.seekTo(pos); refresh()
            }
            override fun onFastForward() {
                MixerHub.seekBy(SEEK_STEP_MS); refresh()
            }
            override fun onRewind() {
                MixerHub.seekBy(-SEEK_STEP_MS); refresh()
            }
            // Cuffie/Bluetooth che mandano next/previous su un brano
            // singolo: salto ±10s, coerente con la notifica.
            override fun onSkipToNext() {
                MixerHub.seekBy(SEEK_STEP_MS); refresh()
            }
            override fun onSkipToPrevious() {
                MixerHub.seekBy(-SEEK_STEP_MS); refresh()
            }
        }, handler)
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        s.setSessionActivity(open)
        s.isActive = true
        session = s
        MixerHub.onStateChanged = stateCallback
        MixerHub.serviceRunning = true
        ContextCompat.registerReceiver(
            this, noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        AppState.addLog("MediaSession: servizio creato")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Istanza riusata dopo uno stopSelf in coda: si riparte puliti.
        shuttingDown = false
        val p = MixerHub.player
        when (intent?.action) {
            ACTION_STOP -> {
                MixerHub.resumeOnFocusGain = false
                p.stop()
                shutdown()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> if (p.isPlaying.value) MixerHub.pause()
                else if (p.hasTrack) {
                    MixerHub.resumeOnFocusGain = false
                    requestFocus(); p.play()
                }
            ACTION_PAUSE -> MixerHub.pause()
            ACTION_REW -> MixerHub.seekBy(-SEEK_STEP_MS)
            ACTION_FF -> MixerHub.seekBy(SEEK_STEP_MS)
            // ACTION_START / restart: se sta suonando, focus nostro.
            else -> if (p.isPlaying.value) requestFocus()
        }
        if (!p.active.value) {
            // Avviato in foreground ma sessione già chiusa (fine brano
            // in race): startForeground obbligatorio, poi chiusura.
            startForegroundWith(buildNotification())
            shutdown()
            return START_NOT_STICKY
        }
        startForegroundWith(buildNotification())
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        refresh(force = true)
        return START_NOT_STICKY
    }

    /** stopWithTask=false: swipe dalle recenti non ferma la musica. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (MixerHub.player.active.value) {
            AppState.addLog(
                "MediaSession: app rimossa dalle recenti, riproduzione continua")
        } else shutdown()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        shuttingDown = true
        handler.removeCallbacks(ticker)
        runCatching { unregisterReceiver(noisyReceiver) }
        abandonFocus()
        session?.isActive = false
        session?.release()
        session = null
        if (MixerHub.onStateChanged === stateCallback) {
            MixerHub.onStateChanged = null
        }
        MixerHub.serviceRunning = false
        // Servizio ucciso dal sistema mentre suonava: pausa, mai audio
        // orfano senza controlli; Play in app riprende e riavvia tutto.
        if (MixerHub.player.isPlaying.value) {
            MixerHub.player.pause()
            AppState.addLog("MediaSession: servizio distrutto, pausa")
        }
        super.onDestroy()
    }

    private fun shutdown() {
        if (shuttingDown) return
        shuttingDown = true
        handler.removeCallbacks(ticker)
        abandonFocus()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun requestFocus() {
        val am = getSystemService(AudioManager::class.java)
        val req = focusRequest ?: AudioFocusRequest.Builder(
            AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(focusListener, handler)
            .setWillPauseWhenDucked(false)
            .build()
            .also { focusRequest = it }
        val r = am.requestAudioFocus(req)
        AppState.addLog("AudioFocus: richiesta -> $r")
    }

    private fun abandonFocus() {
        val req = focusRequest ?: return
        runCatching {
            getSystemService(AudioManager::class.java)
                .abandonAudioFocusRequest(req)
        }
        focusRequest = null
        MixerHub.player.setVolume(1f)
    }

    private fun startForegroundWith(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else startForeground(NOTIF_ID, n)
    }

    private fun actionIntent(action: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code,
            Intent(this, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun title(): String {
        val r = MixerHub.result ?: return "VoceLibera"
        return r.meta.title.ifBlank { r.title }.ifBlank { "VoceLibera" }
    }

    private fun artist(): String =
        MixerHub.result?.meta?.artist?.takeIf { it.isNotBlank() }
            ?: "VoceLibera"

    private fun album(): String =
        MixerHub.result?.meta?.album?.takeIf { it.isNotBlank() }
            ?: "VoceLibera"

    private fun coverBitmap(): Bitmap? {
        val f = MixerHub.result?.coverFile ?: return null
        if (!f.exists()) return null
        val key = "${f.absolutePath}:${f.lastModified()}"
        if (key == coverCacheKey) return coverCache
        val bmp = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 512 &&
                bounds.outHeight / (sample * 2) >= 512) sample *= 2
            BitmapFactory.decodeFile(f.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
        coverCacheKey = key
        coverCache = bmp
        return bmp
    }

    private fun fmt(ms: Long): String {
        val sec = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(sec / 60, sec % 60)
    }

    private fun buildNotification(): Notification {
        val p = MixerHub.player
        val playing = p.isPlaying.value
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val artistLine = listOf(artist(), album())
            .filter { it.isNotBlank() && it != "VoceLibera" }
            .distinct().joinToString(" · ")
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title())
            .setContentText(artistLine.ifBlank {
                if (playing) "In riproduzione" else "In pausa" })
            .setSubText("${if (playing) "▶" else "⏸"} " +
                "${fmt(p.positionMs.value)} / ${fmt(p.durationMs.value)}")
            .setContentIntent(open)
            // Swipe via in pausa = Stop: mai servizio senza notifica.
            .setDeleteIntent(actionIntent(ACTION_STOP, 5))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(playing)
            .addAction(Notification.Action.Builder(
                android.R.drawable.ic_media_rew, "-10s",
                actionIntent(ACTION_REW, 1)).build())
            .addAction(Notification.Action.Builder(
                if (playing) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play,
                if (playing) "Pausa" else "Play",
                actionIntent(ACTION_TOGGLE, 2)).build())
            .addAction(Notification.Action.Builder(
                android.R.drawable.ic_media_ff, "+10s",
                actionIntent(ACTION_FF, 3)).build())
            .addAction(Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Stop",
                actionIntent(ACTION_STOP, 4)).build())
            .setStyle(Notification.MediaStyle()
                .setMediaSession(session?.sessionToken)
                .setShowActionsInCompactView(0, 1, 2))
        coverBitmap()?.let { b.setLargeIcon(it) }
        return b.build()
    }

    private fun refresh(force: Boolean = false) {
        if (shuttingDown) return
        val p = MixerHub.player
        if (!p.active.value) { shutdown(); return }
        val posMs = p.positionMs.value
        val durMs = p.durationMs.value
        session?.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title())
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist())
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album())
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durMs)
            .apply { coverBitmap()?.let {
                putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
            .build())
        val state = when {
            p.isPlaying.value -> PlaybackState.STATE_PLAYING
            p.paused.value -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_STOPPED
        }
        session?.setPlaybackState(PlaybackState.Builder()
            .setState(state, posMs,
                if (p.isPlaying.value) p.tempoPercent.value / 100f else 0f)
            .setBufferedPosition(durMs)
            .setActions(PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_FAST_FORWARD or
                PlaybackState.ACTION_REWIND)
            .build())
        // Notifica aggiornata al cambio di secondo/stato/titolo, non
        // a ogni tick da 500 ms.
        val sec = posMs / 1000
        if (force || sec != lastNotifSecond ||
            p.isPlaying.value != lastNotifPlaying ||
            title() != lastNotifTitle) {
            lastNotifSecond = sec
            lastNotifPlaying = p.isPlaying.value
            lastNotifTitle = title()
            startForegroundWith(buildNotification())
        }
    }
}
