# VoceLibera Server — CPU (per GPU vedi README: onnxruntime-gpu + runtime NVIDIA)
FROM python:3.12-slim
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY server.py .
ENV VOCELIBERA_DATA=/data PORT=8080
VOLUME ["/data"]
EXPOSE 8080
# Imposta VOCELIBERA_TOKEN con un segreto tuo (obbligatorio in cloud:
# senza, il server ne genera uno casuale a ogni avvio e lo stampa nei log).
CMD ["python", "server.py"]
