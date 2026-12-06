<p align="center">
  <img src="docs/yogurt-icon.png" alt="Yogurt 启动图标" width="96" height="96">
</p>

<h1 align="center">Yogurt</h1>

<p align="center"><a href="README.md">English</a> · <a href="README.zh-TW.md">繁體中文</a> · 简体中文</p>

Yogurt 是专为同人音声开发的 Android 播放器，让你可以有个独立的 App 把音声作品和日常听的音乐分开管理，并且不会遇到诸如 VTT 字幕无法支援、字幕跳转功能不够友好等问题。

此外，你还可以登入 DLsite 帐号，在 Yogurt 直接线上听音声，一键下载、解压并导入已购买作品。遇到没有字幕的日语音声，也能在手机上离线的 whisper 模型转录成日文（efwkjn/whisper-ja-760M, 51M），或直接翻成中文（chickenrice0721/whisper-large-v2-translate-zh-v0.2-st）。

**[下载 Android 版](https://github.com/ribeye0/yogurt-player/releases)** · 支持 64 位 App 的 Android 10 以上系统

<p align="center">
  <img src="docs/screenshots/01_chs.webp" alt="Yogurt 作品库" width="340">
</p>

<p align="center">
  <img src="docs/screenshots/p02_ch.webp" alt="完整播放器" width="42%">
  <img src="docs/screenshots/p02a_chs.webp" alt="作品详情与音轨目录" width="42%">
</p>

## 安装与播放

从 Releases 的 **Assets** 下载 APK，在手机上安装。在「作品库 → 添加扫描目录」选择存放多部作品的文件夹，Yogurt 会向下查找带 RJ、BJ、VJ 编号的文件夹，每部作品里的分碟和不同音频格式都会放在一起。如果某个直属子文件夹里没有作品编号，就把它当成一部本地作品。也可以直接选单部作品的 RJ 文件夹。若从 DLsite Play 下载，切到后台也会继续，下载完成后就能在作品库里找到。

作品同时附有 `WAV/` 和 `MP3/` 时，选一个文件夹播放即可，Yogurt 只会接着播同一层的音轨。想重听某句台词，可以展开台本，点那句字幕跳回原音。打开「记住每首音轨的播放进度」后，下次点「继续播放」就能从上次停下的地方继续。特典图片可以边听边看，视频则可用其他 App 打开。

## 在 Yogurt 内使用 DLsite Play

你可以直接在 Yogurt 里通过 DLsite Play 在线听音声。打开已购买的作品，点页面上方的下载按钮，就能一键下载、解压并导入作品库。

<p align="center">
  <img src="docs/screenshots/02_chs.webp" alt="在 DLsite Play 在线听音声" width="42%">
  <img src="docs/screenshots/03_chs.webp" alt="DLsite Play 已购作品页面上方的下载按钮" width="42%">
</p>

## 搜索与收藏

有 RJ 号的作品会从 DLsite 取得社团、声优和分类标签。点声优名就能找出同一位声优的其他作品，社团、标签和译者也可以这样找。Yogurt 会直接向 DLsite 更新标签名称。标签会跟着界面语言显示，离线时也能用日文原名搜索。

搜索栏可以组合多个条件。例如找みもりあいの参演、带有「男性受」标签的作品，同时排除「ASMR」。

```text
$va:みもりあいの$ $tag:男性受$ $-tag:ASMR$
```

也可以加上 `$circle:社团名$` 或 `$translator:book387$`。

点卡片上的爱心会加入默认收藏库，在作品页则可勾选多个收藏库。长按卡片可一次整理多部作品，左上角菜单可切换收藏库或查看最近听过的 100 部作品。

## 离线字幕

在播放页打开「离线字幕」，从 Hugging Face 或 ModelScope 下载所选模型，也可以直接导入本地模型文件。日文转录默认使用 **51M Q6_K**。如果只想看中文字幕，装中文翻译模型就够了，这项功能以 Snapdragon 8 Elite 或以上等级的手机为目标。

在 OnePlus 13s（Snapdragon 8 Elite）上，为一分钟音频生成完整日文字幕，默认的 **51M Q6_K** 约需 **3.7～3.8 秒**，同批测试的 **51M Q4_0** 约需 **2.8 秒**。此前测试中，日文 760M Q4_0 约需 **30～38 秒**，中文翻译 large-v2 Q4_0 约需 **39～46 秒**。

<details>
<summary>手机实测</summary>

**完整生成**：从点击生成字幕开始计时，直到整段字幕完成。每次都从没有字幕和进度记录的状态开始，仅使用 CPU，whisper.cpp 用 6 个线程，FireRedVAD（ncnn）用 2 个。每个片段、每个模型各测四轮，交替测试顺序，表中取中位数。

| 测试组别 | 模型 | RJ01729385（5:10～6:10） | RJ01761789（1:00～2:00） |
| --- | --- | ---: | ---: |
| 51M 量化对照（v0.1.4） | 51M Q6_K（默认） | 3.67 秒 | 3.80 秒 |
| 51M 量化对照（v0.1.4） | 51M Q4_0 | 2.83 秒 | 2.83 秒 |
| 日文模型对照 | 51M Q4_0 | 4.98 秒 | 4.89 秒 |
| 日文模型对照 | 760M Q4_0 | 37.11 秒 | 37.99 秒 |
| 转录与翻译对照 | 日文 760M Q4_0 | 30.3 秒 | 38.3 秒 |
| 转录与翻译对照 | 中文 large-v2 Q4_0 | 39.1 秒 | 45.8 秒 |

v0.1.4 补测沿用相同的两段 MP3，两种 51M 量化在每个片段都处理了相同的五个语音段。此前的日文模型对照每个片段处理了四段。

**纯推理**：模型加载后，转录六段各 10 秒的音频，**51M Q4_0 合计 3.4 秒**，**默认的 51M Q6_K 合计 4.7 秒**。这组计时不含模型加载与语音活动检测。

**边听边等第一句**：另一次从 RJ01729385 的 5:10 开始播放并生成字幕，第一句对上当前播放进度的台词，日文 51M Q6_K 在 **1.27 秒**后出现，中文 large-v2 Q4_0 在 **8.85 秒**后出现，各测一次。

</details>

从长音轨中间开始听，Yogurt 会先处理播放位置附近的台词。想一次做好几首，可以在文件夹里点「本目录批量字幕」勾选音轨。已完成该语言字幕的音轨会自动略过，暂停后也能接续。

字幕存在音频文件旁的 `sub/`，例如 `sub/01.wav.ja.vtt` 和 `sub/01.wav.zh.vtt`。换手机时，把音频文件和 `sub/` 一起复制过去再导入，就能直接切换日文和中文。

<p align="center">
  <img src="docs/screenshots/p03_chs.webp" alt="作品自带的中文字幕" width="42%">
  <img src="docs/screenshots/p04_chs.webp" alt="Whisper 转录的日文字幕" width="42%"><br>
  <em>左图为作品自带的中文字幕，右图为 Whisper 转录的日文字幕。</em>
</p>

<details open>
<summary>模型大小、来源与手动下载</summary>

| 用途 | 原始模型 | 量化 | 下载大小 | Hugging Face | ModelScope |
| --- | --- | :---: | ---: | :---: | :---: |
| 日文转录（默认） | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q6_K](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 62.2 MiB | [下载](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q6_k.bin) | [下载](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q6_k.bin) |
| 日文转录 | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 44.8 MiB | [下载](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q4_0.bin) | [下载](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q4_0.bin) |
| 日文转录 | [efwkjn/whisper-ja-760M](https://huggingface.co/efwkjn/whisper-ja-760M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-760M-ggml) | 452 MiB | [下载](https://huggingface.co/yzk9/whisper-ja-760M-ggml/resolve/main/whisper-ja-760M-q4_0.bin) | [下载](https://modelscope.cn/models/ribeye/whisper-ja-760M-ggml/resolve/master/whisper-ja-760M-q4_0.bin) |
| 日语语音翻成中文 | [chickenrice0721/whisper-large-v2-translate-zh-v0.2-st](https://huggingface.co/chickenrice0721/whisper-large-v2-translate-zh-v0.2-st) | [Q4_0](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml) | 848 MiB | [下载](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/main/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) | [下载](https://modelscope.cn/models/ribeye/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/master/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) |

</details>

## 设置与更新

界面支持繁体中文、简体中文、日文和英文。Android 13 以上可在「设置 → 应用语言」切换。睡前听可以设睡眠定时器，想隐藏锁定画面、通知与蓝牙设备上的作品信息，可以打开隐私模式。

在「设置 → 关于 → 检查更新」下载新版，下载期间可以继续听，方便时再按「安装更新」。

从 v0.1.2 起，ARM64 手机与 x86_64 设备共用同一个 APK。这两种架构上的 v0.1.0、v0.1.1 都能从设置直接更新。仅能运行 32 位 App 的设备请使用 [v0.1.1](https://github.com/ribeye0/yogurt-player/releases/tag/v0.1.1)。

## 从源代码构建

需要 JDK 21、Android SDK Platform 35、NDK 27.2.12479018 和 CMake 3.22.1。首次构建需联网下载依赖。

```sh
./gradlew test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

字幕引擎使用 FireRedVAD 检测语音片段，再用 whisper.cpp 在手机上转录或翻译。[系统架构](docs/architecture.md) · [日文模型转换工具](tools/convert_whisper_ja_760m.py)

## 授权

Yogurt 是独立开发的第三方播放器，采用 MIT 授权。各模型的授权请见表格中的原始模型页面。[MIT 授权](LICENSE) · [第三方组件授权](app/src/main/assets/licenses/)
