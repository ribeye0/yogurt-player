# Yogurt

Yogurt 是給日語音聲、情境劇與 ASMR 用的 Android 播放器。把作品資料夾匯入手機，依聲優、社團或標籤找到想聽的作品，再沿著原本的目錄選一首播放。有字幕時可以跟著台本聽，點一句就能回聽原音。

遇到沒有字幕的作品，Yogurt 可以直接在手機上把日語音訊轉錄成日文，或翻譯成中文。從長音軌中途開始聽時，會先處理目前播放位置附近的台詞。模型安裝後，播放與字幕生成都可以離線使用。

支援 Android 10 以上。安裝方式請見[從原始碼建置](#從原始碼建置)。

## 使用說明

介面支援繁體中文、簡體中文、日文與英文，預設跟隨系統。Android 13 以上可在 Yogurt 的「設定 → 應用程式語言」單獨切換。

1. 在「作品庫」點「匯入」，選擇一部作品的資料夾。若要從 DLsite 取得已購作品，可在「DLsite Play」登入，開啟作品頁後點下載。
2. 開啟作品，進入想聽的資料夾並點選音檔。播放佇列只包含同一層的音軌，所以聽完 `WAV/` 裡的最後一首，不會接著重播 `MP3/` 裡的版本。開啟進度記憶後，下次點「接續播放」即可回到上次的目錄、音軌與時間點。
3. 在播放頁打開「離線字幕」，可切換作品附帶的字幕、日文轉錄、中文翻譯，或選「不顯示字幕」。選好模型後，點「產生日文字幕」或「產生中文字幕」，就能邊聽邊看已完成的段落。

## 作品庫與搜尋

有 RJ 號的作品會從 DLsite 補上作品資訊。點作品卡片上的社團、聲優或標籤，就能篩選作品庫；翻譯版的詳情頁會分開列出原作社團與譯者，點譯者姓名也能找到同一位譯者的其他作品。沒有 RJ 號的本機作品也能匯入播放。

DLsite 分類標籤會跟隨 Yogurt 的介面語言顯示。搜尋時也能輸入同一分類的日文、英文、繁體或簡體名稱。點作品卡片的官方標籤會依分類 ID 精確篩選（例如 `$genre:166$`），即使兩個分類同名也能分開；手動輸入 `$tag:短髮$` 則會找出所有同名標籤。新分類和更名會按語言快取 DLsite 回傳的名稱，離線時也可使用。內建對照資料來自 [DLDR 的分類表](https://github.com/ribeye0/dldr/blob/957e2aecc4ddf7408860fe5dcd4df5572ccbb952/resources/genres.json)。

搜尋欄可以混用關鍵字和多個條件，欄位前加上 `-` 即可排除。以下範例會找出みもりあいの參演、分類含「男性受」、且沒有「ASMR」標籤的作品。

```text
$va:みもりあいの$ $tag:男性受$ $-tag: ASMR$
```

同樣的寫法也適用於社團與譯者，例如 `$translator:book387$` 可以搭配 `$circle:社團名$` 縮小範圍。

## 離線字幕

首次生成字幕時，在播放頁的「離線字幕」或作品目錄的批量字幕面板選好模型，點「從 Hugging Face 下載並安裝」或「從 ModelScope 下載並安裝」。Yogurt 會核對檔案大小與 SHA-256，通過後即可用所選模型產生字幕。也可以匯入本機模型檔或手動貼上下載連結。播放作品原有的 WebVTT 或 SRT 字幕可直接使用。

| 用途 | 原始模型 | 大小 | Hugging Face | ModelScope 魔搭 |
| --- | --- | ---: | --- | --- |
| 日文轉錄 51M Q6_K（預設） | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | 62.2 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q6_k.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q6_k.bin) |
| 日文轉錄 760M Q4_0 | [efwkjn/whisper-ja-760M](https://huggingface.co/efwkjn/whisper-ja-760M) | 452 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-760M-ggml/resolve/main/whisper-ja-760M-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-760M-ggml/resolve/master/whisper-ja-760M-q4_0.bin) |
| 日文轉錄 51M Q4_0 | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | 44.8 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q4_0.bin) |
| 日語直接翻成中文 | [chickenrice0721/whisper-large-v2-translate-zh-v0.2-st](https://huggingface.co/chickenrice0721/whisper-large-v2-translate-zh-v0.2-st) | 848 MiB | [下載](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/main/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/master/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) |

日文轉錄預設使用 51M Q6_K，播放頁與本目錄批量字幕共用模型選擇。曾手動選過模型的使用者更新後會沿用原選擇。

Yogurt 用 FireRedVAD 找出有語音的區段，再用 whisper.cpp 在手機 CPU 上執行所選模型。中文模型直接從日語音訊產生譯文，單獨安裝它就能生成中文字幕。

**批量處理**　在作品目錄進入想處理的資料夾，點「本目錄批量字幕」，選語言後全選或勾選特定音檔。該語言已完成的音軌會顯示灰色勾選。處理時可從通知查看進度，暫停後可接續。

**帶到另一台手機**　生成的字幕會寫到音檔旁的 `sub/`，日文與中文各有一份 UTF-8 WebVTT。將音檔和整個 `sub/` 一起複製到新手機並匯入作品，就能在播放頁切換已生成的字幕。保留 VTT 內的 `NOTE` 區塊，也能接續未完成的段落。

```text
WAV/
├── 01.wav
└── sub/
    ├── 01.wav.ja.vtt
    └── 01.wav.zh.vtt
```

## 從原始碼建置

安裝 JDK 21 與 Android SDK Platform 35。原生字幕引擎使用 NDK 27.2.12479018 與 CMake 3.22.1，首次建置需要連網取得依賴。在專案根目錄執行以下指令。

```sh
./gradlew test assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

<details>
<summary>自行轉換日文量化模型</summary>

準備 Python、NumPy、OpenAI Whisper 的 `whisper/assets/mel_filters.npz`，以及本專案固定版本 whisper.cpp 的 `whisper-quantize`。日文模型使用裁剪過的詞表，專案附帶的轉換工具會依原模型的 `mapping.txt` 還原 token 位置。[版本清單](gradle/libs.versions.toml) · [模型轉換工具](tools/convert_whisper_ja_760m.py)

```sh
hf download efwkjn/whisper-ja-760M --revision c20dcc99c561d20f2fa20986bb82f3fbc1dde16c --local-dir whisper-ja-source
python tools/convert_whisper_ja_760m.py whisper-ja-source /path/to/mel_filters.npz whisper-ja-f16.bin
whisper-quantize whisper-ja-f16.bin whisper-ja-760M-q4_0.bin q4_0
```

轉換 51M 版時，改用 `efwkjn/whisper-ja-51M` 的 `5b78f64cae04aa14d2be83e8ef5acc64e084657d` 版本及獨立的來源目錄，若要產生 Yogurt 預設的 51M Q6_K，請從轉好的 F16 檔執行 `whisper-quantize whisper-ja-f16.bin whisper-ja-51M-q6_k.bin q6_k`。重新散布模型時請附上原模型授權與修改說明。[手機端驗證用的 SHA-256](app/src/main/java/cc/onsei/yogurt/translation/TranslationModel.kt)

</details>

Yogurt 採用 MIT 授權，是獨立開發的第三方播放器。DLsite Play 下載功能用於保存帳號已購且可下載的作品。[系統架構](docs/architecture.md) · [第三方元件授權](app/src/main/assets/licenses/)
