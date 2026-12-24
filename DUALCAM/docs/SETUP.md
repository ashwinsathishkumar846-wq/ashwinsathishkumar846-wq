# Setup

## Install on both phones

Android 10 or newer. The same APK goes on both phones.

* **From the phone:** copy `app-debug.apk` to the phone, open it and allow installing from this source.
* **From a computer:** enable USB debugging and run `adb install -r app-debug.apk`.

## First use

1. **Once, with internet, best on both phones:** Settings, Voice models, download the language of your
   script (English: about 40 MB). It works offline afterwards. Any English model follows any English script.
2. **Primary phone:** put it on the tripod, open DUALCAM, choose *Primary camera* and allow camera and
   microphone. The pairing page opens.
3. **Secondary phone:** choose *Secondary controller* and scan the code.
4. Tap the script button on either phone, paste your text, then *Save and use*.
5. Press the red button on the secondary and start speaking.

The video is in the gallery of the primary phone, in the album DUALCAM (`Movies/DUALCAM`).

### Connecting

| Situation | What to do |
| --- | --- |
| Both phones on the same Wi-Fi | Scan the code, or use *Nearby* and type the 8-character code. |
| No Wi-Fi | On the primary: *Create hotspot*. The code then also contains the network. Confirm joining on the secondary. |
| The phone cannot create its own hotspot | *Use the system hotspot*, turn it on, connect the secondary to it in its Wi-Fi settings and return. The code updates by itself. |
| Scanning is not possible | *Address*: type address, port and code from the pairing page. |
| Phones do not find each other on a guest network | Such networks often separate devices. Use the hotspot. |

### Teleprompter

| Mode | Behaviour |
| --- | --- |
| Voice | Follows what you say. The phone that understands you listens: the secondary, or else the primary. |
| Auto | Scrolls at the chosen speed. |
| Manual | Moves only by hand. |

The line at the top always says what voice following is doing:

| Shown | Meaning |
| --- | --- |
| Listening. Read aloud | The microphone is on. Start with the bright words. |
| Following you | The text moves with you. The recognised words are shown next to it. |
| Looking for your place | Words are heard but do not match the script. Check the language, or tap the word you are at. |
| Primary phone / Second phone is listening | The other phone does it. |
| Voice is off / paused | Tap it to turn it on. |
| Voice does not work yet | The reason and a button are shown below it. |

In every mode you can drag the text or tap a word on either phone. Voice following continues from there.

## Build

Requirements: JDK 17 or newer, and the Android SDK with platform 37.2 and build tools 37.0.0.
Android Studio installs both when you open the `DUALCAM` folder.

```
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest    # needs a phone or emulator
```

On the command line, set `ANDROID_HOME` or create `local.properties` with `sdk.dir=/path/to/sdk`.

## Signed release

No signing key is included, because it identifies you as the publisher. Create one and keep a backup.
Android only accepts updates signed with the same key.

```
keytool -genkeypair -v -keystore dualcam.jks -alias dualcam -keyalg RSA -keysize 4096 -validity 10000
```

Put `dualcam.jks` in the `DUALCAM` folder and create `keystore.properties` next to it:

```
storeFile=dualcam.jks
storePassword=your password
keyAlias=dualcam
keyPassword=your password
```

Both files are ignored by git. Then run `./gradlew :app:assembleRelease`. The result is
`app/build/outputs/apk/release/app-release.apk`. A debug build must be uninstalled first, which also
removes its scripts.

## Test with the real speech recogniser

Two tests in `VoskFollowingTest` run only when a model and a recording are given. Unpack
[vosk-model-small-en-us-0.15](https://alphacephei.com/vosk/models) and create a WAV file (16 kHz, mono,
16 bit) in which the text of the test is read. The comment in the test describes the content.

```
export DUALCAM_VOSK_MODEL=/path/to/vosk-model-small-en-us-0.15
export DUALCAM_SPEECH_WAV=/path/to/reading.wav
export DUALCAM_ADLIB_AT=25.8     # second at which the speaker leaves the script
export DUALCAM_ADLIB_END=34.4    # second at which the speaker returns
./gradlew :core:test --tests '*VoskFollowingTest*'
```
