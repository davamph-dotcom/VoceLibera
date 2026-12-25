#!/usr/bin/env python3
"""VoceLibera Server — motore remoto opzionale di separazione voce/base.

Codice originale, solo libreria standard Python + onnxruntime (+numpy,
sua dipendenza). Stessa pipeline MDX-Net dell'app Android: STFT -> rete
ONNX UVR -> iSTFT a blocchi con margine di contesto; il modello prevede
la BASE, la voce e' mix - base*compensate. Normalizzazione comune a
-1 dBFS, export WAV PCM16 stereo 44.1 kHz identico a quello locale.

Strumenti (personale, job con instruments=1): HTDemucs 6s fp16weights
ONNX, segmenti da 343980 campioni con overlap 25%, 6 stem (batteria,
basso, altro, voce, chitarra, pianoforte) piu' base/voce di
compatibilita'. I pesi hanno licenza non pulita/non commerciale: NON
sono inclusi in installer/repository/APK e non vengono mai
ridistribuiti dal server; vengono scaricati separatamente, solo su
richiesta di un job strumenti (consenso gia' dato nel client), con
verifica di dimensione e SHA-256. Uso solo personale.

Avvio:
    python server.py [--port 8765] [--host 0.0.0.0] [--token SEGRETO]

Il token e' obbligatorio: da --token, da variabile VOCELIBERA_TOKEN,
oppure generato casualmente e stampato all'avvio. In VoceLibera:
Motore = Remoto, URL = http://IP-DEL-PC:8765, token = quello stampato.

Sicurezza: HTTP in chiaro va bene SOLO in rete locale fidata. Fuori casa
usa HTTPS (reverse proxy) o una VPN (es. Tailscale). Vedi README.md.
"""
import argparse
import hashlib
import hmac
import json
import os
import queue
import re
import secrets
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

VERSION = "1.2.0"
TARGET_SR = 44100
HOP = 1024
DIM_T = 256
CHUNK = HOP * (DIM_T - 1)  # 261120 campioni (~5,9 s), come nell'app

MODELS = {
    "rapido": {
        "label": "Rapido",
        "file": "UVR-MDX-NET-Inst_Main.onnx",
        "url": "https://github.com/TRvlvr/model_repo/releases/download/"
               "all_public_uvr_models/UVR-MDX-NET-Inst_Main.onnx",
        "size": 52_786_726,
        "sha256": "8ab401dfe4a548b87deb64f975294bd56ff946aa32903f53b4b24bb13b2cce1e",
        "n_fft": 5120, "dim_f": 2048, "compensate": 1.025, "margin": 22050,
    },
    "hq": {
        "label": "Qualità HQ",
        "file": "UVR-MDX-NET-Inst_HQ_3.onnx",
        "url": "https://github.com/TRvlvr/model_repo/releases/download/"
               "all_public_uvr_models/UVR-MDX-NET-Inst_HQ_3.onnx",
        "size": 66_759_214,
        "sha256": "317554b07fe1ea5279a77f2b1520a41ea4b93432560c4ffd08792c30fddf9adc",
        "n_fft": 6144, "dim_f": 3072, "compensate": 1.022, "margin": 44100,
    },
    # Seconda passata facoltativa "Mantieni i cori" (v2.4.0 app):
    # output diretto = cori/seconde voci, principale = voci - cori*1.065.
    "cori": {
        "label": "Cori (karaoke)",
        "file": "UVR_MDXNET_KARA_2.onnx",
        "url": "https://github.com/TRvlvr/model_repo/releases/download/"
               "all_public_uvr_models/UVR_MDXNET_KARA_2.onnx",
        "size": 52_786_726,
        "sha256": "bf32e15105a09c0f7dddd2b67346146334d6f3ecb399ed7638eba2ab07cbf5f4",
        "n_fft": 5120, "dim_f": 2048, "compensate": 1.065, "margin": 44100,
    },
}

# ------------------------------------------------- Strumenti (personale)
# HTDemucs 6s: pesi con licenza non pulita/non commerciale. Solo uso
# personale di Davide: mai in installer/repository/APK, mai serviti via
# HTTP, scaricati separatamente on-demand (solo job instruments=1, dopo
# il consenso nel client) e verificati per dimensione + SHA-256.
INSTRUMENTS_MODEL = {
    "label": "Strumenti HTDemucs 6s (personale)",
    "file": "htdemucs_6s_fp16weights.onnx",
    "url": "https://huggingface.co/StemSplitio/htdemucs-6s-onnx/resolve/"
           "main/htdemucs_6s_fp16weights.onnx",
    "size": 136_428_532,
    "sha256": "7ce55792e2231c93fbf92de95f5fd5b3a5e6c89f7db690dfd693e8f1"
              "dce56869",
}
# Ordine di output del modello -> nome risultato servito al client.
INSTRUMENT_STEMS = [
    ("drums", "batteria"),
    ("bass", "basso"),
    ("other", "altro"),
    ("vocals", "voce_strumenti"),
    ("guitar", "chitarra"),
    ("piano", "pianoforte"),
]
INSTRUMENT_RESULTS = [name for _src, name in INSTRUMENT_STEMS] + ["base", "voce"]
RESULT_NAMES = (["base", "voce", "voce_principale", "cori"]
                + [name for _src, name in INSTRUMENT_STEMS])
INSTRUMENTS_SEGMENT = 343_980          # input mix [1,2,343980]
INSTRUMENTS_OVERLAP = INSTRUMENTS_SEGMENT // 4   # 25% = 85995
INSTRUMENTS_STRIDE = INSTRUMENTS_SEGMENT - INSTRUMENTS_OVERLAP
VOCALS_INDEX = 3                       # vocals nell'ordine di output

DATA_DIR = Path(os.environ.get("VOCELIBERA_DATA", "vocelibera-data")).resolve()
MAX_UPLOAD = int(os.environ.get("VOCELIBERA_MAX_UPLOAD_MB", "500")) * 1_000_000
JOB_TTL = int(os.environ.get("VOCELIBERA_JOB_TTL_S", "3600"))
TOKEN = ""

try:
    import numpy as np
    import onnxruntime as ort
    ORT_OK = True
    ORT_ERROR = ""
except Exception as e:  # onnxruntime assente: health ok, jobs rifiutati
    np = None
    ort = None
    ORT_OK = False
    ORT_ERROR = str(e)


def log(msg):
    print(f"[{time.strftime('%H:%M:%S')}] {msg}", flush=True)


_FFMPEG_CACHE = None
_FFMPEG_SEARCHED = False


