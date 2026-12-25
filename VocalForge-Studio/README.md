# VocalForge Studio

Turns English and Tamil scripts into narrated MP3 files on your own Windows PC. After the setup it needs no internet, no account and no graphics card from NVIDIA. Your scripts and recordings never leave the computer.

## Install and start

1. Extract the ZIP file to a normal folder with a short path, for example `C:\VocalForge`. Do not run it from inside the ZIP.
2. Double-click **`SETUP.bat`**. It takes a few minutes and needs the internet once.
   If Windows shows "Windows protected your PC", choose *More info*, then *Run anyway*. The files are not signed.
3. Double-click **`START_VOCALFORGE.bat`**. The app opens in your browser, normally at http://127.0.0.1:8765.
4. To end the app, double-click **`STOP_VOCALFORGE.bat`**. Closing the browser tab does not stop it.

| Command | What it does |
|---|---|
| `SETUP.bat` | Installs everything, or repairs an existing installation. Recordings are kept. |
| `SETUP.bat /minimal` | Installs only the main voice model, Kokoro. Others can be added on the Models page. |
| `SETUP.bat /openvino` | Also installs Intel OpenVINO and tests whether it is faster on this PC. See *Speed*. |
| `BENCHMARK.bat` | Measures this PC and writes `benchmarks\benchmark_report.md`. |

**What you need:** 64-bit Windows 10 (1809) or 11, 4 GB of free disk space during setup (about 2 GB afterwards) and 8 GB of memory. The setup installs its own Python and FFmpeg inside this folder. It needs no administrator rights and changes nothing else in Windows. To remove VocalForge, stop it and delete the folder.

## Update from version 1.0 or 1.1

1. Double-click `STOP_VOCALFORGE.bat`.
2. Extract the new ZIP file over the existing folder and let Windows replace the files. Your recordings, settings and downloaded voices stay.
3. Double-click `START_VOCALFORGE.bat`. `SETUP.bat` is not needed: the Tamil voices are inside the ZIP file.
4. For Tamil, choose **Nila** or **Arun**. They are new in version 1.2 and sound much more natural than Meena and Kathir.

## Make a recording

1. Write or paste the script. Leave an empty line between paragraphs. `[pause 1.5s]` adds a longer break at that point.
2. Choose a voice. The round button plays a sample; the filters narrow the list by engine, accent and voice type.
3. *Preview first sentence* lets you check speed and voice quickly.
4. *Generate MP3* makes the recording. You can play it, download it, or open its folder.

Every recording is also saved in the `output` folder as MP3 and WAV, and is listed on the History page.

The default is MP3, 192 kbps, mono. The MP3 format allows more than 160 kbps only from 32 kHz upwards, so at 192 kbps and more the 24 kHz speech is stored at 48 kHz. This does not change the sound. At 128 kbps the original rate is kept.

## Voices

| Accent | Female | Male | Engine |
|---|---|---|---|
| American | Heart, Bella, Nicole, Aoede, Kore, Sarah, Alloy, Nova, Sky, Jessica, River | Fenrir, Michael, Puck, Echo, Eric, Liam, Onyx, Santa, Adam | Kokoro |
| British | Emma, Isabella, Alice, Lily | Fable, George, Lewis, Daniel | Kokoro |
| Australian | Matilda | Angus, Lachlan | MeloTTS (Matilda), Piper |
| New Zealand | Tessa | | Piper |
| Canadian | Claire | Owen | Piper |
| Irish | Niamh | Cian | Piper |
| Scottish | Isla | Fraser | Piper |
| Welsh | Carys | | Piper |
| Northern Irish | Orla | Declan | Piper |
| South African | Karen | Peter | Piper |
| Indian | Priya | Arjun | Piper |
| **Tamil**, modern | Nila (Modern), Meena (Modern) | Arun (Modern), Kathir (Modern) | Kokoro Tamil (Nila, Arun), Indic-TTS |
| **Tamil**, traditional | Nila (Thooya), Meena (Thooya) | Arun (Thooya), Kathir (Thooya) | Kokoro Tamil (Nila, Arun), Indic-TTS |

Accent and voice type come from the documentation of the models and of the VCTK corpus; each voice in the app links to its source. The names of the Piper, MeloTTS and Tamil voices are ours.

