# Yogurt 系統架構設計

## 一、架構概覽

Compose 的作品庫、播放畫面與下載頁透過 Flow 觀察狀態。各項背景工作的擁有者如下。

| 功能 | 擁有者 | 可恢復的狀態 |
|---|---|---|
| 播放 | Media3 `PlaybackService`，由 `PlaybackManager` 連線 | Room 音軌進度 |
| 批量字幕 | 字幕前景服務與應用程式共用的 `OfflineTranslation` | Room 勾選佇列、私有 checkpoint、音檔旁的 VTT |
| DLsite 下載 | 應用程式範圍的 `DownloadManager` | Room 任務與尚待匯入的本機檔案 |

---

## 二、音訊播放架構 (Audio Playback Architecture)

### 2.1 MediaSessionService 與生命週期解耦
音訊播放的生命週期完全由 `PlaybackService` 託管：
- 繼承自 `androidx.media3.session.MediaSessionService`。
- 內部維持單例 `ExoPlayer` 與 `MediaSession`。
- `MainActivity` 或 UI Composable 透過 `PlaybackManager` 異步連接 `MediaController`。
- 當 UI 關閉或 Activity 被銷毀時，`PlaybackService` 作為前台服務（Foreground Service）持續在背景播放，通知列與鎖定螢幕提供標準 Media Controls。

### 2.2 音訊特性調優
- **雙耳音訊保護**：關閉預設的音訊處理（Audio Effects / Virtualizer / Bass Boost），完整保留情境音聲與 ASMR 的雙耳立體聲錄音定位。
- **耳機保護**：註冊 `AudioManager.ACTION_AUDIO_BECOMING_NOISY`，在耳機插拔或藍牙斷開時自動暫停。
- **進度回存**：每次 Seek 或暫停時，將當前音軌的播放毫秒數（`last_position_ms`）回存至 Room。作品的 `last_track_id` 與該軌進度在同一筆交易寫入。

---

## 三、字幕與台本系統 (Subtitles & Script Engine)

### 3.1 字幕資料流
```
Audio Playback Position (ms)
           │
           ▼
PlaybackManager.playerState.positionMs
           │
           ▼
SubtitleParser.findActiveCue(cues, positionSeconds)
           │
           ▼
Active Cue Index ──► Highlight in Compose LazyColumn (Auto-Scroll)
```

### 3.2 跨格式支援
- 支援 **WebVTT** (`.vtt`) 與 **SRT** (`.srt`)。
- 支援檔名自動配對（例如 `track01.wav` 自動匹配 `track01.vtt`、`track01.ja.vtt`、`track01.zh.vtt`）。
- 雙語模式：同時解析原文與譯文字幕，依時間軸同步對齊呈現。

---

## 四、DLsite Play 整合與安全邊界

### 4.1 安全沙盒原則
- **Origin 白名單**：WebView 僅允許瀏覽 `play.dlsite.com`、`www.dlsite.com`、`login.dlsite.com`，以及認證必備之 reCAPTCHA / Cloudflare 網域。任何未授權跳轉一律攔截或由外部系統瀏覽器開啟。
- **無侵入原生橋接**：不對遠端頁面注入具備系統權限的 `JavascriptInterface`。
- **原生 UI 覆蓋**：下載按鈕由 Jetpack Compose 原生繪製於 WebView 之上，藉由監聽 URL 變更精確判定作品 ID（`RJ/BJ/VJ`）。
- **Cookie 隔離**：WebView 之 Session 保存在 Android `CookieManager`，下載端在每一次 HTTPS 請求前按目的網址向 CookieManager 取用 Cookie。Room 任務與應用程式日誌均不記錄 Cookie 或簽名網址。

### 4.2 從下載到匯入

`DlsiteDownloads` 處理登入狀態與逐站重新導向。WebView 訊息只接受目前 DLsite Play 主頁框架的同源訊息。僅 Wi-Fi 模式會綁定目前的 Wi-Fi 網路，若連線失效，下載進入可重試的暫停狀態。

Room v4 的 `download_tasks` 保存作品 ID、顯示名稱、任務狀態、嘗試識別碼與發布階段。同作品的開始、取消與重試依序執行。下載及解壓全部在應用程式外部儲存的 `.yogurt-downloads/<UUID>` 完成；驗證 ZIP 與音軌後，同檔案系統內以原子移動發布到 `library/<作品 ID>`，再由作品庫的增量匯入更新 Room。同名作品可重用相同內容，遇到檔案衝突會保留原作品並顯示原因。

