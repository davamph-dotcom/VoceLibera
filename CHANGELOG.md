# Changelog

## [2.8.0] - 2027-01-02

- UI ibrida approvata da Davide (terza app dopo CasaLibera 2.1.5
  e SuiteLibera 1.0.7), Schema A compatto: header ridotto, stato
  in una sola riga scorribile, chip di sezione piccoli in riga
  orizzontale scorribile, contenuto/mixer subito sotto a piena
  altezza. Chip piccoli scorribili anche per modello, motore,
  ordinamento Libreria e preset mixer; etichette sempre intere,
  insets navbar/status bar rispettati.
- Schema B collassabile dichiarato dove il contenuto domina:
  nel Mixer transport/seek/preset/stem sempre visibili, blocco
  "Esporta, condividi e invia alla suite" collassabile chiuso di
  default; "Ultime separazioni" collassabile con conteggio.
- Nessuna funzione rimossa; edizione personale a versionCode 37,
  sempre sopra la pubblica 36; pesi Strumenti mai in
  APK/repository. update.json intatto finche la Release con
  asset VoceLibera.apk non e pubblicata.

## [2.7.0] - 2027-01-01

- Riorganizzazione UI (piano suite, una app alla volta): niente
  piu Home. Prima schermata Separa, stato sempre visibile in
  testa e menu "Cosa vuoi fare?" con una sezione alla volta:
  Separa, Mixer, Libreria, Strumenti (solo edizione personale)
  e Motore/Server.
- Mixer sezione propria con ultime separazioni; da Libreria e
  dettaglio "Apri mixer" apre davvero il Mixer. Strumenti
  sezione propria personale: attivazione, download del modello
  6 stem e limiti in un posto solo; in pubblica non compare.
- Nessuna funzione rimossa; campi/stato restano in memoria
  cambiando sezione, lavori in corso non si fermano. Etichette
  intere, contenuto sopra la navbar, ingranaggio sollevato.
- Edizione personale a versionCode 35, sempre sopra la pubblica
  34; pesi Strumenti mai in APK/repository.

## [2.6.3] - 2026-12-31

- Pannello rapido sull'ingranaggio: pressione lunga apre tema
  Chiaro/Scuro/Sistema, animazioni on/off + Morbido/Fluido/Vivace e
  i 4 sfondi con anteprima, effetto immediato restando sulla sezione
  corrente; chiusura tocco fuori/trascino/Indietro, suggerimento una
  tantum, tocco singolo invariato verso Aspetto.


## [2.6.2] - 2026-12-31

- Fix regressione SuiteMotion all'apertura: la transizione schermata
  nasceva spostata a destra/tagliata (progresso iniziale 1 invece di
  0 assestato). Ora INITIAL_SCREEN_PROGRESS = 0f, con test di
  regressione. Nessuna funzione, dato, modello o permesso cambiato.
- Edizione personale a versionCode 31, sempre sopra la pubblica 30;
  Strumenti resta solo personale, pesi mai in APK/repository.


## [2.6.1] - 2026-12-31

- Nuova icona launcher adattiva con l'artwork suite approvato
  (microfono con onda voce/base che si divide, su navy glossy), a
  tutto campo nel layer 108dp in entrambe le edizioni; maschere
  tonda/squircle/quadrata verificate. L'artwork PNG resta fuori
  dallo snapshot sorgente come binario: vedi ASSETS.md per percorso
  e SHA-256.
- Solo icona: nessuna funzione, dato o permesso cambiato; stessa
  firma e package, aggiornamento diretto sopra la v2.6.0. Edizione
  personale a versionCode 29, sempre sopra la pubblica 28;
  Strumenti resta solo personale, pesi mai in APK/repository.


## [2.6.0] - 2026-12-31

- SuiteMotion: animazioni interfaccia a molla con taratura Fluido
  predefinita (preset Morbido/Fluido/Vivace e interruttore in
  Aspetto, scala animazioni di sistema rispettata, pre-riscaldamento
  anti-laggata al primo tocco).
- Barra delle 4 sezioni (Home/Separa/Libreria/Motore-Server) a
  pillola che scorre e si allunga a molla; transizione al cambio
  sezione e verso Aspetto; pressione a molla su pulsanti, chip,
  icone, dialoghi e ingranaggio; card che si espandono a molla.
