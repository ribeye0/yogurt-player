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

從 Releases 的 **Assets** 下載 APK，在手機上安裝。在「作品庫 → 新增掃描目錄」選擇存放多部作品的資料夾，Yogurt 會往下尋找含 RJ、BJ、VJ 編號的資料夾，每部作品裡的分碟和不同音檔格式都會放在一起。如果某個直屬子資料夾裡沒有作品編號，就把它當成一部本機作品。也可以直接選單部作品的 RJ 資料夾。若從 DLsite Play 下載，切到背景也會繼續，下載完成後就能在作品庫裡找到。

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

在播放頁打開「離線字幕」，從 Hugging Face 或 ModelScope 下載所選模型，也可以直接匯入本機模型檔。日文轉錄預設使用 **51M Q6_K**。如果只想看中文字幕，裝中文翻譯模型就夠了，這項功能以 Snapdragon 8 Elite 或以上等級的手機為目標。

在 OnePlus 13s（Snapdragon 8 Elite）上，為一分鐘音訊產生完整日文字幕，預設的 **51M Q6_K** 約需 **3.7～3.8 秒**，同批測試的 **51M Q4_0** 約需 **2.8 秒**。先前測試中，日文 760M Q4_0 約需 **30～38 秒**，中文翻譯 large-v2 Q4_0 約需 **39～46 秒**。

<details>
<summary>手機實測</summary>

**完整生成**：從按下產生字幕計時，直到整段字幕完成。每次都從沒有字幕和進度紀錄的狀態開始，僅使用 CPU，whisper.cpp 用 6 個執行緒，FireRedVAD（ncnn）用 2 個。每個片段、每個模型各測四輪，交替測試順序，表中取中位數。

| 測試組別 | 模型 | RJ01729385（5:10～6:10） | RJ01761789（1:00～2:00） |
| --- | --- | ---: | ---: |
| 51M 量化對照（v0.1.4） | 51M Q6_K（預設） | 3.67 秒 | 3.80 秒 |
| 51M 量化對照（v0.1.4） | 51M Q4_0 | 2.83 秒 | 2.83 秒 |
| 日文模型對照 | 51M Q4_0 | 4.98 秒 | 4.89 秒 |
| 日文模型對照 | 760M Q4_0 | 37.11 秒 | 37.99 秒 |
| 轉錄與翻譯對照 | 日文 760M Q4_0 | 30.3 秒 | 38.3 秒 |
| 轉錄與翻譯對照 | 中文 large-v2 Q4_0 | 39.1 秒 | 45.8 秒 |

v0.1.4 補測沿用相同的兩段 MP3，兩種 51M 量化在每個片段都處理了相同的五個語音段。先前的日文模型對照每個片段處理了四段。

**純推理**：模型載入後，轉錄六段各 10 秒的音訊，**51M Q4_0 合計 3.4 秒**，**預設的 51M Q6_K 合計 4.7 秒**。這組計時不含模型載入與語音活動偵測。

**邊聽邊等第一句**：另一次從 RJ01729385 的 5:10 開始播放並產生字幕，第一句對上當下播放進度的台詞，日文 51M Q6_K 在 **1.27 秒**後出現，中文 large-v2 Q4_0 在 **8.85 秒**後出現，各測一次。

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
| 日文轉錄（預設） | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q6_K](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 62.2 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q6_k.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q6_k.bin) |
| 日文轉錄 | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 44.8 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q4_0.bin) |
| 日文轉錄 | [efwkjn/whisper-ja-760M](https://huggingface.co/efwkjn/whisper-ja-760M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-760M-ggml) | 452 MiB | [下載](https://huggingface.co/yzk9/whisper-ja-760M-ggml/resolve/main/whisper-ja-760M-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-ja-760M-ggml/resolve/master/whisper-ja-760M-q4_0.bin) |
| 日語語音翻成中文 | [chickenrice0721/whisper-large-v2-translate-zh-v0.2-st](https://huggingface.co/chickenrice0721/whisper-large-v2-translate-zh-v0.2-st) | [Q4_0](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml) | 848 MiB | [下載](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/main/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) | [下載](https://modelscope.cn/models/ribeye/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/master/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) |

</details>

## 設定與更新

介面支援繁體中文、簡體中文、日文和英文。Android 13 以上可在「設定 → 應用程式語言」切換。睡前聽可以設睡眠計時器，想隱藏鎖定畫面、通知與藍牙裝置上的作品資訊，可以開啟隱私模式。

在「設定 → 關於 → 檢查更新」下載新版，下載期間可以繼續聽，方便時再按「安裝更新」。

從 v0.1.2 起，ARM64 手機與 x86_64 裝置共用同一個 APK。這兩種架構上的 v0.1.0、v0.1.1 都能從設定直接更新。僅能執行 32 位元 App 的裝置請使用 [v0.1.1](https://github.com/ribeye0/yogurt-player/releases/tag/v0.1.1)。

## 從原始碼建置

需要 JDK 21、Android SDK Platform 35、NDK 27.2.12479018 和 CMake 3.22.1。首次建置需連網下載依賴。

```sh
./gradlew test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

字幕引擎使用 FireRedVAD 偵測語音片段，再用 whisper.cpp 在手機上轉錄或翻譯。[系統架構](docs/architecture.md) · [日文模型轉換工具](tools/convert_whisper_ja_760m.py)

## 授權

Yogurt 是獨立開發的第三方播放器，採用 MIT 授權。各模型的授權請見表格中的原始模型頁面。[MIT 授權](LICENSE) · [第三方元件授權](app/src/main/assets/licenses/)
