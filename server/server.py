#!/usr/bin/env python3
"""VoceLibera Server — motore remoto opzionale di separazione voce/base.

Codice originale, solo libreria standard Python + onnxruntime (+numpy,
sua dipendenza). Stessa pipeline MDX-Net dell'app Android: STFT -> rete
ONNX UVR -> iSTFT a blocchi con margine di contesto; il modello prevede
la BASE, la voce e' mix - base*compensate. Normalizzazione comune a
-1 dBFS, export WAV PCM16 stereo 44.1 kHz identico a quello locale.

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
import urllib.parse
import urllib.request
import uuid
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

VERSION = "1.1.0"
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


def providers():
    if not ORT_OK:
        return []
    avail = ort.get_available_providers()
    pref = ["CUDAExecutionProvider", "CoreMLExecutionProvider",
            "DmlExecutionProvider", "CPUExecutionProvider"]
    return [p for p in pref if p in avail] or avail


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
    ffmpeg = shutil.which("ffmpeg")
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


# -------------------------------------------------------------------- jobs
class Job:
    def __init__(self, job_id, model_id, title, filename, keep_choirs=False):
        self.id = job_id
        self.model_id = model_id
        self.keep_choirs = keep_choirs
        self.title = title
        self.filename = filename
        self.dir = DATA_DIR / "jobs" / job_id
        self.state = "queued"  # queued|running|done|error|cancelled
        self.progress = 0.0
        self.label = "In coda…"
        self.error = ""
        self.backend = ""
        self.duration_ms = 0
        self.created = time.time()
        self.cancel = threading.Event()

    def public(self):
        return {"id": self.id, "state": self.state,
                "progress": round(self.progress, 4), "label": self.label,
                "error": self.error, "model": self.model_id,
                "backend": self.backend, "durationMs": self.duration_ms,
                "keepChoirs": self.keep_choirs}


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


def worker():
    while True:
        job = JOB_QUEUE.get()
        try:
            if job.cancel.is_set():
                job.state = "cancelled"
                job.label = "Annullato"
                continue
            job.state = "running"
            spec = MODELS[job.model_id]

            def prog(p, label):
                job.progress = p
                job.label = label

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
                log(f"Job {job.id[:8]} cori: guadagno comune "
                    f"{gain_db:.2f} dB (rapporti invariati)")
                write_wav_pcm16(job.dir / "voce_principale.wav", lead)
                write_wav_pcm16(job.dir / "cori.wav", cori)
            else:
                base, voce, backend = separate(
                    mix, spec, model_file,
                    lambda p, l: prog(0.1 + p * 0.88, l),
                    job.cancel.is_set)
            job.backend = backend
            write_wav_pcm16(job.dir / "base.wav", base)
            write_wav_pcm16(job.dir / "voce.wav", voce)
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
        self.end_headers()
        self.wfile.write(body)

    def send_error_json(self, code, msg):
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
            return self.send_json(200, {
                "version": VERSION,
                "onnxruntime": ORT_OK,
                "onnxruntimeError": ORT_ERROR,
                "providers": providers(),
                "ffmpeg": bool(shutil.which("ffmpeg")),
                "models": {mid: {"label": m["label"],
                                 "downloaded": model_ready(mid),
                                 "sizeMb": m["size"] // 1_000_000}
                           for mid, m in MODELS.items()},
                "queue": {"queued": queued, "running": running},
                "maxUploadMb": MAX_UPLOAD // 1_000_000,
                "keepChoirs": True,
            })
        m = re.fullmatch(r"/jobs/([0-9a-f-]+)", path)
        if m:
            if not self.require_auth():
                return
            job = JOBS.get(m.group(1))
            if not job:
                return self.send_error_json(404, "Job non trovato (scaduto o già scaricato).")
            return self.send_json(200, job.public())
        m = re.fullmatch(r"/jobs/([0-9a-f-]+)/result/(base|voce|voce_principale|cori)\.wav", path)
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
            if model_id not in MODELS or model_id == "cori":
                return self.send_error_json(400, f"Modello sconosciuto: {model_id}")
            keep_choirs = (qs.get("keepChoirs") or ["0"])[0] in ("1", "true")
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
                      "input" + ext, keep_choirs)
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
            log(f"Job {job.id[:8]} in coda: {job.title} ({length // 1_000_000} MB)")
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
    print(f"Token da inserire in VoceLibera: {TOKEN}")
    print(f"Dati e modelli in: {DATA_DIR}")
    print(f"onnxruntime: {'ok, provider ' + ', '.join(providers()) if ORT_OK else 'MANCANTE (' + ORT_ERROR + ')'}")
    print(f"ffmpeg: {'ok (tutti i formati)' if shutil.which('ffmpeg') else 'assente (solo WAV PCM)'}")
    print("HTTP in chiaro: solo rete locale fidata. Fuori casa HTTPS/VPN.")
    print("=" * 64, flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\nArresto.")


if __name__ == "__main__":
    main()
