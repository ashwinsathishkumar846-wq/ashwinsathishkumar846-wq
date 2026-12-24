# DUALCAM

Two Android phones, one camera crew. One phone stands on the tripod and records. The other one is in
your hand: it shows the live picture, controls the camera and listens to your voice, so that the
teleprompter on both phones follows what you say.

The same app runs on both phones. They talk to each other directly over Wi-Fi or a hotspot,
encrypted, without a server or an account.

| Primary camera | Secondary controller |
| --- | --- |
| Records with the phone's own camera in up to 4K, where the camera supports it | Live monitor over WebRTC |
| Saves to the gallery, album DUALCAM | Record, pause, stop, zoom, exposure, focus, light, camera, format |
| Shows the teleprompter above the preview, never in the video | Listens and follows your voice; the primary takes over when it cannot |
| Keeps recording when the other phone disappears | Reconnects by itself and restores everything |

## Start

1. Install the APK on both phones (Android 10 or newer).
2. Download a voice model once, best on both phones: Settings, Voice models.
3. Choose the roles, scan the code, paste a script, press record.

Details, hotspot use, building and signing: [docs/SETUP.md](docs/SETUP.md)

## Documents

* [Setup and build](docs/SETUP.md)
* [Architecture](docs/ARCHITECTURE.md)
* [Test report](docs/TEST_REPORT.md), including what still has to be tried on two real phones

## Technology

Kotlin, Jetpack Compose with Material 3, CameraX with Camera2 interop, WebRTC, WebSocket, Android NSD,
Vosk, Room, DataStore, Hilt, coroutines. Minimum Android 10 (API 29), target API 37.

## Limits

* Which resolutions and frame rates are offered depends on the camera, because it has to deliver the
  recording and the monitor stream at the same time. 4K at 60 fps is rare.
* Some phones do not let apps create a hotspot, or not while Wi-Fi is on. The system hotspot works then.
* Guest networks that separate devices block the connection.
* Voice following is as good as the recogniser. Noise, strong accents and languages with small models
  reduce it. Dragging the text always works.
* The voice models are made for one language each. A script that mixes languages follows less well.
* Pausing the primary's camera, for example by a phone call or another camera app, ends the recording.
  The part recorded so far is saved.
