# Test report

State of version 1.0.0. "Passed" is only written where the test was run. No test in this report was
done on physical phones.

## Automated tests on the development computer

`./gradlew :core:test :app:testDebugUnitTest`

| Suite | Tests | Covers | Result |
| --- | --- | --- | --- |
| TextTest | 10 | Normalisation, tokens, numbers, contractions, similarity, other scripts | @TextTest@ |
| ScriptTrackerTest | 16 | Cursor tracking, wrong, skipped and repeated words, duplicate sentences, ad-libs, pauses, going back, long scripts | @ScriptTrackerTest@ |
| SharedPrompterTest | 10 | Position ownership between the phones, manual hold, automatic scrolling | @SharedPrompterTest@ |
| ProtocolTest | 18 | Message serialisation, validation of every command, duplicates, acknowledgements, session state, encryption, replay | @ProtocolTest@ |
| LinkIntegrationTest | 16 | Two real endpoints over real sockets: QR and code pairing, wrong and used codes, remote recording, script sync, WebRTC signalling order, connection loss, changed address, restart, takeover | @LinkIntegrationTest@ |
| CameraMathTest | 4 | Focus coordinates, formats, plane copies | @CameraMathTest@ |
| VoskFollowingTest | 2 | Real offline recogniser with a 53 second recording | @VoskFollowingTest@ |
| StorageTest | 8 | Scripts, sessions, settings and reconnect ticket after a restart, unsafe model archives, recording check | @StorageTest@ |
| ScreensTest | 13 | Real screens: every control sends the right command, the record button waits for confirmation, dragging the text | @ScreensTest@ |

The camera and recorder in LinkIntegrationTest are test doubles, because a computer has none. The
app itself contains no simulated camera, picture or recognition.

Voice following in numbers:

* With the real recogniser and synthetic speech, containing an ad-lib, a pause and two skipped
  sentences, the text caught up 1.1 seconds after the skip and finished on the last word. Synthetic
  speech is clearer than a person in a real room.
* With simulated recognition errors in 10, 20 and 30 % of the words, the position was more than six
  words off in 0.00, 0.05 and 0.95 % of the updates. No wrong jump occurred in 10 200 updates.

## Tests on the Android emulator

`./gradlew :app:connectedDebugAndroidTest`, Android 11, x86_64, software rendering, emulated camera.

@EMULATOR@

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
| 9 | Script and position the same on both phones | Not executed |
| 10 | Manual correction while voice following runs | Not executed |
| 11 | Wi-Fi lost and restored | Not executed |
| 12 | Second phone switched off during a recording | Not executed |
| 13 | Reconnection after each of these | Not executed |
| 14 | Recording for an hour: file, heat, battery, storage | Not executed |

Also open: scanning the code with a real camera, 24 and 60 fps on real sensors, focus and exposure on
different makers' phones, hardware H.264 while recording, Bluetooth headsets.

### Suggested order

1. Install on both phones. Download the voice model on the secondary.
2. Pair on the same Wi-Fi. Check picture, zoom, focus, exposure, light, camera switch.
3. Paste a script. Check that both phones show it, drag it on each phone.
4. Record two minutes from the secondary while speaking. Skip a sentence, repeat one, pause.
5. Stop from the secondary. Open the video on the primary: album DUALCAM, sound, size, no text in it.
6. Record again. Turn Wi-Fi off on the secondary for 20 seconds, then on. The recording must go on and
   the controls must return.
7. Repeat step 2 with *Create hotspot* and with the system hotspot.
8. Repeat step 4 in 4K and for an hour.