**Kokoro sounds best** and is the right choice for narration: start with Heart, Bella, Michael or Fenrir (American) and Emma or George (British). Piper is several times faster and has more accents, but sounds plainer. MeloTTS is there for the Australian female voice and can stumble over a word, so listen to the result.

How clearly the voices speak was checked with a speech recogniser and a 158-word script. It misheard about 1 % of the words for Kokoro's Heart, 3 % for Matilda, 4 to 11 % for Angus and 12 to 13 % for Lachlan. Part of the difference is the recogniser's trouble with accents, but for an Australian man choose Angus first.

### Tamil

**Choose Nila or Arun.** Their model learned from 50 hours of expressive Tamil speech, and questions sound like questions: in a test with four sentences, `?` kept the end of the sentence 3 to 5 semitones higher than a full stop. `!` changes very little. Meena and Kathir, the voices of version 1.1, are plainer and read every sentence as a statement.

| | Thooya (traditional) | Modern |
|---|---|---|
| Write | Tamil script | Tamil script, Tunglish, or both mixed |
| Example | அவர்கள் இன்று வருகிறார்கள். | Machan, office ku late ah ponen da! |
| Reading | Exactly as written, with formal numbers: இருபத்து ஐந்து | As people talk: இருவத்தி அஞ்சு. Written endings become spoken ones: வருகிறார்கள் → வர்றாங்க |

- **Tunglish** is turned into Tamil letters by meaning, whatever the spelling (*iruku, irukku, irukkuu*). English words stay English. Choose *Show in Tamil letters* to see and correct the result before you generate.
- It is not perfect. In 30 hastily typed comments from the internet (274 words), about one word in ten came out wrong, typing errors included. Ordinary, carefully typed sentences do better, but look at the Tamil letters before you publish.
- Some spellings have two meanings: *malai* can be மலை, மாலை or மழை. VocalForge then takes the usual word. Type மாலை in Tamil letters, or *maalai* and *mazhai*, to be exact.
- The melody follows the text, so write as you would talk: short sentences and a question now and then. A slightly higher speed, such as 1.1, also sounds more energetic.
- Both styles use the same speakers. The modern style changes the words and numbers. There is no switch for emotions such as happy or excited.
- English words get Tamil sounds.

A speech recogniser listened to the same test texts and misheard this share of the letters:

| Text | Nila | Arun | Meena | Kathir |
|---|---|---|---|---|
| Written Tamil (Thooya) | 1.0 % | 1.0 % | 3.5 % | 9.8 % |
| Tunglish (Modern) | 9.5 % | 7.4 % | 11.7 % | 14.2 % |

The Tunglish text is full of slang and English words, which the recogniser also finds harder. This measures clarity, not beauty: listen to the samples on the Voices page and choose what you like.

No engine here has a pitch or emotion control, so the app offers none. Piper and MeloTTS have a *Variation* control.

## Speed

`benchmarks/benchmark_report.md` in this download was measured on the computer used for development, **not on your laptop**. `benchmark_tamil.md` has the same for Tamil. To measure yours, plug in the charger, close other programs and run `BENCHMARK.bat`. It replaces the report. The same from a terminal:

```
.venv\Scripts\python.exe scripts\benchmark.py
```

The setup tests several thread counts and chooses the fastest. *Settings → Find the fastest setting* repeats this.

**Intel Arc graphics and OpenVINO.** `SETUP.bat /openvino` adds OpenVINO for the processor and for Intel graphics. The app then uses it only if it is clearly faster on your PC *and* its speech matches the reference. On the development computer OpenVINO was about 10 % faster on the processor and used more memory. It has not been tested on Intel Arc graphics. The setup leaves out OpenVINO's usage reporting. The NPU is not supported: these models take input of varying length, which the NPU does not run directly. DirectML is not offered either.

## Models and licences

The Models page downloads, checks, repairs and deletes models. Every download has a fixed SHA-256 checksum.

