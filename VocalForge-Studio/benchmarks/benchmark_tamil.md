# VocalForge benchmark

Measured on 2026-12-25 04:57 by `python scripts/benchmark.py`. **These numbers belong to the computer below and to no other.**

## Computer

| | |
|---|---|
| Computer | not reported by the system |
| Processor | Intel(R) Xeon(R) Processor @ 2.80GHz, 4 cores, 4 threads |
| Memory | 15.7 GB, 15.0 GB free at the start |
| System | Linux 6.18.44-fc-v5705 |
| Power | no battery |
| Execution provider | ONNX Runtime (CPU) |
| Threads | 4 |
| Python | 3.12.3 |
| ONNX Runtime | 1.32.0 |
| FFmpeg | ffmpeg version n9.0.2-17-g2a571b6068-20260930 |
| Models | Indic-TTS Tamil v1 (ONNX) |

## Target: 150 to 180 words with finished MP3 in under 5 minutes

- Indic-TTS Tamil: 139 words took **32.2 s** from a cold start, 28.0 s with the model in memory. Target **reached** on this computer.

## Cold start

First generation of a new process. The total includes loading the model.

| Engine | Voice | Script words | Model load | Generation | MP3 export | Total | RTF | Peak RAM | Audio |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Indic-TTS Tamil | Meena (Thooya) (Tamil, traditional) | 30 | 0.47 s | 6.15 s | 0.26 s | 6.90 s | 0.306 | 771 MB | 20.1 s |
| Indic-TTS Tamil | Meena (Thooya) (Tamil, traditional) | 139 | 0.45 s | 30.62 s | 1.06 s | 32.15 s | 0.309 | 817 MB | 99.1 s |

## Warm

The model is already in memory, as for every further script in the app.

| Engine | Voice | Script words | Model load | Generation | MP3 export | Total | RTF | Peak RAM | Audio |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Indic-TTS Tamil | Meena (Thooya) (Tamil, traditional) | 30 | 0.00 s | 5.86 s | 0.24 s | 6.10 s | 0.292 | 771 MB | 20.1 s |
| Indic-TTS Tamil | Meena (Thooya) (Tamil, traditional) | 139 | 0.00 s | 26.82 s | 1.13 s | 27.96 s | 0.271 | 817 MB | 99.1 s |

RTF (real-time factor) is generation time divided by audio length; 0.30 means 18 seconds of work for one minute of speech. MP3 export includes the loudness measurement, the WAV file and the MP3 file (192 kbps mono). Peak RAM is that of the VocalForge process over both runs; FFmpeg needs up to 29 MB more for a moment during export.

## Limitations

- One cold and one warm run per case. Repeated runs differ by some percent.
- On a laptop, battery operation, the Windows power mode and heat change the speed considerably. Measure while plugged in.
- Speed says nothing about how natural a voice sounds.
