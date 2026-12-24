# Architecture

```
PRIMARY (tripod)                                         SECONDARY (in the hand)
CameraX Preview ─────► PreviewView
CameraX VideoCapture ► Recorder ► Movies/DUALCAM
CameraX ImageAnalysis ► MonitorPublisher ═══ WebRTC video ═══► MonitorViewer ► screen
PrimarySession (HostServer)  ◄══ encrypted WebSocket ══► SecondarySession (ControllerClient)
SharedPrompter                                           SharedPrompter ◄ ScriptTracker ◄ Vosk ◄ microphone
```

## Modules

| Module | Contents |
| --- | --- |
| `:core` | Plain Kotlin, no Android. Text processing, script tracking, protocol, pairing, encryption, host server and controller client, format and frame calculations. Runs in ordinary JVM tests with real sockets. |
| `:app` | Android. Camera, recorder, WebRTC, speech recogniser, storage, network discovery, foreground service, Compose UI. |

Inside `:app`:

| Package | Responsibility |
| --- | --- |
| `camera` | `CameraController`, the only class that opens the recording camera. `RecordingVerifier` reads the finished file. |
| `rtc` | One-way video from primary to secondary. |
| `net` | Local addresses, routing, NSD, hotspot. |
| `speech` | Voice models and the Vosk engine behind `SpeechRecognitionEngine`. |
| `primary` | `PrimarySession` and the foreground service that keeps it alive. |
| `secondary` | `SecondarySession`. |
| `data` | Room (scripts, sessions), DataStore (settings), the reconnect ticket. |
| `ui` | Compose screens and view models. `CaptureConsole` is shared by both roles. |

Sessions are Hilt singletons with their own lifetime. Screens only observe their `StateFlow`s, so
rotating or leaving a screen changes nothing in the camera, the recording or the connection.

## Who decides what

| State | Owner |
| --- | --- |
| Camera, recording, camera settings | Primary. The secondary sends requests and shows what the primary reports back. |
| Teleprompter mode, running, speed | Primary, changed by commands from either phone. |
| Position while in voice mode | The phone that listens: normally the secondary, otherwise the primary. |
| Position while in automatic mode | Primary, which runs the clock. |
| Position set by hand | Whoever touched the text last. |
| Text size, opacity, place | Each phone for itself. |

Every position is a `PromptCursor` with script id, script version, word and sentence index, an
epoch, a sequence number, the source and the device. These fields define a total order, so both
phones pick the same winner even when updates cross on the network. A manual move starts a new epoch
and blocks voice and automatic updates for 1.2 seconds.

A script is sent once, followed only by positions. Each phone animates towards the newest position.

## Camera pipeline

One `ProcessCameraProvider` binding holds Preview, VideoCapture and ImageAnalysis. The camera is
never opened twice.

* The recorder encodes the original camera frames in hardware. The WebRTC stream is separate.
* ImageAnalysis delivers smaller YUV frames on a background thread. They are cropped and copied into
  WebRTC buffers there. When a frame is late it is dropped, so the monitor never holds up the camera.
* `CameraController` offers only combinations of resolution and frame rate that the camera reports as
  supported together with the monitor stream.
* The monitor is reduced while recording demanding formats and when the phone gets hot.
* After a recording, `RecordingVerifier` opens the file and reads the real size, frame rate and sound
  track. Differences from the request are shown on both phones.
* The teleprompter is a Compose layer above the preview. It is not an input of any use case, so it
  cannot appear in the video.

## Connection

1. The primary listens on port 47820 (or a free port if it is taken), only while a session is open,
   and accepts only local addresses. It announces itself through NSD as `_dualcam._tcp`.
2. The QR code holds session id, addresses, port, a 128-bit single-use token, protocol version and,
   for an app hotspot, its name and password. The typed code has 8 characters.
3. Handshake: both sides exchange fresh ECDH P-256 keys and nonces, then prove knowledge of the code
   with an HMAC over the whole exchange. The code itself is never transmitted.
4. All later messages are encrypted with AES-256-GCM, with separate keys and strict counters for each
   direction. Changed, repeated or reordered messages close the connection.
5. The secondary receives a reconnect ticket. It is valid for 12 hours, only while the session on the
   primary exists, and ends when either phone disconnects on purpose.

Five wrong attempts lock pairing for 30 seconds and create a new code. A code works once. Only one
secondary can be connected.

Commands carry a unique id. The primary validates the values, runs each id at most once, and answers
with the result and the actual state. The buttons on the secondary follow this state, not the tap.

Both sides ping every 2 seconds and give up after 7 seconds of silence. The secondary then retries
with growing pauses, looks the primary up again by session id if its address changed, and receives
the complete state. The primary keeps recording throughout.

WebRTC signalling runs inside the encrypted channel. There are no STUN or TURN servers. The media
itself is protected by DTLS-SRTP, whose fingerprints travel through the encrypted channel.

## Voice following

`microphone ► SilenceGate ► Vosk ► ScriptTracker ► PromptCursor`

Both roles use the same `VoiceFollower`. The secondary listens while its controller screen is open. It
tells the primary with `VOICE_LISTENING` whether it listens and whether it still understands the
script. The primary listens itself when no secondary is connected, when the secondary has no voice model
or microphone permission, or when the secondary has not matched anything for 8 seconds, for example
because the speaker stands at the tripod. The primary records and listens at the same time. Both use the
audio source `CAMCORDER`, so that Android can feed them from one input.

A script is followed with the model of its exact language variant, or else with any installed model of
the same language: English (US) text works with the English (India) model.

Vosk runs offline. The script is given to it as a grammar, together with an "unknown" word, which
makes recognition of the script far more reliable. This can be turned off in the settings.

`ScriptTracker` aligns the last spoken words with the script:

* Words are normalised (case, accents, punctuation, numbers, contractions) and compared by similarity.
* A sequence alignment tolerates wrong, missing, extra and repeated words.
* Near the current position little evidence is enough. A jump needs several well-matching new words,
  and more of them the further away it is or the more often the same phrase occurs in the script.
* Without convincing evidence the position stays where it is.

## Privacy

Session tokens, scripts and recognised speech are never logged. `toString()` of classes that hold
secrets is overridden, WebRTC logging is off, and app data is excluded from backups. The internet is
used only when the user downloads a voice model, whose checksum is verified.
