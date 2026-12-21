package com.davide.vocelibera.servermode

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.davide.vocelibera.MainActivity
import java.io.File

/**
 * Servizio in primo piano della modalità Server Android (v2.0.0).
 *
 * Parte SOLO da avvio esplicito in UI (con consenso sull'esposizione in
 * rete): niente avvio automatico al boot, niente riavvio silenzioso se
 * il sistema lo uccide (START_NOT_STICKY). Wake-lock e Wi-Fi lock finché
 * è attivo, così il vecchio telefono a casa resta raggiungibile anche a
 * schermo spento; notifica sempre visibile con pulsante Arresta.
 */
class ServerService : Service() {
    private var server: HttpSeparationServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                ServerModeState.addLog("Arresto richiesto dall'utente")
                stopServer()
                return START_NOT_STICKY
            }
            ACTION_START -> startServer()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopServer()
        super.onDestroy()
    }

    private fun startServer() {
        if (server?.isRunning == true) return
        val port = ServerPrefs.port(this)
        val token = ServerPrefs.token(this)
        startForeground(NOTIF_ID, notification("Avvio server…", 0f))

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "VoceLibera:server").apply {
            setReferenceCounted(false)
            acquire()
        }
        runCatching {
            val wm = applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL
            }
            wifiLock = wm.createWifiLock(mode, "VoceLibera:server").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onFailure {
            ServerModeState.addLog("Wi-Fi lock non acquisito: ${it.message}")
        }

        val srv = HttpSeparationServer(
            port = port,
            token = token,
            workRoot = File(filesDir, "server-jobs"),
            capabilities = { androidCapabilities(this) },
            executor = androidJobExecutor(this),
            log = { ServerModeState.addLog(it) },
            onJobChanged = { job ->
                if (job == null) {
                    ServerModeState.currentJob.value = null
                    ServerModeState.jobProgress.value = 0f
                    ServerModeState.status.value =
                        "In ascolto sulla porta $port · nessun job"
                    updateNotification("In ascolto · porta $port", 0f)
                } else {
                    ServerModeState.currentJob.value =
                        "\"${job.title}\" · ${job.label}"
                    ServerModeState.jobProgress.value = job.progress
                    ServerModeState.status.value =
                        "Job ${job.state}: \"${job.title}\" · ${job.label}"
                    updateNotification(
                        "\"${job.title}\" · ${job.label}", job.progress)
                }
            },
        )
        try {
            srv.start()
        } catch (e: Exception) {
            ServerModeState.addLog(
                "Avvio server fallito sulla porta $port: ${e.message}")
            ServerModeState.status.value =
                "Avvio fallito: ${e.message} (porta $port occupata?)"
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        server = srv
        ServerModeState.running.value = true
        ServerModeState.startedAtMs = System.currentTimeMillis()
        ServerModeState.status.value = "In ascolto sulla porta $port · nessun job"
        val addresses = detectServerAddresses()
        ServerModeState.addLog(
            "Server attivo. Indirizzi: " +
                if (addresses.isEmpty()) "nessuno rilevato (Wi-Fi/Tailscale spenti?)"
                else addresses.joinToString(", ") {
                    "${it.url(port)} (${it.kind.label})"
                })
        updateNotification("In ascolto · porta $port", 0f)
    }

    private fun stopServer() {
        runCatching { server?.stop() }
        server = null
        releaseLocks()
        ServerModeState.running.value = false
        ServerModeState.currentJob.value = null
        ServerModeState.jobProgress.value = 0f
        ServerModeState.status.value = "Server spento"
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    private fun notification(text: String, progress: Float): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Server VoceLibera",
                    NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Modalità server: separa per gli altri dispositivi"
                })
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, ServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("VoceLibera Server attivo")
            .setContentText(text)
            .setProgress(100, (progress * 100).toInt(), progress <= 0f)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,
                "Arresta server", stopIntent)
            .build()
    }

    private fun updateNotification(text: String, progress: Float) {
        if (!ServerModeState.running.value &&
            server?.isRunning != true) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, notification(text, progress))
    }

    companion object {
        private const val CHANNEL = "server"
        private const val NOTIF_ID = 43
        const val ACTION_START = "com.davide.vocelibera.SERVER_START"
        const val ACTION_STOP = "com.davide.vocelibera.SERVER_STOP"

        fun start(ctx: Context) {
            val intent = Intent(ctx, ServerService::class.java)
                .setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        fun stop(ctx: Context) {
            runCatching {
                ctx.startService(Intent(ctx, ServerService::class.java)
                    .setAction(ACTION_STOP))
            }
        }
    }
}
