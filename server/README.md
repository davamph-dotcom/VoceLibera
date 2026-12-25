# VoceLibera Server — motore remoto opzionale

Server originale (Python, libreria standard + `onnxruntime`) che separa
voce e base con la **stessa pipeline MDX-Net dell'app VoceLibera**
(modelli UVR Rapido / Qualità HQ, scaricati una volta con verifica
SHA-256). Serve per telefoni/tablet poco potenti: il file viene inviato
al server **solo quando scegli tu "Remoto" in app e confermi ogni
invio**; di default VoceLibera resta 100% locale e offline.

- Coda: **1 job alla volta** (gli altri aspettano in coda).
- Provider rilevati automaticamente: CUDA → CoreML → DirectML → CPU.
- Con `ffmpeg` installato accetta MP3/M4A/FLAC/OGG/WAV…; senza, solo WAV PCM.
- Il file caricato viene cancellato dal server a fine separazione;
  base/voce restano finché l'app non le scarica e cancella il job
  (o dopo 1 ora, scadenza automatica).
- Accesso protetto da **token** obbligatorio.
- **Mantieni i cori (server 1.1.0, app 2.4.0)**: con `keepChoirs=1`
  seconda passata sperimentale col modello karaoke UVR_MDXNET_KARA_2
  (~53 MB, scaricato separatamente con SHA-256) che produce anche
  voce principale e cori/seconde voci. Non separa cantante 1 da
  cantante 2; artefatti possibili nei duetti. Client vecchi senza
  il parametro continuano a ricevere solo base/voce.
- **Strumenti (server 1.2.0, solo personale)**: con `instruments=1`
  (oppure `mode=instruments`) separazione HTDemucs 6s in batteria,
  basso, altro, voce, chitarra e pianoforte, più `base` (somma dei
  5 stem non-voce) e `voce` (= stem voce) per compatibilità.
  Segmenti da 343980 campioni con overlap 25%, guadagno comune
  anti-clipping a −1 dBFS (rapporti tra stem invariati), graph
  optimization ORT disattivata, provider reale dichiarato
  (CUDA/DirectML/CPU) con fallback dichiarato. Vedi sezione sotto:
  i pesi **non** sono inclusi in installer/repository/APK.

## Strumenti HTDemucs 6s — solo personale, pesi mai inclusi

I pesi `htdemucs_6s_fp16weights.onnx` (136428532 byte) hanno licenza
non pulita/non commerciale: sono per **uso solo personale**, non sono
inclusi in installer, repository o APK e il server non li ridistribuisce
mai (nessuna rotta li serve). Vengono scaricati separatamente da
Hugging Face **solo** quando arriva un job `instruments=1` (consenso
già dato nel client), una volta sola, in un file `.part` verificato per
dimensione e SHA-256
(`7ce55792e2231c93fbf92de95f5fd5b3a5e6c89f7db690dfd693e8f1dce56869`)
prima di essere usato; download/hash falliti o annullamento rimuovono
il `.part` e danno un errore chiaro. `GET /capabilities` dichiara
`instruments: true` solo se il modello è presente e verificato oppure
scaricabile on-demand (`instrumentsModel.downloadable`), insieme a
provider previsto, catena di fallback e `graphOptimization: disabled`;
lo stato del job dichiara provider/engine reali, eventuale fallback e
guadagno comune applicato.

- Provider: CUDA se è installato `onnxruntime-gpu`, DirectML se è
  installato `onnxruntime-directml`, altrimenti CPU — sempre dichiarato
  quello reale, con ripiego dichiarato sul successivo se la GPU
  fallisce (incluso OOM GPU); OOM su CPU = errore chiaro, niente
  risultati parziali. Il `requirements.txt` base installa la CPU.
- `keepChoirs=1` resta invariato e si può combinare: seconda passata
  cori sulla voce HTDemucs, risultati extra `voce_principale`/`cori`,
  stesso guadagno comune.
- Limiti onesti: chitarra/pianoforte sono gli stem più sperimentali
  (possono restare quasi vuoti o contenere residui); su CPU un brano
  richiede minuti; gli stem in RAM crescono con la durata (circa
  130 MB per minuto di audio per i 6 stem, più copie di lavoro).
- Variabili: `VOCELIBERA_INSTRUMENTS=0` disattiva la funzione,
  `VOCELIBERA_INSTRUMENTS_DOWNLOAD=0` vieta il download on-demand
  (serve allora il file già presente e verificato),
  `VOCELIBERA_HTDEMUCS_MODEL=/percorso/file.onnx` indica un file già
  presente da verificare e usare senza scaricarlo.

## Avvio rapido sul tuo PC (consigliato: gratis e privato)

### Windows
1. Installa Python 3.11+ da python.org (spunta "Add to PATH").
2. Installa ffmpeg: `winget install Gyan.FFmpeg` (oppure scaricalo da
   ffmpeg.org e mettilo nel PATH). Senza ffmpeg accetta solo WAV.
3. In questa cartella:
   ```
   pip install -r requirements.txt
   python server.py
   ```
4. Il server stampa il **token**. Consenti l'accesso in rete locale
   quando Windows Firewall lo chiede.
5. Trova l'IP del PC: `ipconfig` → indirizzo IPv4 (es. 192.168.1.20).
6. In VoceLibera: **Motore → Remoto**, URL `http://192.168.1.20:8765`,
   incolla il token, tocca **Test connessione**.

Per fissare il token (così non cambia a ogni avvio):
`set VOCELIBERA_TOKEN=una-frase-segreta-lunga` prima di avviare,
oppure `python server.py --token una-frase-segreta-lunga`.