def find_ffmpeg():
    """Trova ffmpeg anche se il processo server ha un PATH vecchio.

    Le attivita' pianificate possono partire con l'ambiente di prima
    dell'installazione via winget: oltre al PATH cerchiamo nelle posizioni
    note di winget e accanto al server.
    """
    global _FFMPEG_CACHE, _FFMPEG_SEARCHED
    if _FFMPEG_SEARCHED:
        return _FFMPEG_CACHE
    _FFMPEG_SEARCHED = True
    candidates = []
    for env_name in ("VOCELIBERA_FFMPEG", "FFMPEG_PATH"):
        value = os.environ.get(env_name, "").strip()
        if value:
            candidates.append(Path(value))
    which = shutil.which("ffmpeg")
    if which:
        candidates.append(Path(which))
    here = Path(__file__).resolve().parent
    candidates += [
        here / "ffmpeg.exe",
        here / "ffmpeg" / "bin" / "ffmpeg.exe",
        here.parent / "ffmpeg" / "ffmpeg.exe",
        here.parent / "ffmpeg" / "bin" / "ffmpeg.exe",
        Path("C:/ffmpeg/bin/ffmpeg.exe"),
    ]
    local_app_data = os.environ.get("LOCALAPPDATA", "")
    if local_app_data:
        winget = Path(local_app_data) / "Microsoft" / "WinGet"
        candidates.append(winget / "Links" / "ffmpeg.exe")
        packages = winget / "Packages"
        if packages.is_dir():
            candidates += sorted(packages.glob("Gyan.FFmpeg*/**/ffmpeg.exe"))
    program_files = os.environ.get("ProgramFiles", "")
    if program_files:
        candidates.append(Path(program_files) / "ffmpeg" / "bin" / "ffmpeg.exe")
    for candidate in candidates:
        try:
            if candidate.is_file():
                _FFMPEG_CACHE = str(candidate)
                return _FFMPEG_CACHE
        except OSError:
            continue
    _FFMPEG_CACHE = None
    return None


def providers():
    if not ORT_OK:
        return []
    avail = ort.get_available_providers()
    pref = ["CUDAExecutionProvider", "CoreMLExecutionProvider",
            "DmlExecutionProvider", "CPUExecutionProvider"]
    return [p for p in pref if p in avail] or avail


PROVIDER_LABELS = {
    "CUDAExecutionProvider": "CUDA",
    "DmlExecutionProvider": "DirectML",
    "CoreMLExecutionProvider": "CoreML",
    "CPUExecutionProvider": "CPU",
}


def provider_label(provider):
    return PROVIDER_LABELS.get(provider, provider or "CPU")


def instruments_provider_chain():
    """Provider reali disponibili per Strumenti, in ordine di prova.

    CUDA/DirectML esistono solo se il pacchetto onnxruntime installato
    li include (onnxruntime-gpu / onnxruntime-directml); con il
    pacchetto base resta la CPU, dichiarato tale, mai spacciato per GPU.
    """
    if not ORT_OK:
        return []
    avail = ort.get_available_providers()
    pref = ["CUDAExecutionProvider", "DmlExecutionProvider",
            "CoreMLExecutionProvider", "CPUExecutionProvider"]
    chain = [p for p in pref if p in avail]
    if "CPUExecutionProvider" in avail and "CPUExecutionProvider" not in chain:
        chain.append("CPUExecutionProvider")
    return chain or list(avail)


def _env_flag(name, default=True):
    value = os.environ.get(name, "").strip().lower()
    if value in ("1", "true", "yes", "on"):
        return True
    if value in ("0", "false", "no", "off"):
        return False
    return default


def instruments_enabled():
    return _env_flag("VOCELIBERA_INSTRUMENTS", True)


def instruments_download_allowed():
    return _env_flag("VOCELIBERA_INSTRUMENTS_DOWNLOAD", True)


def instruments_model_path():
    override = os.environ.get("VOCELIBERA_HTDEMUCS_MODEL", "").strip()
    if override:
        return Path(override).expanduser()
    return DATA_DIR / "models" / INSTRUMENTS_MODEL["file"]


# Cache di verifica: (percorso, dimensione, mtime_ns) -> bool. Evita di
# ricalcolare lo SHA-256 di 136 MB a ogni /capabilities, ma un file
# sostituito (dimensione o mtime diversi) viene riverificato.
_INSTRUMENTS_VERIFIED = {}
_INSTRUMENTS_VERIFIED_LOCK = threading.Lock()


def _sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as fh:
        while True:
            buf = fh.read(1024 * 1024)
            if not buf:
                break
            digest.update(buf)
    return digest.hexdigest()


def instruments_model_verified(path=None):
    """True solo se il file esiste, ha la dimensione esatta e lo
    SHA-256 atteso. Nessun download qui: e' una pura verifica locale."""
    path = path or instruments_model_path()
    try:
        st = path.stat()
    except OSError:
        return False
    if not path.is_file() or st.st_size != INSTRUMENTS_MODEL["size"]:
        return False
    key = (str(path), st.st_size, st.st_mtime_ns)
    with _INSTRUMENTS_VERIFIED_LOCK:
        cached = _INSTRUMENTS_VERIFIED.get(key)
    if cached is not None:
        return cached
    try:
        ok = _sha256_file(path) == INSTRUMENTS_MODEL["sha256"]
    except OSError:
        ok = False
    with _INSTRUMENTS_VERIFIED_LOCK:
        _INSTRUMENTS_VERIFIED.clear()
        _INSTRUMENTS_VERIFIED[key] = ok
    return ok


def instruments_model_status():
    path = instruments_model_path()
    present = path.is_file()
    verified = instruments_model_verified(path) if present else False
    downloadable = instruments_enabled() and instruments_download_allowed()
    return {
        "label": INSTRUMENTS_MODEL["label"],
        "file": INSTRUMENTS_MODEL["file"],
        "present": present,
        "downloaded": verified,
        "verified": verified,
        "downloadable": downloadable,
        "downloadOnDemand": True,
        "personalOnly": True,
        "sizeBytes": INSTRUMENTS_MODEL["size"],
        "sizeMb": INSTRUMENTS_MODEL["size"] // 1_000_000,
        "sha256": INSTRUMENTS_MODEL["sha256"],
    }


def instruments_available():
    """capabilities.instruments: True solo se il modello e' presente e
    verificato, oppure scaricabile on-demand dichiarato (e onnxruntime
    c'e'). Mai True per un modello assente e non scaricabile."""
    if not ORT_OK or not instruments_enabled():
        return False
    return instruments_model_verified() or instruments_download_allowed()


def instruments_unavailable_reason():
    if not ORT_OK:
        return ("Sul server manca onnxruntime: installa le dipendenze "
                "(pip install -r requirements.txt). Dettaglio: " + ORT_ERROR)
    if not instruments_enabled():
        return ("Strumenti disattivato sul server "
                "(VOCELIBERA_INSTRUMENTS=0).")
    if instruments_model_path().is_file():
        return ("Modello Strumenti presente sul server ma non verificato "
                "(dimensione o SHA-256 diversi) e download disattivato "
                "(VOCELIBERA_INSTRUMENTS_DOWNLOAD=0): sostituiscilo con il "
                "file integro oppure riattiva il download on-demand.")
    return ("Modello Strumenti assente sul server e download disattivato "
            "(VOCELIBERA_INSTRUMENTS_DOWNLOAD=0): riattiva il download "
            "on-demand oppure colloca il file verificato in "
            + str(instruments_model_path()) + ".")


