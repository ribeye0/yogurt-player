<p align="center">
  <img src="docs/yogurt-icon.png" alt="Yogurt app icon" width="96" height="96">
</p>

<h1 align="center">Yogurt</h1>

<p align="center">English · <a href="README.zh-TW.md">繁體中文</a> · <a href="README.zh-CN.md">简体中文</a></p>

Yogurt is an Android player for doujin audio. It keeps voice works out of your music library, reads VTT subtitles, and lets you tap a line to hear it again.

Sign in to DLsite Play to listen to samples, or download, unpack, and import a purchase in one tap. If a Japanese track comes without subtitles, Yogurt can transcribe it on your phone with Whisper (efwkjn/whisper-ja-760M or efwkjn/whisper-ja-51M). It can also translate the audio directly into Chinese (chickenrice0721/whisper-large-v2-translate-zh-v0.2-st). But you probably won't need that...

**[Download for Android](https://github.com/ribeye0/yogurt-player/releases)** · Android 10 or later with 64-bit app support

<p align="center">
  <img src="docs/screenshots/01_en.webp" alt="Yogurt library" width="340">
</p>

<p align="center">
  <img src="docs/screenshots/p02_en.webp" alt="Full player" width="42%">
  <img src="docs/screenshots/p02a_en.webp" alt="Work details and audio folders" width="42%">
</p>

## Getting started

Download the APK under **Assets** on the release page and install it on your phone. In **Library → Import → From folder**, choose the folder containing your works. Yogurt looks for folders with RJ, BJ, or VJ numbers at any depth. Each one is a separate work, including all the discs and audio formats inside it. If an immediate subfolder contains no numbered work folders, Yogurt treats it as one local work. You can also select an RJ work folder directly. Downloads from DLsite Play keep running in the background and appear in your library when they're ready.

In **Library → Import → From archive**, choose a ZIP, RAR or self-extracting RAR file such as `RJ01130023.exe`. Yogurt reads the archive without running the EXE, extracts it to your DLsite download folder and adds the work to your library. For a split RAR archive, long-press the first file and select all parts of the same work together (e.g. `RJ123456.part1.exe`, `RJ123456.part2.rar` or `RJ123456.exe`, `RJ123456.r00`, `RJ123456.r01`). DLsite Play downloads the parts automatically. Password-protected archives are not supported.

**Scan folder example**

Select `dldr/` to import all three works separately, including `RJ01630712` inside `others/`.

```text
dldr/
├── RJ01166691/
│   └── MP3/
│       └── 01.mp3
├── RJ01729385/
│   └── 01.wav
└── others/
    └── RJ01630712/
        └── 01.mp3
```

When you first open the library or return to it from another app, Yogurt checks your scan folders for new works, including ones added under `dldr/others/`. You can also pull down in the library to check. If a work is still being copied when Yogurt finds it, subsequent checks pick up the remaining tracks. Pull down again if you finish copying it on a later day. Unchanged audio files are not reopened. If you add, rename, or remove tracks in an existing work, go to **Settings → Work folders → Rescan library** to update its track list.

When extracting a DLsite archive, keep the RJ folder if your extraction tool creates one from the archive name. Yogurt uses the number in the folder name to identify the work.

If a work comes with both `WAV/` and `MP3/` folders, open the one you want. Playback continues through the tracks in that folder. Expand the transcript to replay a line, or turn on **Remember track positions** and tap **Resume** next time. You can browse bonus artwork while listening and open bonus videos in another app.

## Using DLsite Play in Yogurt

You can listen to works online through DLsite Play right in Yogurt. Open a work you’ve bought and tap the download button at the top to download, unpack, and import it into your library in one go.

<p align="center">
  <img src="docs/screenshots/02_en.webp" alt="Listening online with DLsite Play" width="42%">
  <img src="docs/screenshots/03_en.webp" alt="Download button above a purchased work in DLsite Play" width="42%">
</p>

## Search and collections

For works with an RJ number, Yogurt gets the circle, voice actors, and genre tags from DLsite. Tap a name or tag to find other works that share it. This works for translators, too. Genre names update directly from DLsite and follow your app language. You can still search by their Japanese names offline.

Combine filters in the search box. This finds works featuring みもりあいの with the tag “Submissive Man” and excludes “ASMR”.

```text
$va:みもりあいの$ $tag:Submissive Man$ $-tag:ASMR$
```

You can also filter by circle with `$circle:circle name$` or by translator with `$translator:book387$`.

Tap the heart on a work to save it to your default collection. On the work's page, you can add it to several collections at once. Long-press a card to organize multiple works. The top-left menu lets you switch collections or revisit the last 100 works you played.

## Offline subtitles

Open **Offline subtitles** in the player to download a model from Hugging Face or ModelScope, or import a model file you already have. For Chinese subtitles, the translation model is all you need. It's intended for phones with a Snapdragon 8 Elite or faster.

<details open>
<summary>On-device benchmarks</summary>

On a OnePlus 13s with a Qualcomm Snapdragon 8 Elite processor running Android 15, each model processed the same eight 60-second MP3 clips once each, one clip per R18 audio work. Every run started with no saved subtitles or progress. Timing included audio decoding, FireRedVAD (2 CPU threads), model loading, Whisper inference (up to 6 CPU threads) and writing the VTT file. Model order rotated between clips.

| Task | Source model | Quantization | Model file size | Time per minute of audio | Speed |
| --- | --- | :---: | ---: | ---: | ---: |
| Japanese transcription | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 44.8 MiB | 3.65 s | 16.45× |
| Japanese transcription | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q6_K](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 62.2 MiB | 4.58 s | 13.11× |
| Japanese transcription | [efwkjn/whisper-ja-760M](https://huggingface.co/efwkjn/whisper-ja-760M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-760M-ggml) | 452 MiB | 33.88 s | 1.77× |
| Chinese translation | [chickenrice0721/whisper-large-v2-translate-zh-v0.2-st](https://huggingface.co/chickenrice0721/whisper-large-v2-translate-zh-v0.2-st) | [Q4_0](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml) | 848 MiB | 39.76 s | 1.51× |

Speed is total audio duration divided by total generation time. At 2×, one minute of audio takes 30 seconds. [Per-clip timings (CSV)](docs/benchmarks/oneplus-13s.csv)

</details>

Start in the middle of a long track and Yogurt works on the lines near your playback position first. For several tracks, open their folder, tap **Folder subtitles**, and select the ones you want. Yogurt skips tracks with complete subtitles in the selected language. You can pause a batch and resume it later.

Generated subtitles go in a `sub/` folder beside the audio, for example `sub/01.wav.ja.vtt` and `sub/01.wav.zh.vtt`. Copy the audio and its `sub/` folder to another phone, import the work, and you can switch between Japanese and Chinese there too.

<p align="center">
  <img src="docs/screenshots/p03_en.webp" alt="Chinese subtitles included with the work" width="42%">
  <img src="docs/screenshots/p04_en.webp" alt="Japanese subtitles transcribed with Whisper" width="42%"><br>
  <em>The left screenshot shows the Chinese subtitles included with the work. The right shows Japanese subtitles transcribed with Whisper.</em>
</p>

<details open>
<summary>Model sizes, sources, and manual downloads</summary>

| Use | Original model | Quantization | Download size | Hugging Face | ModelScope |
| --- | --- | :---: | ---: | :---: | :---: |
| Japanese transcription | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q6_K](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 62.2 MiB | [Download](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q6_k.bin) | [Download](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q6_k.bin) |
| Japanese transcription | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 44.8 MiB | [Download](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q4_0.bin) | [Download](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q4_0.bin) |
| Japanese transcription | [efwkjn/whisper-ja-760M](https://huggingface.co/efwkjn/whisper-ja-760M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-760M-ggml) | 452 MiB | [Download](https://huggingface.co/yzk9/whisper-ja-760M-ggml/resolve/main/whisper-ja-760M-q4_0.bin) | [Download](https://modelscope.cn/models/ribeye/whisper-ja-760M-ggml/resolve/master/whisper-ja-760M-q4_0.bin) |
| Japanese speech to Chinese text | [chickenrice0721/whisper-large-v2-translate-zh-v0.2-st](https://huggingface.co/chickenrice0721/whisper-large-v2-translate-zh-v0.2-st) | [Q4_0](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml) | 848 MiB | [Download](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/main/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) | [Download](https://modelscope.cn/models/ribeye/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/master/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) |

</details>

## Settings and updates

Yogurt supports English, Japanese, Traditional Chinese, and Simplified Chinese. On Android 13 or later, choose a language in **Settings → App language**. Set a sleep timer for bedtime listening, or turn on **Privacy mode** to hide work details on the lock screen, in notifications, and on Bluetooth devices.

Use **Settings → About → Check for updates** to download a new version. You can keep listening and tap **Install update** when you're ready.

Starting with v0.1.2, ARM64 phones and x86_64 devices use the same APK. On either architecture, v0.1.0 and v0.1.1 can update directly from Settings. For 32-bit-only systems, use [v0.1.1](https://github.com/ribeye0/yogurt-player/releases/tag/v0.1.1).

## Build from source

You'll need JDK 21, Android SDK Platform 37, NDK 27.2.12479018, and CMake 3.22.1. The first build downloads the dependencies.

```sh
./gradlew test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For distribution, `:app:assembleRelease` builds the GitHub APK with in-app updates. `:app:bundlePlay` builds the Google Play App Bundle with updates handled by the store.

FireRedVAD detects speech, and whisper.cpp runs transcription or translation on the phone. [Architecture](docs/architecture.md) · [Japanese model conversion script](tools/convert_whisper_ja_760m.py)

## License

Yogurt is an independent third-party player released under the MIT License. See the original model pages in the table above for each model's license. [MIT License](LICENSE) · [Third-party notices](app/src/main/assets/licenses/)
