<p align="center">
  <img src="docs/yogurt-icon.png" alt="Yogurt 应用图标" width="96" height="96">
</p>

<h1 align="center">Yogurt</h1>

<p align="center"><a href="README.md">English</a> · <a href="README.zh-TW.md">繁體中文</a> · 简体中文</p>

Yogurt 是专为同人音声开发的 Android 播放器。你可以把音声作品和日常听的音乐分开管理。作品附带的 VTT 字幕可以直接看，想重听哪句，点一下字幕就能跳回去。

登录 DLsite 账号后，可以在 Yogurt 里试听，也可以一键下载、解压并导入已购作品。遇到没有字幕的日语音声，可以在手机上用 Whisper 离线生成日文字幕，或者直接翻译成中文。

**[下载 Android 版](https://github.com/ribeye0/yogurt-player/releases)** · 支持 64 位应用的 Android 10 及以上系统

## 安装与播放

在 Releases 页面的 **Assets** 下下载 APK 并安装。在「作品库 → 添加扫描目录」选择存放多部作品的文件夹，每个直接子文件夹都会作为一部作品导入。也可以直接选择单部作品的 RJ 文件夹。从 DLsite Play 下载时可以把 Yogurt 切到后台，下载完成后，作品会自动出现在作品库里。

如果一部作品同时附带 `WAV/` 和 `MP3/`，选一个文件夹播放就行，Yogurt 会接着播放同一层的音轨。展开台本可以点字幕跳到对应的台词。开启「记住每首音轨的播放进度」后，下次点「继续播放」就能从上次听到的位置接着听。特典图片可以边听边看，视频可以用其他应用打开。

## 搜索与收藏

有 RJ 号的作品会从 DLsite 获取社团、声优和分类标签。点声优名就能找到同一位声优的其他作品，社团、标签和译者也可以这样找。Yogurt 会从 DLsite 更新各种语言的标签名称，按界面语言显示。离线时也可以用日文原名搜索。

搜索框支持组合条件。例如，下面这行会找出由みもりあいの出演、带有「男性受」标签的作品，同时排除带有「ASMR」标签的作品。

```text
$va:みもりあいの$ $tag:男性受$ $-tag:ASMR$
```

也可以加上 `$circle:社团名$` 或 `$translator:book387$`。

点作品卡片上的爱心即可加入默认收藏库。在作品详情页可以同时勾选多个收藏库，长按卡片则可以一次整理多部作品。左上角菜单可以切换收藏库，也可以查看最近听过的 100 部作品。

## 离线字幕

在播放页打开「离线字幕」，从 Hugging Face 或 ModelScope 下载模型，也可以直接导入本地模型文件。日文转录默认使用 **51M Q6_K**。如果只想看中文字幕，下载翻译模型就够了。离线中文翻译主要面向搭载骁龙 8 至尊版（Snapdragon 8 Elite）或性能更强芯片的手机。

从长音轨中途开始听，Yogurt 会优先处理播放位置附近的台词。想一次生成多条音轨的字幕，可以在文件夹里点「本目录批量字幕」并勾选音轨。所选语言的字幕已经生成完毕的音轨会自动跳过，暂停的任务也可以继续。

生成的字幕保存在音频文件旁的 `sub/` 文件夹，例如 `sub/01.wav.ja.vtt` 和 `sub/01.wav.zh.vtt`。换手机时，把音频文件和 `sub/` 一起复制过去，重新导入作品，就能直接切换日文字幕和中文字幕。

<details open>
<summary>模型大小、来源与手动下载</summary>

| 用途 | 原始模型 | 量化 | 下载大小 | Hugging Face | ModelScope |
| --- | --- | :---: | ---: | :---: | :---: |
| 日文转录（默认） | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q6_K](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 62.2 MiB | [下载](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q6_k.bin) | [下载](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q6_k.bin) |
| 日文转录 | [efwkjn/whisper-ja-51M](https://huggingface.co/efwkjn/whisper-ja-51M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-51M-ggml) | 44.8 MiB | [下载](https://huggingface.co/yzk9/whisper-ja-51M-ggml/resolve/main/whisper-ja-51M-q4_0.bin) | [下载](https://modelscope.cn/models/ribeye/whisper-ja-51M-ggml/resolve/master/whisper-ja-51M-q4_0.bin) |
| 日文转录 | [efwkjn/whisper-ja-760M](https://huggingface.co/efwkjn/whisper-ja-760M) | [Q4_0](https://huggingface.co/yzk9/whisper-ja-760M-ggml) | 452 MiB | [下载](https://huggingface.co/yzk9/whisper-ja-760M-ggml/resolve/main/whisper-ja-760M-q4_0.bin) | [下载](https://modelscope.cn/models/ribeye/whisper-ja-760M-ggml/resolve/master/whisper-ja-760M-q4_0.bin) |
| 日语语音翻译成中文 | [chickenrice0721/whisper-large-v2-translate-zh-v0.2-st](https://huggingface.co/chickenrice0721/whisper-large-v2-translate-zh-v0.2-st) | [Q4_0](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml) | 848 MiB | [下载](https://huggingface.co/yzk9/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/main/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) | [下载](https://modelscope.cn/models/ribeye/whisper-large-v2-translate-zh-v0.2-st-ggml/resolve/master/whisper-large-v2-translate-zh-v0.2-st-q4_0.bin) |

</details>

## 设置与更新

界面支持繁体中文、简体中文、日语和英语。Android 13 及以上版本可以在「设置 → 应用语言」里切换。睡前听音声可以设睡眠定时器。如果想隐藏锁屏、通知和蓝牙设备上显示的作品信息，可以开启「隐私模式」。

在「设置 → 关于 → 检查更新」里下载新版。下载期间可以继续听，方便时再点「安装更新」。

从 v0.1.2 起，ARM64 手机和 x86_64 设备共用同一个 APK。这两种架构上的 v0.1.0、v0.1.1 都可以从设置直接更新。只能运行 32 位应用的设备请使用 [v0.1.1](https://github.com/ribeye0/yogurt-player/releases/tag/v0.1.1)。

## 从源码构建

需要 JDK 21、Android SDK Platform 35、NDK 27.2.12479018 和 CMake 3.22.1。首次构建需要联网下载依赖。

```sh
./gradlew test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

字幕引擎先用 FireRedVAD 检测语音片段，再用 whisper.cpp 在手机上转录或翻译。[项目架构](docs/architecture.md) · [日文模型转换工具](tools/convert_whisper_ja_760m.py)

## 许可证

Yogurt 是独立开发的第三方播放器，采用 MIT 许可证。各模型的许可条款请见表格中的原始模型页面。[MIT 许可证](LICENSE) · [第三方组件许可证](app/src/main/assets/licenses/)
