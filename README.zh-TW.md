<p align="center">
  <img src="docs/yogurt-icon.png" alt="Yogurt 啟動圖示" width="96" height="96">
</p>

<h1 align="center">Yogurt</h1>

<p align="center"><a href="README.md">English</a> · 繁體中文 · <a href="README.zh-CN.md">简体中文</a></p>

Yogurt 是專為同人音聲開發的 Android 播放器，讓你可以有個獨立的 App 把音聲作品和日常聽的音樂分開管理，並且不會遇到諸如 VTT 字幕無法支援、字幕跳轉功能不夠友好等問題。

此外，你還可以登入 DLsite 帳號，在 Yogurt 直接線上聽音聲，一鍵下載、解壓並導入已購買作品。遇到沒有字幕的日語音聲，也能在手機上離線的 whisper 模型轉錄成日文（efwkjn/whisper-ja-760M, 51M），或直接翻成中文（chickenrice0721/whisper-large-v2-translate-zh-v0.2-st）。

**[下載 Android 版](https://github.com/ribeye0/yogurt-player/releases)** · 支援 64 位元 App 的 Android 10 以上系統

<p align="center">
  <img src="docs/screenshots/01_cht.webp" alt="Yogurt 作品庫" width="340">
</p>

<p align="center">
  <img src="docs/screenshots/p02_ch.webp" alt="完整播放器" width="42%">
  <img src="docs/screenshots/p02a_cht.webp" alt="作品詳情與音軌目錄" width="42%">
</p>

## 安裝與播放

從 Releases 的 **Assets** 下載 APK，在手機上安裝。在「作品庫 → 匯入 → 從資料夾匯入」選擇存放多部作品的資料夾，Yogurt 會往下尋找含 RJ、BJ、VJ 編號的資料夾，每部作品裡的分碟和不同音檔格式都會放在一起。如果某個直屬子資料夾裡沒有作品編號，就把它當成一部本機作品。也可以直接選單部作品的 RJ 資料夾。若從 DLsite Play 下載，切到背景也會繼續，下載完成後就能在作品庫裡找到。

手上已有 ZIP、RAR 或 `RJ01130023.exe` 這類 RAR 自解壓縮檔，可以在作品庫點「匯入 → 從壓縮檔匯入」。Yogurt 會直接讀取壓縮資料，不會執行 EXE，解壓到設定的 DLsite 下載位置後就會加入作品庫。如果是分卷 RAR，長按第一卷，再選取同一部作品的所有分卷（例如 `RJ123456.part1.exe`、`RJ123456.part2.rar`，或 `RJ123456.exe`、`RJ123456.r00`、`RJ123456.r01`）。從 DLsite Play 下載時會自動處理分卷。目前不支援需要密碼的壓縮檔。

**掃描目錄範例**

選取下面的 `dldr/`，三部作品就會分別匯入作品庫，包含放在 `others/` 裡的 `RJ01630712`。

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

第一次進入作品庫，或從其他 App 切回作品庫時，Yogurt 會自動檢查新作品，放在 `dldr/others/` 裡的也找得到。你也可以在作品庫下拉更新。如果自動發現作品時還在複製，後續檢查會補上剩餘音軌；隔天才複製完的話，可以再下拉一次。未變動的音檔不會被重新讀取。如果你在既有作品裡新增、重新命名或刪除音軌，請到「設定 → 作品目錄 → 重新掃描作品庫」更新音軌列表。

手動解壓 DLsite 作品時，若解壓工具已用壓縮檔名建立 RJ 資料夾，保留這一層即可。Yogurt 會依資料夾名稱中的編號辨認作品。

作品同時附有 `WAV/` 和 `MP3/` 時，選一個資料夾播放即可，Yogurt 只會接著播同一層的音軌。想重聽某句台詞，可以展開台本，點那句字幕跳回原音。開啟「記憶各音軌播放進度」後，下次點「接續播放」就能從上次停下的地方繼續。特典圖片可以邊聽邊看，影片則可用其他 App 開啟。

## 在 Yogurt 內使用 DLsite Play

你可以直接在 Yogurt 裡透過 DLsite Play 線上聽音聲。打開已購買的作品，點頁面上方的下載按鈕，就能一鍵下載、解壓並匯入作品庫。

<p align="center">
  <img src="docs/screenshots/02_cht.webp" alt="在 DLsite Play 線上聽音聲" width="42%">
  <img src="docs/screenshots/03_cht.webp" alt="DLsite Play 已購作品頁面上方的下載按鈕" width="42%">
</p>

## 搜尋與收藏

有 RJ 號的作品會從 DLsite 取得社團、聲優和分類標籤。點聲優名就能找出同一位聲優的其他作品，社團、標籤和譯者也可以這樣找。Yogurt 會直接向 DLsite 更新標籤名稱。標籤會跟著介面語言顯示，離線時也能用日文原名搜尋。

搜尋欄可以組合多個條件。例如找みもりあいの參演、帶有「男性受」標籤的作品，同時排除「ASMR」。

```text
$va:みもりあいの$ $tag:男性受$ $-tag:ASMR$
```

也可以加上 `$circle:社團名$` 或 `$translator:book387$`。

點卡片上的愛心會加入預設收藏庫，在作品頁則可勾選多個收藏庫。長按卡片可一次整理多部作品，左上角選單可切換收藏庫或查看最近聽過的 100 部作品。

## 離線字幕

在播放頁打開「離線字幕」，從 Hugging Face 或 ModelScope 下載所選模型，也可以直接匯入本機模型檔。如果只想看中文字幕，裝中文翻譯模型就夠了，這項功能以 Snapdragon 8 Elite 或以上等級的手機為目標。

<details open>
<summary>手機實測</summary>

測試手機為 OnePlus 13s，搭載 Qualcomm Snapdragon 8 Elite 處理器，系統為 Android 15。從 8 部 R18 音聲作品各取一段 60 秒 MP3，讓四個模型逐段各跑一次，輪換模型順序。每次從零開始產生字幕，計時涵蓋音訊解碼、FireRedVAD 語音偵測（CPU 2 執行緒）、模型載入、Whisper 推理（CPU 最多 6 執行緒）及寫入 VTT。

| 用途 | 原始模型 | 量化 | 模型檔大小 | 每分鐘音訊平均耗時 | 處理倍速 |
| --- | --- | :---: | ---: | ---: | ---: |
| 日文轉錄 | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 44.8 MiB | 3.65 秒 | 16.45× |
| 日文轉錄 | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q6_K](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 62.2 MiB | 4.58 秒 | 13.11× |
| 日文轉錄 | [efwkjn/whisper-ja-760M](https://huggingface.co/efwkjn/whisper-ja-760M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-760M-ggml) | 452 MiB | 33.88 秒 | 1.77× |
| 中文翻譯 | [chickenrice0721/whisper-large-v2-translate-zh-v0.2-st](https://huggingface.co/chickenrice0721/whisper-large-v2-translate-zh-v0.2-st) | [Q4_0](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml) | 848 MiB | 39.76 秒 | 1.51× |

處理倍速以音訊總長除以生成總耗時計算。2× 表示一分鐘音訊需花 30 秒。 [逐段實測數據（CSV）](docs/benchmarks/oneplus-13s.csv)

</details>

從長音軌中間開始聽，Yogurt 會先處理播放位置附近的台詞。想一次做好幾首，可以在資料夾裡點「本目錄批量字幕」勾選音軌。已完成該語言字幕的音軌會自動略過，暫停後也能接續。

字幕存在音檔旁的 `sub/`，例如 `sub/01.wav.ja.vtt` 和 `sub/01.wav.zh.vtt`。換手機時，把音檔和 `sub/` 一起複製過去再匯入，就能直接切換日文和中文。

<p align="center">
  <img src="docs/screenshots/p03_cht.webp" alt="作品自帶的中文字幕" width="42%">
  <img src="docs/screenshots/p04_cht.webp" alt="Whisper 轉錄的日文字幕" width="42%"><br>
  <em>左圖為作品自帶的中文字幕，右圖為 Whisper 轉錄的日文字幕。</em>
</p>

<details open>
<summary>模型大小、來源與手動下載</summary>

| 用途 | 原始模型 | 量化 | 下載大小 | Hugging Face | ModelScope |
| --- | --- | :---: | ---: | :---: | :---: |
| 日文轉錄 | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q6_K](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 62.2 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q6_k.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q6_k.bin) |
| 日文轉錄 | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 44.8 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q4_0.bin) |
| 日文轉錄 | [efwkjn/whisper-ja-760M](https://huggingface.co/efwkjn/whisper-ja-760M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-760M-ggml) | 452 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-760M-ggml/resolve/main/whisper-ja-760M-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-760M-ggml/resolve/master/whisper-ja-760M-q4_0.bin) |
| 日語語音翻成中文 | [chickenrice0721/whisper-large-v2-translate-zh-v0.2-st](https://huggingface.co/chickenrice0721/whisper-large-v2-translate-zh-v0.2-st) | [Q4_0](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml) | 848 MiB | [下載](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/main/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/master/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) |

</details>

## 設定與更新

介面支援繁體中文、簡體中文、日文和英文。Android 13 以上可在「設定 → 應用程式語言」切換。睡前聽可以設睡眠計時器，想隱藏鎖定畫面、通知與藍牙裝置上的作品資訊，可以開啟隱私模式。

在「設定 → 關於 → 檢查更新」下載新版，下載期間可以繼續聽，方便時再按「安裝更新」。

從 v0.1.2 起，ARM64 手機與 x86_64 裝置共用同一個 APK。這兩種架構上的 v0.1.0、v0.1.1 都能從設定直接更新。僅能執行 32 位元 App 的裝置請使用 [v0.1.1](https://github.com/ribeye0/yogurt-player/releases/tag/v0.1.1)。

## 從原始碼建置

需要 JDK 21、Android SDK Platform 37、NDK 27.2.12479018 和 CMake 3.22.1。首次建置需連網下載依賴。

```sh
./gradlew test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

發布時，`:app:assembleRelease` 會建置支援 App 內更新的 GitHub APK；`:app:bundlePlay` 則建置由 Google Play 管理更新的 AAB。

字幕引擎使用 FireRedVAD 偵測語音片段，再用 whisper.cpp 在手機上轉錄或翻譯。[系統架構](docs/architecture.md) · [日文模型轉換工具](tools/convert_whisper_ja_760m.py)

## 授權

Yogurt 是獨立開發的第三方播放器，採用 MIT 授權。各模型的授權請見表格中的原始模型頁面。[MIT 授權](LICENSE) · [第三方元件授權](app/src/main/assets/licenses/)