def ensure_instruments_model(on_progress, is_cancelled):
    """Modello Strumenti pronto e verificato, scaricandolo se serve.

    Chiamata SOLO da un job instruments (consenso gia' dato nel client):
    /capabilities e i job normali non scaricano mai questi pesi.
    Download in .part, verifica dimensione + SHA-256, poi sostituzione
    atomica; in caso di errore/annullamento il .part viene rimosso.
    """
    if not instruments_enabled():
        raise RuntimeError(instruments_unavailable_reason())
    dest = instruments_model_path()
    if instruments_model_verified(dest):
        return dest
    present_unverified = dest.is_file()
    if not instruments_download_allowed():
        raise RuntimeError(instruments_unavailable_reason())
    spec = INSTRUMENTS_MODEL
    try:
        dest.parent.mkdir(parents=True, exist_ok=True)
    except OSError as e:
        raise RuntimeError(
            f"Cartella modelli non scrivibile sul server ({dest.parent}): {e}")
    part = dest.with_name(dest.name + ".part")
    label = ("Modello Strumenti non integro: lo riscarico (personale, "
             f"{spec['size'] // 1_000_000} MB)…" if present_unverified else
             "Scarico il modello Strumenti sul server (personale, "
             f"{spec['size'] // 1_000_000} MB, una volta sola)…")
    log(label)
    on_progress(0.0, label)
    digest = hashlib.sha256()
    done = 0
    last_pct = -1
    try:
        req = urllib.request.Request(
            spec["url"], headers={"User-Agent": "VoceLiberaServer/" + VERSION})
        with urllib.request.urlopen(req, timeout=60) as resp, \
                open(part, "wb") as out:
            while True:
                if is_cancelled():
                    raise InterruptedError("Separazione annullata")
                buf = resp.read(256 * 1024)
                if not buf:
                    break
                done += len(buf)
                if done > spec["size"]:
                    raise RuntimeError(
                        "Download modello Strumenti interrotto: ricevuti "
                        "piu' byte del previsto (dimensione non valida).")
                out.write(buf)
                digest.update(buf)
                pct = done * 100 // spec["size"]
                if pct != last_pct:
                    last_pct = pct
                    on_progress(done / spec["size"],
                                f"Scarico il modello Strumenti… {pct}%")
    except InterruptedError:
        part.unlink(missing_ok=True)
        raise
    except RuntimeError:
        part.unlink(missing_ok=True)
        raise
    except (urllib.error.URLError, OSError) as e:
        part.unlink(missing_ok=True)
        raise RuntimeError(
            "Download del modello Strumenti fallito sul server "
            f"({e}). Controlla la connessione del server e riprova: "
            "nessun file parziale e' stato tenuto.")
    if done != spec["size"]:
        part.unlink(missing_ok=True)
        raise RuntimeError(
            f"Download modello Strumenti incompleto: {done} byte su "
            f"{spec['size']} attesi. Riprova.")
    if digest.hexdigest().lower() != spec["sha256"]:
        part.unlink(missing_ok=True)
        raise RuntimeError(
            "Modello Strumenti scaricato non integro (SHA-256 diverso da "
            "quello atteso): file scartato, riprova.")
    try:
        part.replace(dest)
    except OSError as e:
        part.unlink(missing_ok=True)
        raise RuntimeError(f"Impossibile salvare il modello Strumenti: {e}")
    with _INSTRUMENTS_VERIFIED_LOCK:
        _INSTRUMENTS_VERIFIED.clear()
    if not instruments_model_verified(dest):
        raise RuntimeError(
            "Modello Strumenti salvato ma verifica finale fallita "
            "(dimensione/SHA-256): riprova.")
    log("Modello Strumenti pronto e verificato (SHA-256 ok).")
    on_progress(1.0, "Modello Strumenti pronto e verificato.")
    return dest


# ---------------------------------------------------------------- modelli
def model_path(model_id):
    return DATA_DIR / "models" / MODELS[model_id]["file"]


def model_ready(model_id):
    p = model_path(model_id)
    return p.exists() and p.stat().st_size > 10_000_000


def ensure_model(model_id, on_progress):
    """Scarica il modello una volta, con verifica SHA-256 (come l'app)."""
    spec = MODELS[model_id]
    dest = model_path(model_id)
    if model_ready(model_id):
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    part = dest.with_suffix(".onnx.part")
    log(f"Scarico modello {spec['label']} ({spec['size'] // 1_000_000} MB)…")
    on_progress(0.0, f"Scarico il modello {spec['label']} sul server…")
    digest = hashlib.sha256()
    done = 0
    req = urllib.request.Request(spec["url"],
                                 headers={"User-Agent": "VoceLiberaServer/1.0"})
    with urllib.request.urlopen(req, timeout=60) as resp, open(part, "wb") as out:
        while True:
            buf = resp.read(256 * 1024)
            if not buf:
                break
            out.write(buf)
            digest.update(buf)
            done += len(buf)
            on_progress(done / spec["size"],
                        f"Scarico il modello {spec['label']} sul server… "
                        f"{done * 100 // spec['size']}%")
    if digest.hexdigest().lower() != spec["sha256"]:
        part.unlink(missing_ok=True)
        raise RuntimeError("Modello scaricato non integro (SHA-256 diverso). Riprova.")
    part.replace(dest)
    log(f"Modello {spec['label']} pronto e verificato.")
    return dest


# ------------------------------------------------------------------ audio
def decode_audio(path):
    """Ritorna array float32 (2, frames) a 44.1 kHz stereo.

    Con ffmpeg installato decodifica tutto (MP3/M4A/FLAC/OGG/WAV…);
    senza, solo WAV PCM (8/16/24/32 bit) con la libreria standard.
    """
    ffmpeg = find_ffmpeg()
    if ffmpeg:
        raw = path.with_suffix(".decoded.raw")
        r = subprocess.run(
            [ffmpeg, "-v", "error", "-y", "-i", str(path),
             "-ac", "2", "-ar", str(TARGET_SR), "-f", "f32le", str(raw)],
            capture_output=True, text=True, timeout=1800)
        if r.returncode != 0 or not raw.exists() or raw.stat().st_size == 0:
            raise RuntimeError("Decodifica audio fallita sul server: "
                               + (r.stderr.strip()[-300:] or "file non valido"))
        data = np.fromfile(raw, dtype="<f4")
        raw.unlink(missing_ok=True)
        frames = len(data) // 2
        if frames == 0:
            raise RuntimeError("Audio vuoto o formato non supportato.")
        return np.ascontiguousarray(data[:frames * 2].reshape(frames, 2).T)
    # Fallback senza ffmpeg: WAV PCM via modulo wave.
    try:
        with wave.open(str(path), "rb") as w:
            ch, width, sr, n = (w.getnchannels(), w.getsampwidth(),
                                w.getframerate(), w.getnframes())
            raw = w.readframes(n)
    except Exception:
        raise RuntimeError(
            "Sul server manca ffmpeg: senza, accetto solo file WAV PCM. "
            "Installa ffmpeg (vedi README) oppure invia un WAV.")
    if width == 1:
        data = (np.frombuffer(raw, dtype=np.uint8).astype(np.float32) - 128) / 128
    elif width == 2:
        data = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768
    elif width == 3:
        b = np.frombuffer(raw, dtype=np.uint8).reshape(-1, 3).astype(np.int32)
        v = b[:, 0] | (b[:, 1] << 8) | (b[:, 2] << 16)
        v = np.where(v >= 1 << 23, v - (1 << 24), v)
        data = v.astype(np.float32) / 8388608
    elif width == 4:
        data = np.frombuffer(raw, dtype="<i4").astype(np.float32) / 2147483648
    else:
        raise RuntimeError(f"WAV con campioni da {width * 8} bit non supportato.")
    frames = len(data) // ch
    data = data[:frames * ch].reshape(frames, ch)
    stereo = np.stack([data[:, 0], data[:, 1] if ch > 1 else data[:, 0]])
    if sr != TARGET_SR:  # ricampionamento lineare, come nell'app
        out_frames = int(frames * TARGET_SR / sr)
        x_old = np.arange(frames)
        x_new = np.linspace(0, frames - 1, out_frames)
        stereo = np.stack([np.interp(x_new, x_old, stereo[0]),
                           np.interp(x_new, x_old, stereo[1])]).astype(np.float32)
    return np.ascontiguousarray(stereo, dtype=np.float32)


