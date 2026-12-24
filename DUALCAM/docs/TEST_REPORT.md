# Test report

State of version 1.0.1. "Passed" is only written where the test was run. No test in this report was
done on physical phones by the developer.

Version 1.0.1 answers a report from real phones: script shown, English (India) model installed, but the
text did not move while recording. Cause: new scripts are marked English (US), and only the model of
exactly that variant was accepted. In addition, the primary phone never listened. Both are changed.

## Automated tests on the development computer

`./gradlew :core:test :app:testDebugUnitTest`

| Suite | Tests | Covers | Result |
| --- | --- | --- | --- |
| TextTest | 10 | Normalisation, tokens, numbers, contractions, similarity, other scripts | Passed |
| ScriptTrackerTest | 16 | Cursor tracking, wrong, skipped and repeated words, duplicate sentences, ad-libs, pauses, going back, long scripts | Passed |
| SharedPrompterTest | 10 | Position ownership between the phones, manual hold, automatic scrolling | Passed |
| ProtocolTest | 19 | Quiet speech, message serialisation, validation of every command, duplicates, acknowledgements, session state, encryption, replay | Passed |
| LinkIntegrationTest | 16 | Two real endpoints over real sockets: QR and code pairing, wrong and used codes, remote recording, script sync, WebRTC signalling order, connection loss, changed address, restart, takeover | Passed |
| CameraMathTest | 4 | Focus coordinates, formats, plane copies | Passed |
| VoskFollowingTest | 2 | Real offline recogniser with a 53 second recording | Passed |
| StorageTest | 8 | Scripts, sessions, settings and reconnect ticket after a restart, unsafe model archives, recording check | Passed |
| VoiceFollowerTest | 2 | English (US) script with the English (India) model, the primary listens until the secondary follows, pause and resume | Passed |
| ScreensTest | 15 | Real screens: the voice state and its reasons, every control sends the right command, the record button waits for confirmation, dragging the text | Passed |

The camera and recorder in LinkIntegrationTest are test doubles, because a computer has none. The
app itself contains no simulated camera, picture or recognition.

Voice following in numbers:

* With the real recogniser and synthetic speech, containing an ad-lib, a pause and two skipped
  sentences, the text caught up 1.1 seconds after the skip and finished on the last word. Synthetic
  speech is clearer than a person in a real room.
* With the English (India) model and the same American-sounding synthetic speech: with the script as a
  hint (the default) the text followed throughout, caught up 1.1 seconds after the skip and ended 3 words
  before the end. Without the hint it caught up only after 7.5 seconds. Keep "Use the script as a hint" on.
* With simulated recognition errors in 10, 20 and 30 % of the words, the position was more than six
  words off in 0.00, 0.05 and 0.95 % of the updates. No wrong jump occurred in 10 200 updates.

## Tests on the Android emulator

`./gradlew :app:connectedDebugAndroidTest`, Android 11, x86_64, software rendering, emulated camera.

The emulator had no hardware acceleration. It encoded less than one picture per second and Android's own
encoder often failed on it, so nothing here says anything about speed or picture quality on a phone.
Both roles ran in one app on one device.

| Test | Result |
| --- | --- |
| livePictureReachesTheSecondary | Passed on a build before the last recording fixes: 640 x 360 at 2 fps, after two failed attempts |
| recordOnPrimaryControlledBySecondary | Passed on 1.0.0, without sound: script and position on both sides, remote start, zoom and stop, playable file in Movies/DUALCAM. The emulator's encoder failed while stopping, and the file was saved by the recovery written for this case. A stop without that failure was not seen |
| pairsAgainAfterDisconnecting | Failed as a whole. A second pairing with a new QR key worked. The typed code timed out while the camera was running |
| TypedCodeTest | Passed: the typed code pairs on Android without the camera running. It took 15.6 s on this emulator |
| recordingSurvivesLosingTheController | Failed as a whole. The recording continued in every run after the screen was left and the controller was gone. Pairing again during the recording worked in one run and was too slow in others. The controller reconnected by itself after unplanned interruptions |
| VoiceOnPhoneTest, textFollowsOnTheController | Passed on 1.0.1: English (US) script, only the English (India) model installed, real recogniser inside the app, a 16 kHz recording in place of the microphone. The text went through words 1, 3, 4, 5 and so on to 18 of 21 |
| VoiceOnPhoneTest, textFollowsWhileRecording | No result: the emulator stopped responding in every attempt when camera, encoder and recogniser ran together. Listening on the primary while it records is therefore only covered by VoiceFollowerTest, not with a real camera and microphone |
| ScriptFlowTest | Passed on an earlier build: create, preview, save, rename, delete |

Not confirmed on the emulator: sound in the saved video. The files contain no sound track, because the
emulator delivered no usable sound in time.

Problems found by these tests and fixed: pairing too slow because long keys were stretched, connection
credentials in the system log, a first picture time limit that was too short, a late recorder start that looked like a running
recording, "Saving" that never ended when the encoder failed, a handshake limit that was too short for
busy phones.

## Not executed: tests that need two physical phones

| # | Test | Status |
| --- | --- | --- |
| 1 | Same Wi-Fi: discovery and pairing | Not executed |
| 2 | Hotspot of the app and of the system | Not executed |
| 3 | Live preview between two phones: delay, sharpness, heat | Not executed |
| 4 | Remote recording from the second phone | Not executed |
| 5 | Video and sound recorded in sync | Not executed |
| 6 | 1080p at 24, 30 and 60 fps | Not executed |
| 7 | 4K on phones that offer it | Not executed |
| 8 | Voice following with a person speaking, in each language used | Not executed |
| 8b | Sound in the video while the primary phone also listens | Not executed |
| 9 | Script and position the same on both phones | Not executed |
| 10 | Manual correction while voice following runs | Not executed |
| 11 | Wi-Fi lost and restored | Not executed |
| 12 | Second phone switched off during a recording | Not executed |
| 13 | Reconnection after each of these | Not executed |
| 14 | Recording for an hour: file, heat, battery, storage | Not executed |

Also open: scanning the code with a real camera, 24 and 60 fps on real sensors, focus and exposure on
different makers' phones, hardware H.264 while recording, Bluetooth headsets.

### Suggested order

1. Install on both phones. Download the voice model on both.
2. Pair on the same Wi-Fi. Check picture, zoom, focus, exposure, light, camera switch.
3. Paste a script. Check that both phones show it, drag it on each phone.
4. Record two minutes from the secondary while speaking. Skip a sentence, repeat one, pause.
5. Stop from the secondary. Open the video on the primary: album DUALCAM, sound, size, no text in it.
6. Record again. Turn Wi-Fi off on the secondary for 20 seconds, then on. The recording must go on and
   the controls must return.
7. Repeat step 2 with *Create hotspot* and with the system hotspot.
8. Repeat step 4 in 4K and for an hour.