程序重開時會接手已進入發布階段的本機任務。中斷的網路傳輸等待使用者按重試，重新向商店取得授權連結。支援續傳的暫存檔以 Range 與 If-Range 核對版本及長度；完整接收的 ZIP 可直接重試解壓。

---

## 五、資料儲存與權限策略

- **Scoped Storage**：預設儲存於 App-specific external storage (`/Android/data/cc.onsei.yogurt/files/`)，不需要向使用者索取危險儲存權限。
- **SAF (Storage Access Framework)**：支援使用者自選外接 SD 卡或任意資料夾作為作品庫，使用 `Intent.ACTION_OPEN_DOCUMENT_TREE` 取得並持久化目錄存取授權（`takePersistableUriPermission`）。
- **Room Database**：
  - `works`：作品主表（支援 DLsite ID 與純本機作品）。
  - `tracks`：音軌表（URI、時長、進度、字幕關聯）。
  - `work_credits`：演出人員、聲優、劇本。
  - `work_tags`：標籤與分類。

### 5.1 作品重掃與資料庫升級

一般目錄與 SAF 使用同一套音軌、封面與字幕配對規則。掃描保留相對目錄，因此兩張碟片都可以有自己的 `01.wav`。初次匯入時，確認為同軌的 WAV／MP3 優先選 MP3；再次掃描時優先保留仍存在的已選版本，使音軌旁的生成字幕繼續可用。

Room v2 保留 v1 作品與音軌主鍵，增添音軌的來源路徑、可用狀態及舊字幕索引 URI。完整掃描後才在單一交易內更新變動。暫時缺少的音軌從播放清單隱藏，回到原路徑再次掃描後可恢復原進度。提供者無法列舉目錄時保留上次掃描結果。相同來源和相對路徑的文件 URI 更新時，字幕仍沿用原本的私有索引。設定頁的重掃同時涵蓋已匯入來源和應用程式作品庫。

### 5.2 播放進度與字幕任務

- Media3 的 media ID 對應 Room 的音軌 ID。切歌事件使用離開音軌的 ID 和位置保存進度，並以進入音軌的 ID 更新畫面與字幕。進度按事件順序寫入。記憶進度開關控制回存和接續播放入口，耳機拔除設定由播放服務訂閱。
- `YogurtApplication` 建立共用的 `OfflineTranslation`。播放控制器提供音軌及播放位置，批量服務直接使用同一個協調器。解析外附字幕時從內容辨識 VTT 或 SRT，以串流讀取並限制為 16 MiB 和 100,000 條字幕。
- Room v3 的 `subtitle_batches` 與 `subtitle_batch_tracks` 保存目前這一批的語言、勾選順序、音軌 ID 及逐軌結果。重新啟動後由使用者按「接續這批音軌」。完成的音軌會跳過；尚待匯出的結果先從私有 checkpoint 再寫入 VTT。捨棄佇列只移除排程紀錄，生成的字幕另由字幕選單管理。
- 音訊推理暫存放在 `cacheDir/subtitle-inference`。設定頁分別向 Coil 與 WebView 清除圖片及網頁資源快取。


### 5.3 畫面訂閱與字幕寫入

作品、社團及資料夾分頁讀取各作品的可用音軌數，音軌分頁才訂閱完整音軌列。導覽與詳細頁只觀察目前的音軌 ID 和播放狀態，迷你播放器與完整播放頁另外觀察位置。每個完成的推理窗口先保存私有 checkpoint。第一段、最後一段及正常暫停時匯出完整 VTT；生成期間每八個窗口或距上次匯出滿一分鐘後的下一個窗口同步。程序意外終止時，下次還原會合併並匯出最新進度。覆寫前會在檔案寫入層核對原有字幕的來源和完整性。

## DLsite 分類標籤

Yogurt 以分類 ID 對應四種語言的名稱。資料來自 DLsite 進階搜尋使用的 `/{store}/fsr/modal/lists?locale=…`，涵蓋 home、maniax、girls 和 bl。作品庫有 DLsite 標籤時，App 回到前景會檢查上次更新時間，每七天同步一次。四種語言都讀取成功才寫入 Room。官方未列出的 ID 和語言保留已知名稱，連線失敗則在一小時後的下次開啟重試。

發布前可執行 `./gradlew :tools:genres:run`，用與手機相同的 DLsite 用戶端更新內建詞庫 `app/src/main/assets/dlsite-genres.json`。舊詞庫中的歷史別名保留供搜尋，其授權收錄於 `app/src/main/assets/licenses/DLDR.txt`。要從空白重建官方現行詞庫，可透過 `--args=/path/to/new.json` 指定新檔案。