def write_wav_pcm16(path, stereo):
    frames = stereo.shape[1]
    inter = np.empty(frames * 2, dtype=np.float32)
    inter[0::2] = stereo[0]
    inter[1::2] = stereo[1]
    pcm = (np.clip(inter, -1.0, 1.0) * 32767).round().astype("<i2")
    with wave.open(str(path), "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(TARGET_SR)
        w.writeframes(pcm.tobytes())


# ------------------------------------------------------------- pipeline MDX
def separate_direct(mix, spec, model_file, on_progress, is_cancelled):
    """Stessa pipeline dell'app: blocchi CHUNK, margine di contesto,
    STFT Hann periodica, bin 0..2 azzerati, iSTFT overlap-add."""
    n_fft, dim_f, margin = spec["n_fft"], spec["dim_f"], spec["margin"]
    gen = CHUNK - 2 * margin
    frames = mix.shape[1]
    window = (0.5 - 0.5 * np.cos(2 * np.pi * np.arange(n_fft) / n_fft)).astype(np.float32)
    win_sq = window * window
    # Indici STFT con reflect ai bordi del blocco, identici all'app.
    centers = np.arange(DIM_T) * HOP
    idx = centers[:, None] - n_fft // 2 + np.arange(n_fft)[None, :]
    idx = np.where(idx < 0, -idx, idx)
    idx = np.where(idx >= CHUNK, 2 * (CHUNK - 1) - idx, idx)
    idx = np.clip(idx, 0, CHUNK - 1)

    opts = ort.SessionOptions()
    opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
    opts.intra_op_num_threads = max(2, min(16, os.cpu_count() or 4))
    session = ort.InferenceSession(str(model_file), opts, providers=providers())
    backend = session.get_providers()[0] if session.get_providers() else "CPU"
    log(f"Inferenza con provider: {backend}")

    total_chunks = max(1, (frames + gen - 1) // gen)
    base = np.zeros((2, total_chunks * gen), dtype=np.float32)
    t0 = time.time()
    for chunk_idx in range(total_chunks):
        if is_cancelled():
            raise InterruptedError("Separazione annullata")
        gen_start = chunk_idx * gen
        seg = np.zeros((2, CHUNK), dtype=np.float32)
        src_from = gen_start - margin
        lo, hi = max(0, src_from), min(frames, src_from + CHUNK)
        if hi > lo:
            seg[:, lo - src_from:hi - src_from] = mix[:, lo:hi]
        # STFT -> tensore [1,4,dimF,256] (piani: L re, L im, R re, R im)
        framed = seg[:, idx] * window  # (2, 256, n_fft)
        spec_c = np.fft.rfft(framed, axis=2)[:, :, :dim_f]  # (2,256,dimF)
        spec_c[:, :, :3] = 0  # bin 0..2 azzerati come UVR/app
        inp = np.empty((1, 4, dim_f, DIM_T), dtype=np.float32)
        inp[0, 0] = spec_c[0].real.T
        inp[0, 1] = spec_c[0].imag.T
        inp[0, 2] = spec_c[1].real.T
        inp[0, 3] = spec_c[1].imag.T
        out = session.run(None, {"input": inp})[0][0]  # (4,dimF,256)
        # iSTFT overlap-add
        full = np.zeros((2, DIM_T, n_fft // 2 + 1), dtype=np.complex64)
        full[0, :, :dim_f] = (out[0] + 1j * out[1]).T
        full[1, :, :dim_f] = (out[2] + 1j * out[3]).T
        rec = np.fft.irfft(full, n=n_fft, axis=2).astype(np.float32) * window
        acc = np.zeros((2, CHUNK + n_fft), dtype=np.float32)
        wsum = np.zeros(CHUNK + n_fft, dtype=np.float32)
        for f in range(DIM_T):
            s = f * HOP
            acc[:, s:s + n_fft] += rec[:, f]
            wsum[s:s + n_fft] += win_sq
        start = margin + n_fft // 2
        w = np.where(wsum[start:start + gen] > 1e-8, wsum[start:start + gen], 1.0)
        base[:, gen_start:gen_start + gen] = acc[:, start:start + gen] / w
        done = chunk_idx + 1
        elapsed = time.time() - t0
        eta = elapsed / done * (total_chunks - done)
        label = (f"Blocco {done} di {total_chunks} · trascorsi {int(elapsed)}s"
                 + (f" · restano circa {int(eta)}s" if eta > 1 else ""))
        on_progress(done / total_chunks, label)
    return base[:, :frames], backend


def separate(mix, spec, model_file, on_progress, is_cancelled):
    base, backend = separate_direct(
        mix, spec, model_file, on_progress, is_cancelled)
    voce = mix - base * spec["compensate"]
    peak = max(float(np.abs(base).max(initial=0)),
               float(np.abs(voce).max(initial=0)))
    scale = 0.891 / peak if peak > 0.891 else 1.0  # -1 dBFS, come l'app
    return base * scale, voce * scale, backend


def separate_keep_choirs(mix, spec, model_file, choir_file,
                         on_progress, is_cancelled):
    """Base/voci complete + seconda passata KARA_2 sulle voci.

    Guadagno comune a stem e mix preset (base+cori, base+principale,
    tutto): rapporti invariati, cori mai alzati in silenzio.
    Ritorna (base, voce, principale, cori, backend, guadagno_db).
    """
    base, backend = separate_direct(
        mix, spec, model_file,
        lambda p, l: on_progress(p * 0.52, "Passata 1/2 base e voci · " + l),
        is_cancelled)
    voce = mix - base * spec["compensate"]
    cori, choir_backend = separate_direct(
        voce, MODELS["cori"], choir_file,
        lambda p, l: on_progress(
            0.52 + p * 0.43, "Passata 2/2 cori (sperimentale) · " + l),
        is_cancelled)
    lead = voce - cori * MODELS["cori"]["compensate"]
    peak = max(
        float(np.abs(x).max(initial=0))
        for x in (base, voce, lead, cori, base + cori, base + lead,
                  base + lead + cori))
    scale = 0.891 / peak if peak > 0.891 else 1.0
    gain_db = 20 * np.log10(scale) if scale > 0 else 0.0
    on_progress(0.97, "Scrivo base, voce principale e cori…")
    return (base * scale, voce * scale, lead * scale, cori * scale,
            f"{backend} + cori {choir_backend}", float(gain_db))


# ------------------------------------------------ pipeline Strumenti 6s
def instruments_segments(total_frames):
    """Segmenti [inizio, fine) da 343980 campioni, overlap 25%."""
    if total_frames <= 0:
        return []
    starts = list(range(0, total_frames, INSTRUMENTS_STRIDE))
    return [(s, min(s + INSTRUMENTS_SEGMENT, total_frames)) for s in starts]


def _instruments_window():
    # Finestra trapezoidale con fade lineare nella zona di overlap,
    # normalizzata dai pesi accumulati (come la prova del 2026-12-23):
    # ai bordi del brano il peso si annulla solo sul primissimo campione.
    window = np.ones(INSTRUMENTS_SEGMENT, dtype=np.float32)
    fade = np.linspace(0, 1, INSTRUMENTS_OVERLAP, dtype=np.float32)
    window[:INSTRUMENTS_OVERLAP] = fade
    window[-INSTRUMENTS_OVERLAP:] = fade[::-1]
    return window


def create_instruments_session(model_file, provider):
    """Sessione ORT per HTDemucs: graph optimization OFF (richiesta dal
    modello), arena/pattern memoria off, thread prudenti."""
    opts = ort.SessionOptions()
    opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_DISABLE_ALL
    opts.enable_cpu_mem_arena = False
    opts.enable_mem_pattern = False
    opts.intra_op_num_threads = max(1, min(4, os.cpu_count() or 2))
    opts.inter_op_num_threads = 1
    try:
        opts.execution_mode = ort.ExecutionMode.ORT_SEQUENTIAL
    except Exception:
        pass
    return ort.InferenceSession(str(model_file), opts, providers=[provider])


def _is_provider_or_oom_error(exc):
    text = str(exc).lower()
    return any(k in text for k in (
        "out of memory", "outofmemory", "oom", "bad_alloc", "memory",
        "cuda", "cudnn", "cublas", "directml", "dml", "device",
        "provider", "gpu"))


def _oom_message(detail=""):
    return ("Memoria insufficiente sul server durante Strumenti (OOM)"
            + (f": {detail}" if detail else "")
            + ". Chiudi altre applicazioni sul server o prova un brano "
              "piu' corto; nessun risultato parziale e' stato salvato.")


def _separate_instruments_once(mix, session, provider, on_progress,
                               is_cancelled):
    frames = mix.shape[1]
    inputs = session.get_inputs()
    outputs = session.get_outputs()
    if not inputs or not outputs:
        raise RuntimeError("Modello Strumenti non valido: input/output assenti.")
    in_name, out_name = inputs[0].name, outputs[0].name
    segments = instruments_segments(frames)
    window = _instruments_window()
    try:
        stems = np.zeros((len(INSTRUMENT_STEMS), 2, frames), dtype=np.float32)
        weight = np.zeros(frames, dtype=np.float32)
    except MemoryError:
        raise RuntimeError(_oom_message("allocazione degli stem"))
    t0 = time.time()
    for idx, (start, end) in enumerate(segments):
        if is_cancelled():
            raise InterruptedError("Separazione annullata")
        seg = np.zeros((2, INSTRUMENTS_SEGMENT), dtype=np.float32)
        seg[:, :end - start] = mix[:, start:end]
        x = np.ascontiguousarray(seg[np.newaxis, ...], dtype=np.float32)
        try:
            out = session.run([out_name], {in_name: x})[0]
        except MemoryError:
            raise RuntimeError(_oom_message(provider_label(provider)))
        except Exception as e:
            if _is_provider_or_oom_error(e) and (
                    "memory" in str(e).lower()
                    or "bad_alloc" in str(e).lower()
                    or "oom" in str(e).lower()):
                raise RuntimeError(_oom_message(
                    f"{provider_label(provider)}: {str(e)[:160]}"))
            raise RuntimeError(
                f"Inferenza Strumenti fallita su {provider_label(provider)} "
                f"(segmento {idx + 1}): {e}")
        if out.shape != (1, len(INSTRUMENT_STEMS), 2, INSTRUMENTS_SEGMENT):
            raise RuntimeError(
                "Modello Strumenti: output con forma inattesa "
                f"{tuple(out.shape)}, attesa (1, 6, 2, {INSTRUMENTS_SEGMENT}).")
        if not np.isfinite(out).all():
            raise RuntimeError(
                "Modello Strumenti: output non valido (valori NaN/Inf) "
                f"nel segmento {idx + 1}.")
        clen = end - start
        w = window[:clen]
        stems[:, :, start:end] += out[0, :, :, :clen] * w
        weight[start:end] += w
        del out, x, seg
        done = idx + 1
        elapsed = time.time() - t0
        eta = elapsed / done * (len(segments) - done)
        label = (f"Strumenti ({provider_label(provider)}) · segmento "
                 f"{done} di {len(segments)} · trascorsi {int(elapsed)}s"
                 + (f" · restano circa {int(eta)}s" if eta > 1 else ""))
        on_progress(done / len(segments), label)
    if is_cancelled():
        raise InterruptedError("Separazione annullata")
    weight = np.maximum(weight, 1e-8)
    stems /= weight
    return stems


def separate_instruments(mix, model_file, on_progress, is_cancelled,
                         session_factory=None, provider_chain=None):
    """HTDemucs 6s con fallback dichiarato tra provider.

    Prova CUDA -> DirectML -> CoreML -> CPU (solo quelli realmente
    disponibili). Se la creazione della sessione o l'inferenza su GPU
    falliscono (incluso OOM GPU), riprova sul provider successivo e
    dichiara il fallback; un OOM su CPU e' un errore chiaro, senza
    risultati parziali. Ritorna (stem (6,2,frames), provider reale,
    motivo fallback o ""). Gli stem NON sono ancora normalizzati:
    il guadagno comune si applica dopo (vedi instruments_gain).
    """
    chain = provider_chain or instruments_provider_chain()
    if not chain:
        raise RuntimeError(instruments_unavailable_reason())
    factory = session_factory or (
        lambda provider: create_instruments_session(model_file, provider))
    fallbacks = []
    for pos, provider in enumerate(chain):
        last = pos == len(chain) - 1
        on_progress(0.0, f"Strumenti: avvio motore HTDemucs 6s su "
                         f"{provider_label(provider)} (graph opt off)…")
        try:
            session = factory(provider)
        except Exception as e:
            if last:
                if _is_provider_or_oom_error(e) and "memory" in str(e).lower():
                    raise RuntimeError(_oom_message(str(e)[:200]))
                raise RuntimeError(
                    "Impossibile avviare il modello Strumenti sul server "
                    f"({provider_label(provider)}): {e}")
            reason = (f"{provider_label(provider)} non avviabile "
                      f"({str(e)[:160]}), uso "
                      f"{provider_label(chain[pos + 1])}")
            fallbacks.append(reason)
            log("Strumenti fallback dichiarato: " + reason)
            on_progress(0.0, "Strumenti: " + reason + "…")
            continue
        actual = provider
        try:
            reported = session.get_providers()
            if reported:
                actual = reported[0]
        except Exception:
            pass
        try:
            stems = _separate_instruments_once(
                mix, session, actual, on_progress, is_cancelled)
        except InterruptedError:
            raise
        except RuntimeError as e:
            if not last and _is_provider_or_oom_error(e):
                reason = (f"{provider_label(actual)} fallito durante "
                          f"l'inferenza ({str(e)[:160]}), riprovo con "
                          f"{provider_label(chain[pos + 1])}")
                fallbacks.append(reason)
                log("Strumenti fallback dichiarato: " + reason)
                on_progress(0.0, "Strumenti: " + reason + "…")
                continue
            raise
        log(f"Strumenti inferenza con provider reale: {actual} "
            "(graph optimization off)")
        return stems, actual, "; ".join(fallbacks)
    raise RuntimeError("Strumenti: nessun provider utilizzabile sul server.")


def instruments_gain(stems, lead=None, cori=None):
    """Guadagno comune anti-clipping a -1 dBFS, rapporti invariati.

    Il picco considera i 6 stem, la base (somma dei 5 non-voce) e, se
    presenti, principale/cori e i mix preset base+cori/base+principale/
    tutto. Mai amplificazione: scale <= 1. Ritorna (scale, gain_db, peak).
    Calcolo a blocchi per non allocare un'altra copia intera della base.
    """
    frames = stems.shape[2]
    peak = 0.0
    step = 1_000_000
    for start in range(0, frames, step):
        end = min(frames, start + step)
        chunk = stems[:, :, start:end]
        if chunk.size:
            peak = max(peak, float(np.abs(chunk).max()))
        base = (chunk[0] + chunk[1] + chunk[2] + chunk[4] + chunk[5])
        if base.size:
            peak = max(peak, float(np.abs(base).max()))
        if lead is not None and cori is not None:
            for extra in (lead[:, start:end], cori[:, start:end],
                          base + cori[:, start:end],
                          base + lead[:, start:end],
                          base + lead[:, start:end] + cori[:, start:end]):
                if extra.size:
                    peak = max(peak, float(np.abs(extra).max()))
    scale = 0.891 / peak if peak > 0.891 else 1.0
    gain_db = float(20 * np.log10(scale)) if scale > 0 else 0.0
    return scale, gain_db, peak


# -------------------------------------------------------------------- jobs
class Job:
    def __init__(self, job_id, model_id, title, filename, keep_choirs=False,
                 instruments=False):
        self.id = job_id
        self.model_id = model_id
        self.keep_choirs = keep_choirs
        self.instruments = instruments
        self.title = title
        self.filename = filename
        self.dir = DATA_DIR / "jobs" / job_id
        self.state = "queued"  # queued|running|done|error|cancelled
        self.progress = 0.0
        self.label = "In coda…"
        self.error = ""
        self.backend = ""
        self.engine = ""
        self.provider = ""
        self.graph_optimization = ""
        self.fallback = ""
        self.gain_db = None
        self.results = []
        self.duration_ms = 0
        self.created = time.time()
        self.cancel = threading.Event()

    def public(self):
        mode = ("instruments" if self.instruments
                else "keepChoirs" if self.keep_choirs else "standard")
        return {"id": self.id, "state": self.state,
                "progress": round(self.progress, 4), "label": self.label,
                "error": self.error, "model": self.model_id,
                "backend": self.backend, "durationMs": self.duration_ms,
                "keepChoirs": self.keep_choirs,
                "instruments": self.instruments, "mode": mode,
                "engine": self.engine, "provider": self.provider,
                "providerLabel": provider_label(self.provider)
                if self.provider else "",
                "graphOptimization": self.graph_optimization,
                "fallback": self.fallback, "gainDb": self.gain_db,
                "results": list(self.results)}


JOBS = {}
JOBS_LOCK = threading.Lock()
JOB_QUEUE = queue.Queue()


def cleanup_old_jobs():
    now = time.time()
    with JOBS_LOCK:
        old = [j for j in JOBS.values()
               if j.state in ("done", "error", "cancelled")
               and now - j.created > JOB_TTL]
        for j in old:
            JOBS.pop(j.id, None)
    for j in old:
        shutil.rmtree(j.dir, ignore_errors=True)
        log(f"Job {j.id[:8]} rimosso (scaduto).")


def run_instruments_job(job, prog):
    """Job Strumenti personale: decodifica, modello on-demand verificato,
    HTDemucs 6s, eventuale passata cori sulla voce, guadagno comune,
    scrittura dei 6 stem + base (somma non-voce) + voce (compatibilita').
    Ritorna la stringa backend dichiarata al client."""
    prog(0.02, "Decodifica audio sul server…")
    mix = decode_audio(job.dir / job.filename)
    job.duration_ms = int(mix.shape[1] * 1000 / TARGET_SR)
    log(f"Job {job.id[:8]}: {job.duration_ms // 1000}s, "
        "Strumenti HTDemucs 6s (personale)"
        + (" + Mantieni i cori" if job.keep_choirs else ""))
    # Download SOLO qui: job strumenti esplicito, consenso gia' dato
    # nel client. Un upload non valido non fa scaricare 136 MB.
    model_file = ensure_instruments_model(
        lambda p, l: prog(0.02 + p * 0.06, l), job.cancel.is_set)
    if job.cancel.is_set():
        raise InterruptedError("Separazione annullata")
    job.engine = "HTDemucs 6s (personale, fp16weights)"
    job.graph_optimization = "disabled"
    span = 0.62 if job.keep_choirs else 0.86
    stems, provider, fallback = separate_instruments(
        mix, model_file,
        lambda p, l: prog(0.08 + p * span, l),
        job.cancel.is_set)
    job.provider = provider
    job.fallback = fallback
    del mix
    lead = cori = None
    if job.keep_choirs:
        # keepChoirs invariato anche con Strumenti: seconda passata
        # KARA_2 sulla voce HTDemucs, principale = voce - cori*1.065.
        choir_file = ensure_model(
            "cori", lambda p, l: prog(0.70 + p * 0.03, l))
        cori, choir_backend = separate_direct(
            stems[VOCALS_INDEX], MODELS["cori"], choir_file,
            lambda p, l: prog(
                0.73 + p * 0.22,
                "Passata cori (sperimentale) sulla voce · " + l),
            job.cancel.is_set)
        lead = stems[VOCALS_INDEX] - cori * MODELS["cori"]["compensate"]
        if fallback:
            job.fallback = fallback + f"; cori su {choir_backend}"
    if job.cancel.is_set():
        raise InterruptedError("Separazione annullata")
    prog(0.97, "Scrivo batteria, basso, altro, voce, chitarra, "
               "pianoforte e base…")
    scale, gain_db, _peak = instruments_gain(stems, lead, cori)
    job.gain_db = round(gain_db, 2)
    if scale != 1.0:
        stems *= scale
        if lead is not None:
            lead *= scale
            cori *= scale
    log(f"Job {job.id[:8]} strumenti: provider reale {provider}, "
        f"guadagno comune {gain_db:.2f} dB (rapporti invariati)"
        + (f", fallback: {job.fallback}" if job.fallback else ""))
    results = []
    for idx, (_src, name) in enumerate(INSTRUMENT_STEMS):
        write_wav_pcm16(job.dir / f"{name}.wav", stems[idx])
        results.append(name)
    # Base = somma dei 5 stem non-voce (stesso guadagno comune).
    base = stems[0].copy()
    for idx in (1, 2, 4, 5):
        base += stems[idx]
    write_wav_pcm16(job.dir / "base.wav", base)
    results.append("base")
    del base, stems
    # Voce di compatibilita' = stem vocals (identica a voce_strumenti).
    shutil.copyfile(job.dir / "voce_strumenti.wav", job.dir / "voce.wav")
    results.append("voce")
    if lead is not None:
        write_wav_pcm16(job.dir / "voce_principale.wav", lead)
        write_wav_pcm16(job.dir / "cori.wav", cori)
        results += ["voce_principale", "cori"]
    job.results = results
    backend = (f"{provider_label(provider)} · HTDemucs 6s personale · "
               "graph opt off")
    if job.fallback:
        backend += f" · fallback dichiarato: {job.fallback}"
    return backend


def worker():
    while True:
        job = JOB_QUEUE.get()
        try:
            if job.cancel.is_set():
                job.state = "cancelled"
                job.label = "Annullato"
                continue
            job.state = "running"

            def prog(p, label):
                job.progress = p
                job.label = label

            if job.instruments:
                backend = run_instruments_job(job, prog)
            else:
                spec = MODELS[job.model_id]
                job.engine = "MDX-Net UVR" + (
                    " + cori KARA_2" if job.keep_choirs else "")
                job.graph_optimization = "enabled"
                model_file = ensure_model(
                    job.model_id, lambda p, l: prog(p * 0.1, l))
                prog(0.1, "Decodifica audio sul server…")
                mix = decode_audio(job.dir / job.filename)
                job.duration_ms = int(mix.shape[1] * 1000 / TARGET_SR)
                log(f"Job {job.id[:8]}: {job.duration_ms // 1000}s, "
                    f"modello {spec['label']}")
                if job.keep_choirs:
                    choir_file = ensure_model(
                        "cori", lambda p, l: prog(0.05 + p * 0.05, l))
                    base, voce, lead, cori, backend, gain_db = \
                        separate_keep_choirs(
                            mix, spec, model_file, choir_file,
                            lambda p, l: prog(0.1 + p * 0.88, l),
                            job.cancel.is_set)
                    job.gain_db = round(gain_db, 2)
                    log(f"Job {job.id[:8]} cori: guadagno comune "
                        f"{gain_db:.2f} dB (rapporti invariati)")
                    write_wav_pcm16(job.dir / "voce_principale.wav", lead)
                    write_wav_pcm16(job.dir / "cori.wav", cori)
                    job.results = ["base", "voce", "voce_principale", "cori"]
                else:
                    base, voce, backend = separate(
                        mix, spec, model_file,
                        lambda p, l: prog(0.1 + p * 0.88, l),
                        job.cancel.is_set)
                    job.results = ["base", "voce"]
                job.provider = backend.split(" ")[0] if backend else ""
                write_wav_pcm16(job.dir / "base.wav", base)
                write_wav_pcm16(job.dir / "voce.wav", voce)
            job.backend = backend
            # L'input non serve più: privacy e spazio.
            (job.dir / job.filename).unlink(missing_ok=True)
            job.progress = 1.0
            job.label = "Completato"
            job.state = "done"
            log(f"Job {job.id[:8]} completato ({backend}).")
        except InterruptedError:
            job.state = "cancelled"
            job.label = "Annullato"
            shutil.rmtree(job.dir, ignore_errors=True)
            log(f"Job {job.id[:8]} annullato.")
        except MemoryError:
            job.state = "error"
            job.error = _oom_message()
            job.label = "Errore"
            log(f"Job {job.id[:8]} errore: memoria insufficiente (OOM)")
        except Exception as e:
            job.state = "error"
            job.error = str(e) or "Errore sconosciuto sul server."
            job.label = "Errore"
            log(f"Job {job.id[:8]} errore: {e}")
        finally:
            JOB_QUEUE.task_done()


# -------------------------------------------------------------------- HTTP
class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "VoceLiberaServer/" + VERSION

    def log_message(self, fmt, *args):  # log pulito, niente token/URL sensibili
        log(f"{self.client_address[0]} {self.command} "
            f"{urllib.parse.urlparse(self.path).path}")

    def send_json(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        if self.close_connection:
            self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)

    def send_error_json(self, code, msg):
        # Un errore prima di leggere l'upload lascerebbe byte non letti
        # sulla connessione keep-alive: chiudila in modo pulito.
        self.close_connection = True
        self.send_json(code, {"error": msg})

    def authed(self):
        h = self.headers.get("Authorization", "")
        return h.startswith("Bearer ") and hmac.compare_digest(h[7:], TOKEN)

    def require_auth(self):
        if self.authed():
            return True
        self.send_error_json(401, "Token mancante o errato. Controlla il "
                                  "token impostato in VoceLibera.")
        return False

    def do_GET(self):
        cleanup_old_jobs()
        path = urllib.parse.urlparse(self.path).path
        if path == "/health":
            return self.send_json(200, {"ok": True, "app": "VoceLiberaServer",
                                        "version": VERSION})
        if path == "/capabilities":
            if not self.require_auth():
                return
            with JOBS_LOCK:
                queued = sum(1 for j in JOBS.values() if j.state == "queued")
                running = sum(1 for j in JOBS.values() if j.state == "running")
            # Strumenti: True solo se modello presente/verificato oppure
            # scaricabile on-demand dichiarato. Qui NON si scarica nulla:
            # il download parte solo con un job instruments esplicito.
            inst_status = instruments_model_status()
            inst_chain = instruments_provider_chain()
            models = {mid: {"label": m["label"],
                            "downloaded": model_ready(mid),
                            "sizeMb": m["size"] // 1_000_000}
                      for mid, m in MODELS.items()}
            models["htdemucs_6s"] = dict(inst_status)
            return self.send_json(200, {
                "version": VERSION,
                "onnxruntime": ORT_OK,
                "onnxruntimeError": ORT_ERROR,
                "providers": providers(),
                "ffmpeg": bool(find_ffmpeg()),
                "models": models,
                "queue": {"queued": queued, "running": running},
                "maxUploadMb": MAX_UPLOAD // 1_000_000,
                "keepChoirs": True,
                "instruments": instruments_available(),
                "instrumentsEngine": "HTDemucs 6s (personale, fp16weights)",
                "instrumentsModel": inst_status,
                "instrumentsProvider": inst_chain[0] if inst_chain else "",
                "instrumentsProviderLabel": provider_label(inst_chain[0])
                if inst_chain else "",
                "instrumentsProviders": inst_chain,
                "instrumentsFallbackProviders": inst_chain[1:],
                "instrumentsGraphOptimization": "disabled",
                "instrumentsStems": [name for _s, name in INSTRUMENT_STEMS],
                "instrumentsResults": list(INSTRUMENT_RESULTS),
            })
        m = re.fullmatch(r"/jobs/([0-9a-f-]+)", path)
        if m:
            if not self.require_auth():
                return
            job = JOBS.get(m.group(1))
            if not job:
                return self.send_error_json(404, "Job non trovato (scaduto o già scaricato).")
            return self.send_json(200, job.public())
        m = re.fullmatch(
            r"/jobs/([0-9a-f-]+)/result/(" + "|".join(RESULT_NAMES)
            + r")(?:\.wav)?", path)
        if m:
            if not self.require_auth():
                return
            job = JOBS.get(m.group(1))
            if not job or job.state != "done":
                return self.send_error_json(404, "Risultato non pronto o job scaduto.")
            f = job.dir / f"{m.group(2)}.wav"
            if not f.exists():
                return self.send_error_json(404, "File risultato mancante sul server.")
            data_len = f.stat().st_size
            self.send_response(200)
            self.send_header("Content-Type", "audio/wav")
            self.send_header("Content-Length", str(data_len))
            self.end_headers()
            with open(f, "rb") as fh:
                shutil.copyfileobj(fh, self.wfile, 256 * 1024)
            return
        return self.send_error_json(404, "Percorso non trovato.")

    def do_POST(self):
        cleanup_old_jobs()
        parsed = urllib.parse.urlparse(self.path)
        path, qs = parsed.path, urllib.parse.parse_qs(parsed.query)
        if path == "/jobs":
            if not self.require_auth():
                return
            if not ORT_OK:
                return self.send_error_json(
                    503, "Sul server manca onnxruntime: installa le dipendenze "
                         "(pip install -r requirements.txt). Dettaglio: " + ORT_ERROR)
            model_id = (qs.get("model") or ["rapido"])[0]
            keep_choirs = (qs.get("keepChoirs") or ["0"])[0] in ("1", "true")
            # Strumenti personale: campo instruments=1 (query, come
            # keepChoirs) oppure mode=instruments; accettati anche
            # model=htdemucs_6s/strumenti e header X-Instruments/X-Mode.
            mode = ((qs.get("mode") or [""])[0]
                    or self.headers.get("X-Mode", "")).strip().lower()
            instruments = (
                (qs.get("instruments") or qs.get("strumenti")
                 or [self.headers.get("X-Instruments", "0")])[0]
                in ("1", "true", "yes")
                or mode in ("instruments", "strumenti", "htdemucs",
                            "htdemucs_6s")
                or model_id in ("htdemucs_6s", "strumenti", "instruments"))
            if instruments:
                if model_id not in MODELS and model_id not in (
                        "htdemucs_6s", "strumenti", "instruments"):
                    return self.send_error_json(
                        400, f"Modello sconosciuto: {model_id}")
                if not instruments_available():
                    return self.send_error_json(
                        503, instruments_unavailable_reason())
                model_id = "htdemucs_6s"
            elif model_id not in MODELS or model_id == "cori":
                return self.send_error_json(400, f"Modello sconosciuto: {model_id}")
            length = int(self.headers.get("Content-Length") or 0)
            if length <= 0:
                return self.send_error_json(400, "Upload vuoto.")
            if length > MAX_UPLOAD:
                return self.send_error_json(
                    413, f"File troppo grande: massimo {MAX_UPLOAD // 1_000_000} MB.")
            raw_name = self.headers.get("X-Filename", "canzone.audio")
            ext = re.sub(r"[^A-Za-z0-9.]", "", Path(raw_name).suffix)[:10] or ".audio"
            job = Job(uuid.uuid4().hex, model_id,
                      (qs.get("title") or ["Canzone"])[0][:120],
                      "input" + ext, keep_choirs, instruments)
            job.dir.mkdir(parents=True, exist_ok=True)
            remaining = length
            with open(job.dir / job.filename, "wb") as out:
                while remaining > 0:
                    buf = self.rfile.read(min(256 * 1024, remaining))
                    if not buf:
                        break
                    out.write(buf)
                    remaining -= len(buf)
            if remaining > 0:
                shutil.rmtree(job.dir, ignore_errors=True)
                return self.send_error_json(400, "Upload interrotto: riprova.")
            with JOBS_LOCK:
                JOBS[job.id] = job
            JOB_QUEUE.put(job)
            log(f"Job {job.id[:8]} in coda: {job.title} "
                f"({length // 1_000_000} MB)"
                + (" · Strumenti personale" if instruments else "")
                + (" · Mantieni i cori" if keep_choirs else ""))
            return self.send_json(202, job.public())
        m = re.fullmatch(r"/jobs/([0-9a-f-]+)/cancel", path)
        if m:
            if not self.require_auth():
                return
            job = JOBS.get(m.group(1))
            if not job:
                return self.send_error_json(404, "Job non trovato.")
            job.cancel.set()
            if job.state == "queued":
                job.state = "cancelled"
                job.label = "Annullato"
            return self.send_json(200, job.public())
        return self.send_error_json(404, "Percorso non trovato.")

    def do_DELETE(self):
        path = urllib.parse.urlparse(self.path).path
        m = re.fullmatch(r"/jobs/([0-9a-f-]+)", path)
        if not m:
            return self.send_error_json(404, "Percorso non trovato.")
        if not self.require_auth():
            return
        with JOBS_LOCK:
            job = JOBS.pop(m.group(1), None)
        if job:
            job.cancel.set()
            shutil.rmtree(job.dir, ignore_errors=True)
            log(f"Job {job.id[:8]} cancellato dal client.")
        return self.send_json(200, {"ok": True})


def main():
    global TOKEN
    ap = argparse.ArgumentParser(description="VoceLibera Server (motore remoto opzionale)")
    ap.add_argument("--host", default=os.environ.get("HOST", "0.0.0.0"))
    ap.add_argument("--port", type=int,
                    default=int(os.environ.get("PORT", "8765")))
    ap.add_argument("--token", default=os.environ.get("VOCELIBERA_TOKEN", ""))
    args = ap.parse_args()
    TOKEN = args.token or secrets.token_urlsafe(18)
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    threading.Thread(target=worker, daemon=True, name="worker").start()
    srv = ThreadingHTTPServer((args.host, args.port), Handler)
    print("=" * 64)
    print(f"VoceLibera Server v{VERSION} in ascolto su {args.host}:{args.port}")
    print("Token: quello in Configurazione-Server-Suite.txt (non stampato nel log)")
    print(f"Dati e modelli in: {DATA_DIR}")
    print(f"onnxruntime: {'ok, provider ' + ', '.join(providers()) if ORT_OK else 'MANCANTE (' + ORT_ERROR + ')'}")
    print(f"ffmpeg: {'ok (tutti i formati)' if find_ffmpeg() else 'assente (solo WAV PCM)'}")
    _inst = instruments_model_status()
    print("Strumenti (personale): "
          + ("modello presente e verificato" if _inst["verified"]
             else "modello scaricabile on-demand al primo job strumenti"
             if _inst["downloadable"] else "non disponibile")
          + f" · provider {', '.join(instruments_provider_chain()) or 'nessuno'}"
          + " · graph opt off")
    print("HTTP in chiaro: solo rete locale fidata. Fuori casa HTTPS/VPN.")
    print("=" * 64, flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\nArresto.")


if __name__ == "__main__":
    main()
