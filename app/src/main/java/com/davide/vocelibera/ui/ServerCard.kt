package com.davide.vocelibera.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.davide.vocelibera.audio.Models
import com.davide.vocelibera.servermode.AddressKind
import com.davide.vocelibera.servermode.BatteryInfo
import com.davide.vocelibera.servermode.ServerAddress
import com.davide.vocelibera.servermode.ServerModeState
import com.davide.vocelibera.servermode.ServerPrefs
import com.davide.vocelibera.servermode.ServerService
import com.davide.vocelibera.servermode.batteryInfo
import com.davide.vocelibera.servermode.detectServerAddresses
import com.davide.vocelibera.servermode.qrBitmap
import com.davide.vocelibera.servermode.qrPayload
import kotlinx.coroutines.delay

/**
 * Etichetta pulsante della sezione server: sempre intera su una riga.
 * Con carattere di sistema grande la dimensione nominale si riduce in
 * proporzione (autosize), mentre il contenitore va a capo per intero:
 * mai parole spezzate tipo "Rigen/era" (screenshot Davide 2026-12-19).
 */
@Composable
private fun ServerButtonLabel(text: String) {
    val fontScale = LocalDensity.current.fontScale
    val nominalSp = 14f / fontScale.coerceIn(1f, 1.3f)
    Text(
        text,
        maxLines = 1,
        softWrap = false,
        fontSize = nominalSp.sp,
        lineHeight = (nominalSp * 1.25f).sp,
    )
}

