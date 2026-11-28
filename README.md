# 行车记录助手 Dashcam Helper

**小米/米家行车记录仪 1S（Xiaomi Mijia Dash Cam 1S，型号 MJXCJLY02BY）的第三方 Android App**
**Unofficial Android app for the Xiaomi Mijia Dash Cam 1S (model MJXCJLY02BY)**

[中文](#中文) · [English](#english) · [⬇️ 下载 APK / Download APK](../../releases/latest)

> 无需小米账号 · 无需米家 App · 无需联网 / No Xiaomi account · No Mijia app · No internet needed

<table>
  <tr>
    <td align="center"><img src="docs/01-home.jpg" width="240"><br>首页 / Home</td>
    <td align="center"><img src="docs/02-files.jpg" width="240"><br>文件列表 / File browser</td>
    <td align="center"><img src="docs/03-downloads.jpg" width="240"><br>下载 / Downloads</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/04-playback.jpg" width="240"><br>在线回放 / Online playback</td>
    <td align="center"><img src="docs/05-live.jpg" width="240"><br>实时预览 / Live preview</td>
    <td align="center"><img src="docs/06-edit.jpg" width="240"><br>剪辑 / Editing</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/07-share.jpg" width="240"><br>分享 / Share</td>
    <td align="center"><img src="docs/08-diagnostics.jpg" width="240"><br>诊断 / Diagnostics</td>
  </tr>
</table>

---

## 中文

直接连接小米行车记录仪 1S 的 Wi-Fi 热点，在手机上**浏览、在线回放、实时预览、下载、剪辑**记录仪里的视频。下载时会**自动修复声音**，视频在相册里有声音。

关键词：小米行车记录仪1S、小米行車記錄儀、米家行车记录仪、MJXCJLY02BY、米家 App 替代、行车记录仪下载视频没有声音、行车记录仪连接 Wi-Fi 无法上网、行车记录仪回放卡顿、行车记录仪卡在回放模式。

### 下载安装
1. 到 [**Releases**](../../releases/latest) 下载最新的 `.apk`。
2. 在手机上打开，允许「安装未知来源应用」。
3. 手机连接记录仪的 Wi-Fi 热点，打开 App，点「重试」。Android 提示「无法上网」时选择**保持连接**，App 会自己走记录仪的 Wi-Fi，**不用关移动数据**。

要求：Android 10 及以上，64 位 ARM（arm64-v8a）设备。

### 功能
- **自动校时**：连接后发现时间偏差超过 5 秒就自动校正。
- **文件管理**：循环录像 / 事件锁定分开显示，带缩略图；多选下载、多选删除；一键清理已下载到手机的视频。
- **下载队列**：断线重试、断点续传、通知栏显示进度；**专用声音格式自动转 AAC**；保存到 `Movies/行车记录助手/日期/`。
- **在线回放**：不下载直接看，**有声音**，可拖动进度、暂停、横屏。
- **实时预览**：RTSP 画面，支持全屏；可切换 `av1` 地址尝试获取声音。
- **剪辑**：剪切、压缩、合并、叠加走动的时间水印、分享；本地回放可截图。
- **记录仪设置（实验）**：读取并修改记录仪菜单。
- **诊断**：时钟、设置、状态、回放是否停止录像、断点续传、速度并发测试，可复制日志反馈问题。
- **保护记录仪**：退出时弹窗确认，并先让记录仪退出回放模式，避免卡在回放状态。

### 常见问题
**下载的视频没有声音？** 记录仪的声音是 MS IMA ADPCM 格式，手机相册放不出来。用本 App 下载时会自动转成 AAC。

**记录仪连上后手机提示没有网络？** 正常，记录仪热点没有互联网。选择「保持连接」，App 会自己使用这条 Wi-Fi。

**用完 App 后记录仪卡住、没有继续录像？** 需要发送「退出回放」指令。请通过 App 的退出确认弹窗退出；如果已经卡住，重新打开 App 回到首页即可恢复。

**在线回放缓冲慢？** 速度取决于手机与记录仪之间的 Wi-Fi 质量，不同手机/平板差别很大。想要更稳，可以先下载再看。

### 隐私
App 自己的代码只会连接记录仪（`192.72.1.1`），没有账号、广告或统计，不会上传你的视频。

### 注意事项
- 只在 **MJXCJLY02BY（小米行车记录仪 1S）** 上测试过，其他型号和固件未知。
- 非官方项目，与小米 / 米家无关；Xiaomi、Mijia 是其所有者的商标。
- 「记录仪设置」是实验功能，请谨慎修改。
- 从记录仪删除视频**无法恢复**，请先确认已下载。

### 技术说明（给开发者）
- 记录仪热点 `192.72.1.1`，控制接口 `http://192.72.1.1/cgi-bin/Config.cgi?action=get|set&property=...`。
- 浏览文件前要 `Playback=enter`，期间定期心跳，用完 `Playback=exit`，否则记录仪会一直停在回放模式。
- RTSP 实时预览：`rtsp://192.72.1.1/liveRTSP/v1`（H.264，仅画面）、`/liveRTSP/av1`（可带声音）。官方 App 使用 LibVLC。
- 视频里的声音是 MS IMA ADPCM（WAVE 格式码 0x11）。本项目下载时解码并重新编码为 AAC。
- Media3/ExoPlayer 无法正常播放这台记录仪的 RTSP，改用 libVLC；在线回放也使用 libVLC（自带 ADPCM 解码）。
- 技术栈：Kotlin、Jetpack Compose、OkHttp、Media3（Transformer/ExoPlayer）、libVLC。

### 自己编译
- **用 GitHub Actions（推荐）**：Fork 本仓库 → 进入 **Actions** → 运行 **Build APK** → 在运行结果的 Artifacts 里下载 APK。
- **本地**：JDK 17 + Gradle 8.9，执行 `gradle assembleDebug`，APK 在 `app/build/outputs/apk/debug/`。

### 反馈问题
请在 [Issues](../../issues) 里提交，并附上：手机型号和 Android 版本、记录仪型号和固件版本、App「诊断」页里复制的日志。

### 许可与第三方组件
本项目使用 MIT 许可，见 [LICENSE](LICENSE)。使用的第三方组件：libVLC（LGPL-2.1）、AndroidX Media3（Apache-2.0）、OkHttp（Apache-2.0）。

---

## English

Connect directly to the Xiaomi Mijia Dash Cam 1S Wi-Fi hotspot and **browse, stream, live-preview, download and edit** the videos on the camera from your phone. Downloads get their **audio fixed automatically**, so videos have sound in your gallery.

Keywords: Xiaomi Mijia Dash Cam 1S, Mijia dashcam app, MJXCJLY02BY, Mijia app alternative, Xiaomi dashcam no sound after download, dashcam Wi-Fi no internet, dashcam playback stuttering, dashcam stuck in playback mode, 小米行車記錄儀1S.

### Download & install
1. Get the latest `.apk` from [**Releases**](../../releases/latest).
2. Open it on your phone and allow "Install unknown apps".
3. Connect your phone to the dashcam's Wi-Fi hotspot, open the app and tap **Retry** (重试). If Android says "No internet", choose to **stay connected**. The app uses that Wi-Fi by itself, so **you don't need to turn off mobile data**.

Requirements: Android 10 or newer, 64-bit ARM (arm64-v8a) device.

### Features
- **Auto clock sync**: fixes the dashcam time on connect if it is off by more than 5 seconds.
- **File management**: loop recordings and event-locked videos listed separately with thumbnails; multi-select download and delete; one-tap cleanup of videos already saved to the phone.
- **Download queue**: automatic retry, resume, progress notification; **proprietary audio converted to AAC**; saved to `Movies/行车记录助手/<date>/`.
- **Online playback**: watch without downloading, **with sound**, with seek bar, pause and landscape.
- **Live preview**: RTSP video with fullscreen; switch to the `av1` address to try for audio.
- **Editing**: trim, compress, merge, add a running time watermark, share; screenshots in local playback.
- **Camera settings (experimental)**: read and change the camera menu.
- **Diagnostics**: clock, settings, status, whether playback stops recording, resume test, speed/concurrency test, and log copy for bug reports.
- **Protects your dashcam**: asks before exiting and takes the camera out of playback mode first, so it doesn't get stuck.

### FAQ
**Downloaded videos have no sound?** The dashcam records audio as MS IMA ADPCM, which phone galleries can't play. This app converts it to AAC while downloading.

**Phone says "no internet" after joining the dashcam Wi-Fi?** That's normal, the hotspot has no internet. Choose to stay connected; the app uses this Wi-Fi by itself.

**Dashcam stuck and not recording after using the app?** It needs the "exit playback" command. Exit through the app's exit confirmation dialog. If it is already stuck, reopen the app and go to the home screen to recover it.

**Online playback buffers slowly?** Speed depends on the Wi-Fi link between your phone and the camera and varies a lot between devices. For the smoothest experience, download first and watch afterwards.

### Privacy
The app's own code only talks to the dashcam (`192.72.1.1`). No accounts, ads or analytics, and your videos are never uploaded.

### Notes
- Tested only on the **MJXCJLY02BY (Xiaomi Mijia Dash Cam 1S)**. Other models and firmware are untested.
- Unofficial project, not affiliated with Xiaomi or Mijia. Xiaomi and Mijia are trademarks of their owners.
- The camera settings screen is experimental, change values carefully.
- Deleting videos from the dashcam is **permanent**. Make sure they are downloaded first.

### Technical notes (for developers)
- Dashcam hotspot `192.72.1.1`, control API `http://192.72.1.1/cgi-bin/Config.cgi?action=get|set&property=...`.
- Send `Playback=enter` before browsing files, keep it alive with heartbeats, and send `Playback=exit` when done, otherwise the camera stays in playback mode.
- RTSP live preview: `rtsp://192.72.1.1/liveRTSP/v1` (H.264, video only) and `/liveRTSP/av1` (can carry audio). The official app uses LibVLC.
- Audio in the videos is MS IMA ADPCM (WAVE format tag 0x11). This project decodes it and re-encodes to AAC while downloading.
- Media3/ExoPlayer could not play this camera's RTSP stream properly, so libVLC is used; online playback also uses libVLC, which decodes ADPCM by itself.
- Stack: Kotlin, Jetpack Compose, OkHttp, Media3 (Transformer/ExoPlayer), libVLC.

### Build it yourself
- **With GitHub Actions (recommended):** fork this repo → open **Actions** → run **Build APK** → download the APK from the run's Artifacts.
- **Locally:** JDK 17 + Gradle 8.9, run `gradle assembleDebug`. The APK is in `app/build/outputs/apk/debug/`.

### Reporting problems
Open an [Issue](../../issues) with: your phone model and Android version, the dashcam model and firmware version, and the log copied from the app's **Diagnostics** page.

### License & third-party components
Released under the MIT License, see [LICENSE](LICENSE). Third-party components: libVLC (LGPL-2.1), AndroidX Media3 (Apache-2.0), OkHttp (Apache-2.0).