- Sfondo Cerchi ridisegnato in Canvas (stato letto in fase di
  disegno, niente blur a ogni frame) e in pausa automatica durante
  separazione, download, benchmark e riproduzione. Progresso di
  separazione, mixer, slider e transport non animati.
- Nessuna funzione, icona o dato cambiato; stessa firma e package,
  aggiornamento diretto. Edizione personale a versionCode 27,
  sempre sopra la pubblica 26; Strumenti resta solo personale,
  pesi mai in APK/repository.


## [2.5.0] - 2026-12-25

- Edizioni pubblica/personale (flavor): la build pubblica resta senza
  Strumenti e con OTA GitHub normale. Il codice Strumenti (separazione
  6 stem batteria/basso/altro/voce/chitarra/pianoforte, mixer, libreria,
  server casa, round-trip AudioLibera) è attivo solo nella build
  personale, perché i pesi HTDemucs di terzi hanno licenza non chiara/
  non commerciale: pesi mai in APK/repository, scaricati separatamente
  con verifica SHA-256, mai presentati come GPL/MIT.
- Build personale: stessa package/firma (aggiorna sopra la pubblica
  senza perdere libreria/modelli), marchiata PERSONALE, OTA GitHub
  disattivato e condivisione APK disattivata per non confonderla con
  la pubblica.


## [2.4.0] - 2026-12-25

- Mantieni i cori (sperimentale, spento di default): seconda passata
  facoltativa col modello karaoke UVR_MDXNET_KARA_2 (~53 MB, scaricato
  separatamente con verifica SHA-256) che divide voce principale e
  cori/seconde voci. Non separa cantante 1 da cantante 2; artefatti
  possibili soprattutto nei duetti.
- Mixer a tre tracce Base / Voce principale / Cori con volume, mute,
  solo e preset Base + cori, Base + voce principale, Solo cori e
  Tutto; libreria, export WAV con metadati e invii suite aggiornati,
  progetti vecchi a due stem invariati.
- Server casa esteso in modo retrocompatibile (`keepChoirs=1`,
  capabilities, risultati voce_principale/cori) per notebook e
  telefono server aggiornati.


## [2.3.1] - 2026-12-24

- Aggiornamenti OTA: sezione Aggiornamenti in Aspetto, controllo manuale via update.json, download con verifica SHA-256/package/firma e conferma Android (niente installazione silenziosa).


## [2.3.0] - 2026-12-21

- Failover principale + riserva nel Motore remoto: due configurazioni
  separate in Motore/Server, server principale (notebook) e server di
  riserva (telefono in modalità Server Android), ognuna con URL, token
  e pulsanti QR propri. La configurazione esistente resta il principale.
- Controllo breve health + capabilities (timeout 5 s) prima di test e
  separazione: il principale si prova sempre per primo e, se non
  risponde, si passa automaticamente alla riserva con avviso chiaro in
  interfaccia e registro. A ogni nuovo controllo il principale viene
  riprovato: appena torna raggiungibile si ritorna a lui.
- Server attivo sempre visibile in Home (Stato), Separa e Motore/Server,
  con ruolo (Principale/Riserva), indirizzo e motore reale
  (DirectML/CPU/Android). Il consenso privacy a ogni invio dichiara
  entrambi i server; avviso se il modello scelto non è scaricato sulla
  riserva. Unit test di failover aggiunti.


## [2.2.2] - 2026-12-21

- Avviso collegamento intelligente sotto il campo URL server remoto:
  verde rassicurante con indirizzo Tailscale (100.64–127.x o *.ts.net)
  o HTTPS, ambra per HTTP sulla rete di casa, rosso forte per HTTP
  verso internet. Aggiornamento live mentre si scrive l'URL, anche nel
  dialogo di consenso all'invio.


## [2.2.1] - 2026-12-21

- Fix modalità server Android: il server non si autoblocca più quando client remoto e server sono lo stesso telefono (prima ogni job remoto veniva rifiutato con "telefono server occupato in una separazione locale" anche senza separazioni in corso).
- Il rifiuto per telefono occupato avviene ora solo se una separazione locale o un benchmark sono davvero in corso.

## [2.2.0] - 2026-12-21

- Prima pubblicazione pubblica del codice sorgente su GitHub.
- Repository pubblicato con licenza GPL-3.0.
- Le prossime versioni saranno aggiunte qui a ogni aggiornamento.