GPU NVIDIA su Windows: `pip install onnxruntime-gpu` al posto di
`onnxruntime` (richiede driver CUDA compatibili); il server usa da
solo il provider CUDA se presente.

### Linux / macOS
```
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt
python server.py
```
ffmpeg: `sudo apt install ffmpeg` (Debian/Ubuntu) o `brew install ffmpeg`.

### Docker (CPU)
```
docker build -t vocelibera-server .
docker run -p 8765:8080 -e VOCELIBERA_TOKEN=una-frase-segreta-lunga \
  -v vocelibera-data:/data vocelibera-server
```
Per GPU servono immagine con `onnxruntime-gpu`, driver NVIDIA e
`--gpus all` (NVIDIA Container Toolkit).

## Sicurezza e privacy — leggi prima di esporlo

- **HTTP in chiaro = solo rete locale fidata** (casa tua). Token e file
  viaggiano leggibili da chi è sulla stessa rete.
- Fuori casa: **HTTPS** con reverse proxy (Caddy/Nginx + certificato)
  oppure **VPN** privata (es. Tailscale: installi sul PC e sul telefono,
  usi l'IP Tailscale del PC come URL — resta HTTP ma dentro la VPN
  cifrata). Non aprire la porta sul router verso internet in HTTP.
- Il token è l'unica chiave: lungo e segreto, non condividerlo.
- Chi gestisce il server vede i file inviati: usalo solo su macchine tue.

## Cloud: Google Cloud Run (e Firebase)

Lo stesso container gira su Cloud Run. Note oneste:

- **Firebase Cloud Functions non va bene** per questo lavoro: niente
  GPU e limiti di durata/memoria pensati per funzioni brevi. Firebase
  può stare davanti (Hosting + rewrite verso Cloud Run), ma il motore
  è Cloud Run.
- Cloud Run **CPU**: quota gratuita mensile generosa (180.000
  vCPU-secondi), ma serve account di fatturazione (carta) e la
  separazione CPU richiede minuti a brano; oltre quota paghi a consumo.
- Cloud Run **GPU** (NVIDIA L4): nessuna quota gratuita, circa
  **0,67 $/ora** di GPU + CPU/memoria → pochi centesimi a canzone se
  l'istanza si spegne a riposo (`--min-instances=0`), ma con account
  di fatturazione e possibili costi se qualcuno abusa del token.
- Imposta **sempre** `VOCELIBERA_TOKEN` come segreto e un budget alert.
  L'endpoint Cloud Run è HTTPS: in app usa l'URL `https://…run.app`.
- I modelli (53/67 MB) vengono riscaricati a ogni nuova istanza se il
  filesystem è effimero: la prima separazione dopo l'avvio a freddo è
  più lenta. Con volume persistente si evita.

Esempio di deploy (CPU, da adattare):
```
gcloud run deploy vocelibera-server --source . --region europe-west1 \
  --allow-unauthenticated --min-instances=0 --timeout=3600 \
  --memory=4Gi --cpu=4 \
  --set-env-vars VOCELIBERA_TOKEN=una-frase-segreta-lunga
```
`--allow-unauthenticated` serve perché l'app si autentica col token,
non con l'account Google: il token resta obbligatorio a ogni richiesta.

## API (per curiosità / integrazioni)

Tutte le rotte tranne `/health` richiedono `Authorization: Bearer <token>`.

| Rotta | Descrizione |
|---|---|
| `GET /health` | vivo + versione (senza token) |
| `GET /capabilities` | provider, ffmpeg, modelli scaricati, coda |
| `POST /jobs?model=rapido\|hq&title=…[&keepChoirs=1]` | upload file grezzo (header `X-Filename`), risponde 202 + job |
| `POST /jobs?instruments=1&title=…[&keepChoirs=1]` | Strumenti personale (anche `mode=instruments`); scarica il modello on-demand se manca |
| `GET /jobs/{id}` | stato: queued/running/done/error/cancelled, progress, label, engine/provider/fallback/gainDb/results |
| `POST /jobs/{id}/cancel` | annulla |
| `GET /jobs/{id}/result/base.wav` · `voce.wav` | scarica il risultato |
| `GET /jobs/{id}/result/voce_principale.wav` · `cori.wav` | solo job `keepChoirs=1` |
| `GET /jobs/{id}/result/batteria.wav` · `basso.wav` · `altro.wav` · `chitarra.wav` · `pianoforte.wav` · `voce_strumenti.wav` | solo job `instruments=1` (più `base.wav`/`voce.wav` di compatibilità) |
| `DELETE /jobs/{id}` | cancella job e file dal server |

Variabili: `PORT` (8765), `HOST` (0.0.0.0), `VOCELIBERA_TOKEN`,
`VOCELIBERA_DATA` (cartella dati/modelli), `VOCELIBERA_MAX_UPLOAD_MB`
(500), `VOCELIBERA_JOB_TTL_S` (3600), `VOCELIBERA_INSTRUMENTS` (1),
`VOCELIBERA_INSTRUMENTS_DOWNLOAD` (1), `VOCELIBERA_HTDEMUCS_MODEL`
(percorso modello Strumenti già presente, facoltativo).

## Licenze

Codice del server originale. Modelli UVR MDX-Net scaricati dal
repository pubblico dei modelli Ultimate Vocal Remover, come nell'app;
ONNX Runtime MIT. I pesi HTDemucs 6s di Strumenti hanno licenza non
pulita/non commerciale: uso solo personale, mai inclusi o ridistribuiti
con installer/repository/APK. Separare brani altrui e ridistribuire
base/voce/stem resta responsabilità di chi usa il server.