/**
 * Scheda "Questo telefono come server" (v2.0.0): il vecchio top di gamma
 * a casa separa per tablet/telefono debole, che fanno da display.
 * Avvio solo con consenso esplicito sull'esposizione in rete.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServerCard() {
    val ctx = LocalContext.current
    val running by ServerModeState.running.collectAsState()
    val status by ServerModeState.status.collectAsState()
    val currentJob by ServerModeState.currentJob.collectAsState()
    val jobProgress by ServerModeState.jobProgress.collectAsState()
    val serverLog by ServerModeState.log.collectAsState()

    var addresses by remember { mutableStateOf(detectServerAddresses()) }
    var selectedIp by remember { mutableStateOf<String?>(null) }
    var token by remember { mutableStateOf(ServerPrefs.token(ctx)) }
    var showToken by remember { mutableStateOf(false) }
    var showConsent by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var battery by remember { mutableStateOf<BatteryInfo?>(batteryInfo(ctx)) }
    val port = remember { ServerPrefs.port(ctx) }

    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }

    // Batteria/temperatura aggiornate finché la scheda è visibile.
    LaunchedEffect(Unit) {
        while (true) {
            battery = batteryInfo(ctx)
            delay(5_000)
        }
    }
    LaunchedEffect(running) {
        if (running) addresses = detectServerAddresses()
    }

    val selected: ServerAddress? =
        addresses.firstOrNull { it.ip == selectedIp } ?: addresses.firstOrNull()
    val selectedUrl = selected?.url(port)
    val modelReady = remember(running) {
        Models.ALL.any { Models.isDownloaded(ctx, it) }
    }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Questo telefono come server",
                style = MaterialTheme.typography.titleMedium)
            Text(
                "Lascia questo telefono acceso e in carica a casa: separa " +
                    "lui, gli altri dispositivi (tablet poco potente, " +
                    "telefono debole) fanno solo da display — inviano la " +
                    "canzone e ricevono base e voce in libreria.",
                style = MaterialTheme.typography.bodySmall)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (running) "🟢 $status" else "⚪ $status",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
            battery?.let {
                Text(
                    it.label() + when {
                        !it.charging && running ->
                            " · collegalo alla corrente: separare consuma molto"
                        it.tempC >= 42f ->
                            " · caldo: la separazione potrebbe rallentare"
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (!it.charging && running || it.tempC >= 42f)
                        MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (!modelReady) {
                Text(
                    "Nessun modello scaricato su questo telefono: al primo " +
                        "job il server scaricherà quello richiesto " +
                        "(verifica SHA-256), oppure scaricalo nella scheda Modello IA qui sopra.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (running && currentJob != null) {
                ExpressiveProgress(jobProgress, currentJob)
            }

            if (!running) {
                SuiteButton(
                    onClick = { showConsent = true },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    ServerButtonLabel("Avvia server su questo telefono")
                }
            } else {
                SuiteOutlinedButton(
                    onClick = { ServerService.stop(ctx) },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    ServerButtonLabel("Arresta server")
                }
            }

            // Indirizzi raggiungibili + QR di configurazione.
            // Intestazione responsive: con poco spazio o carattere grande
            // "Aggiorna" scende sotto il titolo invece di comprimerlo.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stackHeader = maxWidth < 340.dp ||
                    LocalDensity.current.fontScale > 1.2f
                val refresh: @Composable (Modifier) -> Unit = { modifier ->
                    SuiteTextButton(
                        onClick = {
                            addresses = detectServerAddresses()
                            Toast.makeText(ctx,
                                if (addresses.isEmpty())
                                    "Nessun indirizzo: controlla Wi-Fi/Tailscale"
                                else "Indirizzi aggiornati",
                                Toast.LENGTH_SHORT).show()
                        },
                        modifier = modifier,
                        contentPadding = PaddingValues(
                            horizontal = 12.dp, vertical = 8.dp),
                    ) { ServerButtonLabel("Aggiorna") }
                }
                if (stackHeader) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Indirizzi di questo telefono",
                            style = MaterialTheme.typography.titleSmall)
                        refresh(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Indirizzi di questo telefono",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f))
                        refresh(Modifier)
                    }
                }
            }
            if (addresses.isEmpty()) {
                Text(
                    "Nessun indirizzo di rete rilevato: collega il telefono " +
                        "al Wi-Fi di casa e/o attiva Tailscale, poi Aggiorna.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            } else {
                addresses.forEach { addr ->
                    // Chip a tutta larghezza: URL e tipo di rete su due
                    // righe intere, mai tagliati o compressi di lato.
                    SuiteFilterChip(
                        selected = selected?.ip == addr.ip,
                        onClick = { selectedIp = addr.ip },
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Column(
                                Modifier.padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                Text(addr.url(port),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2)
                                Text(addr.kind.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2)
                            }
                        },
                    )
                }
                if (addresses.none { it.kind == AddressKind.TAILSCALE }) {
                    Text(
                        "Nessun indirizzo Tailscale (100.x): per ora il " +
                            "server è raggiungibile solo in rete locale. " +
                            "Con Tailscale lo raggiungi da ovunque senza " +
                            "aprire porte sul modem — vedi la guida sotto.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }

            if (selectedUrl != null) {
                val payload = qrPayload(selectedUrl, token)
                val qr = remember(payload) { qrBitmap(payload) }
                if (qr != null) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Image(
                            qr.asImageBitmap(),
                            contentDescription = "QR configurazione server",
                            // Proporzionale alla scheda: in mezza schermata
                            // si riduce invece di uscire dai bordi.
                            modifier = Modifier
                                .fillMaxWidth(0.72f)
                                .aspectRatio(1f),
                        )
                        Text(
                            "Sull'altro dispositivo: Motore/Server → Remoto → " +
                                "Scansiona QR. Configura URL e token in " +
                                "un colpo solo" +
                                if (running) "." else
                                    " (avvia prima il server qui).",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // Token: mascherato di default, copiabile, rigenerabile a server spento.
            Text(
                "Token: " + if (showToken) token else "••••••••••••••••",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace)
            // FlowRow: se i tre pulsanti non stanno in una riga (schermo
            // stretto, mezza schermata, carattere grande) vanno a capo
            // per intero invece di spezzare le parole.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SuiteOutlinedButton(
                    onClick = { showToken = !showToken },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    ServerButtonLabel(if (showToken) "Nascondi" else "Mostra token")
                }
                SuiteOutlinedButton(
                    onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE)
                            as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(
                            "Token VoceLibera Server", token))
                        Toast.makeText(ctx, "Token copiato", Toast.LENGTH_SHORT).show()
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) { ServerButtonLabel("Copia") }
                SuiteOutlinedButton(
                    enabled = !running,
                    onClick = {
                        token = ServerPrefs.regenerateToken(ctx)
                        ServerModeState.addLog(
                            "Token rigenerato: i dispositivi collegati " +
                                "dovranno riscansionare il QR")
                        Toast.makeText(ctx,
                            "Nuovo token: riscansiona il QR sugli altri dispositivi",
                            Toast.LENGTH_LONG).show()
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) { ServerButtonLabel("Rigenera") }
            }
            if (running) {
                Text("Per rigenerare il token arresta prima il server.",
                    style = MaterialTheme.typography.bodySmall)
            }

            // Guida e registro in colonna a tutta larghezza: affiancati
            // schiacciavano "Registro job" in verticale, una sillaba
            // per riga (screenshot Davide 2026-12-19).
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SuiteOutlinedButton(
                    onClick = { showGuide = !showGuide },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        if (showGuide) "Nascondi guida Tailscale/tablet"
                        else "Guida: Tailscale e tablet come display",
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                    )
                }
                SuiteOutlinedButton(
                    onClick = { showLog = !showLog },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    ServerButtonLabel(
                        if (showLog) "Nascondi registro job"
                        else "Registro job (${serverLog.size})")
                }
            }
            if (showGuide) {
                Text(
                    "1. Installa Tailscale (gratis) su questo telefono, " +
                        "sul tablet/telefono debole e, se vuoi, sul PC; " +
                        "accedi con lo stesso account su tutti.\n" +
                        "2. Attiva Tailscale ovunque: ogni dispositivo " +
                        "riceve un indirizzo privato 100.x, come se " +
                        "fossero tutti sulla stessa rete di casa.\n" +
                        "3. Qui premi Avvia server e scegli l'indirizzo " +
                        "Tailscale (100.x) sopra.\n" +
                        "4. Sul tablet: VoceLibera → Motore/Server → Remoto → " +
                        "Scansiona QR (o importa la foto del QR). " +
                        "URL e token si impostano da soli.\n" +
                        "5. Sul tablet scegli la canzone e premi " +
                        "“Separa sul server”: il lavoro lo fa questo " +
                        "telefono, base e voce tornano nella libreria " +
                        "del tablet. Il tablet non ha bisogno del " +
                        "modello scaricato né di potenza.\n" +
                        "Nessuna porta da aprire sul modem e nessun IP " +
                        "pubblico: il traffico viaggia cifrato nella tua " +
                        "VPN privata. In alternativa, in casa basta " +
                        "l'indirizzo di rete locale (192.168.x) senza " +
                        "Tailscale. Lascia questo telefono in carica, " +
                        "con Wi-Fi attivo e VoceLibera non chiusa a forza " +
                        "dalle impostazioni batteria.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (showLog) {
                if (serverLog.isEmpty()) {
                    Text("Nessun job ancora.",
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    serverLog.takeLast(30).forEach { line ->
                        Text(line,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace)
                    }
                    Spacer(Modifier.height(4.dp))
                    SuiteOutlinedButton(
                        onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE)
                                as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText(
                                "Registro server VoceLibera",
                                serverLog.joinToString("\n")))
                            Toast.makeText(ctx, "Registro copiato",
                                Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(
                            horizontal = 12.dp, vertical = 10.dp),
                    ) { ServerButtonLabel("Copia registro") }
                }
            }
        }
    }

    if (showConsent) {
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(32.dp),
            onDismissRequest = { showConsent = false },
            title = { Text("Avviare il server?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Questo telefono diventerà raggiungibile in rete " +
                            "sulla porta $port e separerà le canzoni che " +
                            "gli altri tuoi dispositivi gli inviano.",
                        style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Solo chi ha il token (nel QR) può usarlo. In " +
                            "rete locale il traffico HTTP è in chiaro: " +
                            "va bene in casa tua; da fuori usa Tailscale " +
                            "(cifrato). Non aprire la porta sul modem: " +
                            "non serve e esporrebbe il server a internet.",
                        style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Il server resta attivo finché non lo arresti " +
                            "(notifica sempre visibile), tiene il telefono " +
                            "sveglio e consuma batteria: lascialo in carica. " +
                            "I file dei job vengono cancellati a fine " +
                            "lavoro o dopo un'ora.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                SuiteButton(onClick = {
                    showConsent = false
                    if (Build.VERSION.SDK_INT >= 33) {
                        notifPermission.launch(
                            Manifest.permission.POST_NOTIFICATIONS)
                    }
                    addresses = detectServerAddresses()
                    ServerModeState.addLog(
                        "Consenso avvio server dato in app")
                    ServerService.start(ctx)
                }) { ServerButtonLabel("Avvia server") }
            },
            dismissButton = {
                SuiteTextButton(onClick = { showConsent = false }) {
                    ServerButtonLabel("Annulla")
                }
            },
        )
    }
}
