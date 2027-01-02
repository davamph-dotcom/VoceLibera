# VoceLibera

App Android originale per separare **voce e base** di una canzone direttamente
sul telefono, senza server, account o pubblicità.

- Modello IA scaricabile una volta (MDX-Net di Ultimate Vocal Remover) e poi
  utilizzabile completamente offline tramite ONNX Runtime.
- Due modelli: **Rapido** (UVR-MDX-NET Inst Main, ~53 MB) e
  **Qualità HQ** (UVR-MDX-NET Inst HQ 3, ~67 MB), verificati con SHA-256.
- Importazione MP3/M4A/FLAC/WAV/OGG, separazione in background con notifica.
- Mixer karaoke: preset Karaoke / Voce guida / Originale / Solo voce,
  slider voce e base, loop A–B per esercitarsi.
- Mantieni i cori (v2.4.0, sperimentale, spento di default): seconda
  passata facoltativa col modello karaoke UVR_MDXNET_KARA_2 (~53 MB,
  scaricato separatamente con SHA-256) che divide voce principale e
  cori/seconde voci; mixer a tre tracce con mute/solo e preset
  Base + cori. Non separa cantante 1 da cantante 2 e può dare
  artefatti nei duetti. Disponibile in Locale e sul server di casa
  aggiornato (notebook o telefono server), con consenso a ogni invio.
- Export WAV di base, voce e mix corrente in Download/VoceLibera, condivisione.
- Metadati musicali (v1.7.0): artista/album/titolo/anno/traccia/genere e
  copertina letti dai tag della sorgente (ID3, Vorbis FLAC/OGG, MP4/M4A,
  WAV LIST INFO/id3) o dal nome file "Artista - Titolo", salvati in
  libreria, modificabili, scritti negli export WAV (LIST INFO + chunk id3
  con copertina) e passati alle app della suite. Export solo WAV.
- Motore remoto opzionale (v1.9.0): separazione sul tuo server (PC o
  Cloud Run, pacchetto VoceLibera-Server) per dispositivi poco potenti,
  con consenso privacy a ogni invio. Locale resta il predefinito.
- Failover principale + riserva (v2.3.0): server principale (notebook)
  e server di riserva (telefono in modalità Server Android) con URL,
  token e QR separati; controllo breve (5 s) prima di test e
  separazione, passaggio automatico alla riserva se il principale non
  risponde, ritorno automatico al principale appena torna, server
  attivo e motore (DirectML/CPU/Android) sempre visibili.
- Modalità Server Android (v2.0.0): un vecchio telefono potente lasciato
  a casa in carica separa per gli altri dispositivi (tablet debole come
  display), stesso protocollo del client remoto. Avvio solo esplicito
  con consenso, token obbligatorio, QR di configurazione (URL+token)
  scansionabile/importabile dal client, indirizzi LAN e Tailscale
  (100.x) rilevati, foreground service con wake/Wi-Fi lock, batteria e
  temperatura, coda di 1 job, cleanup a fine lavoro/TTL 1 ora.
  Da fuori casa usa Tailscale (VPN privata cifrata, nessuna porta da
  aprire sul modem); in casa basta la rete locale.
- Riproduzione in background (v2.0.1, media session suite): il mixer
  continua fuori dall'app con notifica da lettore musicale (-10s,
  Play/Pausa, +10s, Stop), controlli da schermata di blocco e
  cuffie/Bluetooth, titolo/artista/copertina del brano, pausa su
  chiamata o cuffie scollegate, volume abbassato sulle notifiche.
  Fine brano o Stop chiudono il servizio; dopo 5 minuti di pausa il
  servizio si chiude conservando la posizione.
- Condividi app (v2.0.2, Aspetto/Info): invia l'APK installato (base +
  eventuali split, nome versione e SHA-256 copiabile) a un telefono senza
  l'app dal menu di sistema (Quick Share/Bluetooth/Wi-Fi Direct quando
  disponibili), salvandolo in Download/VoceLibera (ZIP con
  LEGGIMI-installazione.txt e SHA256SUMS.txt se ci sono split) o con QR
  locale temporaneo (token, scadenza 10 minuti, stessa Wi-Fi o hotspot di
  sistema, download con Range). Ricevente: Android 8.0+ arm64; il modello
  (~53 MB) si scarica al primo avvio, poi tutto offline.