| Component | Licence | Commercial use |
|---|---|---|
| [Kokoro-82M](https://github.com/hexgrad/kokoro) | Apache 2.0 | Yes |
| [Piper](https://github.com/rhasspy/piper) voice from the [VCTK corpus](https://doi.org/10.7488/ds/2645) | CC BY 4.0 | Yes, if you credit "CSTR VCTK Corpus, University of Edinburgh" |
| [MeloTTS English](https://github.com/myshell-ai/MeloTTS) | MIT | Yes |
| [Kokoro-82M-Tamil](https://huggingface.co/ragunath-ravi/Kokoro-82M-Tamil) by ragunath-ravi, trained on [Rasa](https://huggingface.co/datasets/ai4bharat/Rasa) by AI4Bharat, IIT Madras (CC BY 4.0) (included) | Apache 2.0 | Yes |
| [Indic-TTS Tamil](https://github.com/AI4Bharat/Indic-TTS) by AI4Bharat, IIT Madras (included) | MIT | Yes |
| [IndicXlit](https://github.com/AI4Bharat/IndicXlit) by AI4Bharat (Tunglish and Tamil word frequencies, included) | MIT | Yes |
| [SymSpell](https://github.com/wolfgarbe/SymSpell) English word frequencies (included) | MIT | Yes |
| [Misaki](https://github.com/hexgrad/misaki) (pronunciation, included in a shortened form) | Apache 2.0 | Yes |
| [eSpeak NG](https://github.com/espeak-ng/espeak-ng) (pronunciation, installed by the setup) | GPL 3.0 | Your recordings are not affected. The licence matters if you pass on the program itself. |
| [FFmpeg](https://ffmpeg.org) (installed by the setup) | GPL | As above |

This is a summary, not legal advice. The licences apply to the software and voices; you remain responsible for what you publish.

Tested but not included: **Supertonic 3** (fast and clear, but its accents are undocumented, its model licence, OpenRAIL-M, restricts some uses, and its repository is archived) and **KittenTTS** (undocumented accents; the terms of its models are separate from those of its code).

## Privacy

The app listens only on 127.0.0.1, so other devices cannot reach it, and it refuses requests that other websites send. The page loads nothing from the internet. The only connections are the downloads you start: the setup and the Models page, both from GitHub and the Python package index. There is no voice cloning.

## If something goes wrong

| Problem | What to do |
|---|---|
| Setup stops with a download error | Check the connection and run `SETUP.bat` again. Finished model downloads are kept and interrupted ones continue. |
| "The folder path is too long" | Move the folder to `C:\VocalForge`. |
| The app does not start | Read the message in the window. The full log is `data\server.log`. Running `SETUP.bat` again repairs most problems. |
| You moved the folder | Run `SETUP.bat` once more. |
| "FFmpeg was not found" | A virus scanner may have removed it. Run `SETUP.bat` again. WAV works without FFmpeg. |
| A model is marked as damaged | Choose *Repair* on the Models page. For the Tamil models, extract the ZIP file over the folder again. |
| Generation is slow | Plug in the charger, set the Windows power mode to *Best performance*, and use *Find the fastest setting*. |
| A word is pronounced wrongly | Spell it as it sounds, for example "Shivawn" for "Siobhan". For Tamil voices, write the word in Tamil letters. |

## Limitations

- English and Tamil only. A Tamil voice reads English words with Tamil sounds; an English voice cannot read Tamil.
- Very long scripts work, but cannot be edited sentence by sentence: a change means generating again.
- The speech does not know what it says. Names, unusual abbreviations and ambiguous numbers can be read wrongly, so listen before you publish.

## For developers

```
backend/app/engines     Kokoro, Piper, MeloTTS, Kokoro Tamil and Indic-TTS, and the ONNX Runtime / OpenVINO layer
backend/app/text        numbers, abbreviations, sentence splitting, Tamil and Tunglish
backend/app/audio       joining, loudness, FFmpeg
backend/app/services    jobs, model downloads, engine loading, speed test
backend/app/api         HTTP API; its description is at /api/docs (that page needs the internet)
backend/tests           automatic tests
frontend                Next.js source; frontend/out is the finished build
scripts                 setup, start, stop, benchmark, voice evaluation, acceptance test
```

The interface is delivered as finished files by the Python server, so users need no Node.js and only one program runs. To change it: `cd frontend`, `npm install`, `npm run build`. Tests: install `backend/requirements-dev.txt`, then `python -m pytest backend/tests`. `frontend/e2e/ui_test.js` drives the running app in a browser with Playwright.
