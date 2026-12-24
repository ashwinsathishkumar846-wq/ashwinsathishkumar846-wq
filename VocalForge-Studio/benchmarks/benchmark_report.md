# VocalForge benchmark

Measured on 2026-12-24 13:18 by `python scripts/benchmark.py`. **These numbers belong to the computer below and to no other.**

## Computer

| | |
|---|---|
| Computer | not reported by the system |
| Processor | Intel(R) Xeon(R) Processor @ 2.10GHz, 4 cores, 4 threads |
| Memory | 15.7 GB, 15.1 GB free at the start |
| System | Linux 6.18.44-fc-v5705 |
| Power | no battery |
| Execution provider | ONNX Runtime (CPU) |
| Threads | 4 |
| Python | 3.12.3 |
| ONNX Runtime | 1.32.0 |
| FFmpeg | ffmpeg version n9.0.2-17-g2a571b6068-20260930 |
| Models | Kokoro-82M 1.0 (ONNX, 32-bit); Piper VCTK medium (ONNX); MeloTTS English v2 (ONNX) |

## Target: 150 to 180 words with finished MP3 in under 5 minutes

- Kokoro: 181 words took **23.3 s** from a cold start, 19.5 s with the model in memory. Target **reached** on this computer.
- Piper VCTK: 181 words took **3.6 s** from a cold start, 3.1 s with the model in memory. Target **reached** on this computer.
- MeloTTS English: 181 words took **25.4 s** from a cold start, 21.1 s with the model in memory. Target **reached** on this computer.

## Cold start

First generation of a new process. The total includes loading the model.

| Engine | Voice | Script words | Model load | Generation | MP3 export | Total | RTF | Peak RAM | Audio |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Kokoro | Heart (American) | 31 | 2.64 s | 3.85 s | 0.16 s | 6.68 s | 0.378 | 984 MB | 10.2 s |
| Kokoro | Heart (American) | 158 | 2.88 s | 18.67 s | 0.68 s | 22.25 s | 0.359 | 1038 MB | 52.1 s |
| Kokoro | Heart (American) | 181 | 2.66 s | 20.07 s | 0.55 s | 23.30 s | 0.343 | 1043 MB | 58.6 s |
| Kokoro | Heart (American) | 476 | 2.77 s | 53.26 s | 1.50 s | 57.57 s | 0.340 | 1051 MB | 156.8 s |
| Piper VCTK | Angus (Australian) | 31 | 0.53 s | 0.40 s | 0.16 s | 1.11 s | 0.040 | 383 MB | 9.9 s |
| Piper VCTK | Angus (Australian) | 158 | 0.45 s | 2.19 s | 0.60 s | 3.26 s | 0.038 | 403 MB | 58.2 s |
| Piper VCTK | Angus (Australian) | 181 | 0.50 s | 2.39 s | 0.69 s | 3.60 s | 0.037 | 400 MB | 64.4 s |
| Piper VCTK | Angus (Australian) | 476 | 0.46 s | 6.48 s | 2.19 s | 9.17 s | 0.038 | 427 MB | 170.4 s |
| MeloTTS English | Matilda (Australian) | 31 | 2.31 s | 4.11 s | 0.20 s | 6.65 s | 0.390 | 499 MB | 10.5 s |
| MeloTTS English | Matilda (Australian) | 158 | 1.98 s | 19.83 s | 0.78 s | 22.64 s | 0.342 | 541 MB | 58.1 s |
| MeloTTS English | Matilda (Australian) | 181 | 2.04 s | 22.59 s | 0.71 s | 25.37 s | 0.347 | 541 MB | 65.1 s |
| MeloTTS English | Matilda (Australian) | 476 | 1.54 s | 56.56 s | 1.84 s | 59.97 s | 0.332 | 545 MB | 170.6 s |

## Warm

The model is already in memory, as for every further script in the app.

| Engine | Voice | Script words | Model load | Generation | MP3 export | Total | RTF | Peak RAM | Audio |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Kokoro | Heart (American) | 31 | 0.00 s | 3.51 s | 0.15 s | 3.66 s | 0.344 | 984 MB | 10.2 s |
| Kokoro | Heart (American) | 158 | 0.00 s | 18.58 s | 0.52 s | 19.10 s | 0.357 | 1038 MB | 52.1 s |
| Kokoro | Heart (American) | 181 | 0.00 s | 18.80 s | 0.68 s | 19.48 s | 0.321 | 1043 MB | 58.6 s |
| Kokoro | Heart (American) | 476 | 0.00 s | 54.28 s | 1.78 s | 56.07 s | 0.346 | 1051 MB | 156.8 s |
| Piper VCTK | Angus (Australian) | 31 | 0.00 s | 0.42 s | 0.15 s | 0.57 s | 0.041 | 383 MB | 10.3 s |
| Piper VCTK | Angus (Australian) | 158 | 0.00 s | 2.03 s | 0.71 s | 2.75 s | 0.035 | 403 MB | 58.3 s |
| Piper VCTK | Angus (Australian) | 181 | 0.00 s | 2.32 s | 0.74 s | 3.07 s | 0.037 | 400 MB | 63.5 s |
| Piper VCTK | Angus (Australian) | 476 | 0.00 s | 6.66 s | 2.01 s | 8.68 s | 0.039 | 427 MB | 171.1 s |
| MeloTTS English | Matilda (Australian) | 31 | 0.00 s | 3.97 s | 0.20 s | 4.18 s | 0.378 | 499 MB | 10.5 s |
| MeloTTS English | Matilda (Australian) | 158 | 0.00 s | 20.74 s | 0.73 s | 21.47 s | 0.357 | 541 MB | 58.1 s |
| MeloTTS English | Matilda (Australian) | 181 | 0.00 s | 20.38 s | 0.71 s | 21.09 s | 0.313 | 541 MB | 65.0 s |
| MeloTTS English | Matilda (Australian) | 476 | 0.00 s | 52.45 s | 2.15 s | 54.61 s | 0.308 | 545 MB | 170.6 s |

RTF (real-time factor) is generation time divided by audio length; 0.30 means 18 seconds of work for one minute of speech. MP3 export includes the loudness measurement, the WAV file and the MP3 file (192 kbps mono). Peak RAM is that of the VocalForge process over both runs; FFmpeg needs up to 41 MB more for a moment during export.

## Limitations

- One cold and one warm run per case. Repeated runs differ by some percent.
- On a laptop, battery operation, the Windows power mode and heat change the speed considerably. Measure while plugged in.
- Speed says nothing about how natural a voice sounds.