- Sezione server responsive (v2.0.3): indirizzi a tutta larghezza,
  pulsanti token/guida/registro che vanno a capo per intero con etichette
  su una riga anche con carattere di sistema grande o mezza schermata.
- Interfaccia ibrida compatta (v2.8.0, approvata da Davide):
  header ridotto, stato in una riga scorribile, chip di sezione
  piccoli in riga orizzontale scorribile e contenuto/mixer subito
  sotto; nel Mixer export/condivisione/invii suite collassabili
  (Schema B dichiarato) sotto transport e stem sempre visibili.
  Sezioni v2.7.0: stato sempre visibile in testa e una sezione alla volta — Separa
  (prima schermata: modello/motore, canzone, separazione), Mixer
  (mixer karaoke e ultime separazioni), Libreria (separazioni
  salvate), Strumenti (solo edizione personale: attivazione e
  modello 6 stem scaricato a parte) e Motore/Server (modelli e
  benchmark Boost, motore remoto, questo telefono come server,
  info e registro). Contenuto a piena altezza sopra la navbar,
  ingranaggio Aspetto flottante sollevato come da suite; cambiare
  sezione non perde campi/stato né ferma lavori in corso.
- Prestazioni in tempo reale (v2.2.0): in Separa, sezione a scomparsa
  (stato aperto/chiuso ricordato) con grafico CPU/RAM dell'app degli
  ultimi ~90 secondi durante separazione locale e benchmark Boost,
  core del telefono se leggibili, ms/blocco, blocchi/min, ETA, stato
  termico e batteria; riepilogo media/picco nel log tecnico. Android
  non espone una % GPU affidabile per processo alle app normali: non
  viene inventata, si dichiara la delega NNAPI/NPU o che con
  CPU/XNNPACK la GPU non è usata dal modello.
- Grafica Material 3 Expressive con trasparenze frosted/liquid glass.

Requisiti: Android 8.0+ (API 26), processore arm64.

## Crediti e licenze

- Modelli di separazione: Ultimate Vocal Remover (Anjok07, aufr33 e
  collaboratori), architettura MDX-Net di KUIELab. I modelli vengono scaricati
  dal repository pubblico dei modelli UVR; vedi `NOTICE`.
- ONNX Runtime: Microsoft, licenza MIT.
- ZXing (QR), licenza Apache 2.0.
- Il codice di questa app è originale; non contiene codice di Moises o Demixr.

## Note tecniche

Il modello prevede lo spettrogramma della base; la voce è ricavata come
`mix - base * compensate`. Con Mantieni i cori, il modello karaoke
prevede cori/seconde voci e la voce principale è
`voci - cori * 1.065`, con guadagno comune anti-clipping dichiarato. STFT/iSTFT e chunking con margine di contesto
seguono il contratto dei modelli MDX-Net (44,1 kHz stereo, hop 1024,
256 frame per blocco). Elaborazione in streaming su disco per contenere la RAM.

## Edizioni pubblica / personale (v2.5.0)

Il sorgente ha due flavor Gradle con stessa package e firma:

- `pubblica`: edizione GPL pubblica, senza modalità Strumenti attiva,
  OTA GitHub normale.
- `personale`: build personale di Davide, marcata PERSONALE in app,
  con Strumenti HTDemucs 6s (batteria/basso/altro/voce/chitarra/
  pianoforte), OTA GitHub disattivato e condivisione APK disattivata
  per non confonderla con la pubblica. Aggiorna sopra la pubblica
  conservando libreria e modelli.

I pesi HTDemucs hanno licenza non chiara/non commerciale: non sono
inclusi in APK o repository, non sono presentati come GPL/MIT e nella
build personale vengono scaricati separatamente (136 MB, SHA-256)
solo dopo avviso in interfaccia. La Release pubblica non deve mai
contenere la build personale né i pesi.

## Pubblicazione GitHub

- Versione corrente: **2.8.0**
- Storico delle versioni: [CHANGELOG.md](CHANGELOG.md)
- Licenza: [GPL-3.0](LICENSE). Chi riusa o modifica il codice deve mantenere il progetto open source secondo i termini della licenza.
- La chiave di firma e le sue password non sono incluse: per compilare una release occorre configurare una propria firma in `keystore.properties` (file escluso da Git).
- Alcuni asset binari non sono inclusi nello snapshot sorgente: vedi [ASSETS.md](ASSETS.md).
