# Castflow / 听见

Castflow（中文名「听见」）是一个原生 Android 播客客户端，使用 Kotlin、Jetpack Compose 和
AndroidX Media3 开发。界面支持中文和英文。

Castflow is a native Android podcast client built with Kotlin, Jetpack Compose, and
AndroidX Media3. The interface supports Chinese and English.

## Screenshots / 界面截图

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/home.jpg" width="240" alt="Home"><br>主页 / Home</td>
    <td align="center"><img src="docs/screenshots/show.jpg" width="240" alt="Show details"><br>节目详情 / Show</td>
    <td align="center"><img src="docs/screenshots/library.jpg" width="240" alt="Library"><br>资料库 / Library</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/search.jpg" width="240" alt="Search"><br>搜索 / Search</td>
    <td align="center"><img src="docs/screenshots/player.jpg" width="240" alt="Full player"><br>播放器 / Player</td>
    <td></td>
  </tr>
</table>

The screenshots show public podcast content and are included to document the
interface. Podcast titles and cover artwork belong to their respective publishers.
截图中的节目名称和封面仅用于展示界面，权利归原发布方所有。

## Release / 版本

- 当前版本 / Current release: **1.5.0**
- Android 应用 ID / Application ID: `dev.podcast.nativeapp`
- 版本代码 / Version code: `10500`
- 最低系统 / Minimum Android: Android 10 (API 29)
- 目标 SDK / Target SDK: 36
- [下载 APK / Download APK](https://github.com/stdinin/Castflow/releases/latest)
- 上游项目 / Upstream project: [lljszzc/Castflow](https://github.com/lljszzc/Castflow) (MIT License)

> [!IMPORTANT]
> **One-time upgrade note (from debug-signed `1.4.0-enhanced` to signed `1.5.0`) / 一次性升级提示（从 debug 签名 `1.4.0-enhanced` 升级至固定签名 `1.5.0`）：**
> Starting with **1.5.0**, official releases from `stdinin/Castflow` are signed with a fixed release keystore so future updates can overwrite cleanly in place. If you previously installed the debug-signed `1.4.0-enhanced` build, Android will block an in-place signature change: please **export your OPML backup first**, uninstall the debug-signed build once, install **1.5.0**, and re-import your OPML. All subsequent `1.5.0+` releases will update seamlessly.
>
> 从 **1.5.0** 起，`stdinin/Castflow` 正式发布包改用固定 Release 签名密钥，以便后续版本直接覆盖安装。如果您此前安装了 debug 签名的 `1.4.0-enhanced` 构建，Android 会阻止不同签名直接覆盖：请先**导出 OPML 备份**，卸载一次旧版后再安装 **1.5.0** 并重新导入 OPML；此后所有版本均可无缝覆盖升级。

## Features / 功能

| English | 中文 |
| --- | --- |
| Browse featured content, categories, charts, shows, and episodes, with horizontal shelves revealing part of the third card by default. | 浏览精选内容、分类、榜单、节目和单集，主页与新发现横向卡片默认露出第三项提示滑动。 |
| Search podcast shows and episodes with keyboard-confirmed submission, Shows / Episodes soft-glass tabs with independent pagination, search history, direct RSS/Atom URL detection, and a scroll-linked glass search bar. | 搜索播客节目和单集，支持键盘确认提交、“节目 / 单集”柔光玻璃分类切换与独立分页、搜索历史、RSS/Atom 链接自动识别，并随滚动平滑联动搜索栏。 |
| Full RSS 2.0 / Atom 1.0 / iTunes / Media RSS / Podcasting 2.0 subscriptions with XXE-safe XML parsing, Xiaoyuzhou RSS catalog fallback & alias identity preservation, and full historical episode archive retention across partial feed refreshes. | 完整支持 RSS 2.0 / Atom 1.0 / iTunes / Media RSS / Podcasting 2.0 订阅与防 XXE 安全解析，支持小宇宙 RSS 兜底与别名身份保留，并在增量刷新时完整保留历史单集归档。 |
| OPML 1.0 / 2.0 import and export preserving nested folder categories as tags, with per-feed import results and one-tap retry for failed feeds. | 支持 OPML 1.0 / 2.0 导入导出（保留嵌套目录作为分组标签），提供逐条导入结果反馈与失败源一键重试。 |
| Accountless local library (subscribe, follow, save episodes, playback history, offline downloads) that also blends seamlessly with Apple's official web login when signed in. | 免登录即可完整使用本机资料库（订阅、关注、收藏单集、播放历史与离线下载），登录 Apple 官方网页账号后可与云端资料库无缝融合。 |
| Organize shows with custom category tags, source/unplayed filters, multi-dimensional sorting, pinning, show-level search/filter/sort, and per-show settings (speed, intro/outro skip, audio overrides). | 支持节目分组标签、来源/未播筛选、多维排序、置顶、节目内单集搜索筛选与排序，以及单节目独立设置（倍速、片头/片尾跳过、音频增强覆盖）。 |
| Offline-first download playback and storage management with real-time progress, cancel/retry, played cleanup, auto-delete played (protecting saved episodes), and optional mobile-data restriction. | 离线优先下载播放与本机存储管理，支持实时进度、取消/重试、清理已播下载、播完自动删除（自动保护已收藏单集）及移动数据下载限制。 |
| Multi-source chapters (Podlove XML / Podcasting 2.0 JSON / Shownotes timestamps) with full-player chapter navigation and publisher notes. | 支持多源章节解析（Podlove XML / Podcasting 2.0 JSON / Shownotes 时间戳），播放器内提供章节切换与节目详情文字说明。 |
| Hardened background playback with 0.5×–3.0× fine speed, custom skip intervals, skip silence, vocal boost, PCM16 mono downmix, smart pause rewind, continuous play, sleep timer (end-of-episode, 10s fade-out, quick extend), queue management, network wake-lock & automatic drop recovery, and clock-skew-aware progress conflict resolution. | 强化后台播放与音频增强：支持 0.5×–3.0× 微调倍速、自定义快进快退步长、跳过静音、人声增强、PCM16 单声道混音、暂停智能回退、连续播放、睡眠定时（本集结束暂停、10 秒淡出、快速加时）、待播队列管理、网络唤醒与断网自动恢复，以及跨设备时钟偏差进度冲突处理。 |
| Split local library storage (`library-meta-v2.json` + per-show episode archives) with seamless v1 migration, O(1) lookup index, and coalesced history writes for large libraries. | 分片本机资料库存储（`library-meta-v2.json` + 分节目归档文件），支持 v1 无缝迁移、O(1) 内存索引与播放历史合并写入，适配大型订阅库。 |
| Open Search, Latest Episodes, and Recently Played from launcher shortcuts, with predictive back, responsive artwork sizing, slow marquee titles, and system / light / dark-gray / OLED-black themes. | 支持桌面快捷方式（搜索、最新单集、最近播放）、预测性返回、封面缩放、长标题慢速滚动，以及跟随系统 / 浅色 / 深灰 / OLED 纯黑主题。 |
| Integrated full-player subtitle mode showing publisher RSS transcripts by default with active-line follow and tap-to-seek, plus optional on-demand 8-language Moonshine on-device recognition. | 播放器内嵌字幕模式，默认显示发布方 RSS 原生字幕，支持高亮跟随与点按跳转，并可选按需下载 8 种语言 Moonshine 端侧识别模型。 |
| Check signed updates through the GitHub Releases API (`stdinin/Castflow`) with optional 48-hour startup checks and in-app download. | 通过 GitHub Releases API（`stdinin/Castflow`）检查签名更新，可选每 48 小时启动检测并支持应用内下载。 |

## Build / 构建

Requirements / 构建要求:

- JDK 17
- Android SDK Platform 36
- Android SDK Build-Tools 35.0.0

Set `JAVA_HOME` and `ANDROID_HOME`, or create an untracked
`android-client/local.properties` with `sdk.dir`.
设置 `JAVA_HOME` 和 `ANDROID_HOME`，或创建不提交到 Git 的
`android-client/local.properties` 并填写 `sdk.dir`。

```bash
cd android-client
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Windows:

```powershell
cd android-client
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

`assemblePerformance` builds a minified APK signed with the local debug key for
local profiling and R8 verification.
`assemblePerformance` 会生成经过 R8 压缩的 APK 并使用本机 debug key 签名，用于本机性能与混淆验证。

### Release Signing / 正式包签名

Signing keys are never committed to the repository. To build a fixed-key signed
release APK (`assembleRelease`), configure credentials via either:
仓库不包含任何签名密钥。构建固定密钥签名的正式版 APK（`assembleRelease`）可通过以下任一方式提供签名配置：

1. Environment variables / 环境变量:
   `CASTFLOW_KEYSTORE_FILE`, `CASTFLOW_KEYSTORE_PASSWORD`, `CASTFLOW_KEY_ALIAS`, `CASTFLOW_KEY_PASSWORD`
2. An untracked local file `android-client/keystore.properties` (generated interactively with `tools/setup_signing.sh`).
   不提交到 Git 的本机文件 `android-client/keystore.properties`（可运行 `tools/setup_signing.sh` 辅助生成并导出 CI 所需的 Base64 配置）。

Pass `-PrequireReleaseSigning=true` to fail the build instead of falling back to
debug signing (enforced in CI releases):
传入 `-PrequireReleaseSigning=true` 可在缺少正式签名配置时直接中止构建，避免回退为 debug 签名（CI 发布工作流已强制启用）：

```bash
cd android-client
./gradlew testDebugUnitTest lintDebug assembleRelease -PrequireReleaseSigning=true
```

## Development / 开发

The Android application is in `android-client`. Files under `verification/android`
are an old login prototype and are not part of the released application.
正式 Android 应用位于 `android-client`；`verification/android` 是旧的登录验证代码，
不属于当前应用。

To clone this repository and work from the `1.5.0` release:

```bash
git clone https://github.com/stdinin/Castflow.git
cd Castflow
git switch -c work-from-1.5 v1.5.0
```

Read these files before changing behavior:

- [Architecture / 架构](docs/ARCHITECTURE.md)
- [API notes / API 说明](docs/API.md)
- [Design and localization / 设计与本地化](docs/DESIGN.md)
- [Security / 安全](SECURITY.md)
- [Subtitles / 字幕](docs/SUBTITLES.md)
- [Agent handoff / Agent 交接](AGENTS.md)

Before pushing, inspect the staged files and run:

```bash
python tools/scan_secrets.py --staged
```

Android 17 cold-start and anomaly profiling uses a separate build:

```bash
cd android-client
./gradlew assembleProfileLab
```

The diagnostic package ID is `dev.podcast.nativeapp.profilelab`. Run it signed out
with test or public content. See [SECURITY.md](SECURITY.md) for the data-handling
boundaries.

Android 17 冷启动与异常诊断使用独立构建，包名为
`dev.podcast.nativeapp.profilelab`。应退出个人账号，只使用测试内容或公开内容。

## Privacy / 隐私

- Sign-in happens on Apple's HTTPS pages.
- Passwords, cookies, and `media-user-token` values are not sent to a
  developer-controlled backend.
- Application backup is disabled.
- Account credentials and private account responses must not be included in
  issues, pull requests, screenshots, logs, or test fixtures.
- Local tools, account captures, APKs, signing keys, and runtime databases are
  excluded from Git.

登录在 Apple 的 HTTPS 页面完成。密码、Cookie 和 `media-user-token` 不会发送到开发者
控制的后端。应用数据备份已关闭。不要把账号凭据或私人账户响应放进 issue、pull
request、截图、日志或测试数据。

## Limitations / 限制

The Apple Podcasts API used by the app is undocumented and can change. Publisher
transcripts depend on Podcasting 2.0 `podcast:transcript` data in each RSS feed and
may be absent. On-device recognition currently supports eight Moonshine streaming languages and cannot validate recognition quality or battery cost for every model/device combination. Each language uses separate quantized model files, only the selected model is loaded, and Tiny is the default; English, German, Spanish and Japanese also offer optional Small models. Unused decoder outputs are disabled and recognition runs single-threaded to limit CPU fan-out and peak native memory. The
app does not currently support paid or protected media, full channel pages, or
long-term authentication renewal. Automated builds and unit tests do not substitute
for real-device validation across all OEMs, Android versions, navigation modes, and
network conditions.

应用使用的 Apple Podcasts API 没有公开文档，可能随时变化。目前不支持付费或受保护
媒体、完整频道页面和长期登录续期。原生字幕依赖各节目的 Podcasting 2.0 RSS
`podcast:transcript` 数据，缺失时无法显示；端侧识别目前支持八种 Moonshine 流式语言；各语言使用独立的量化模型文件，识别时只加载所选模型，默认使用体积更小的 Tiny 模型；英语、德语、西班牙语和日语还可选 Small 模型。识别会关闭不需要的解码输出并限制为单线程，以减少 CPU 多核唤醒和原生内存峰值。自动化构建和单元测试无法替代在各类真机、系统版本、导航手势及网络环境下的实测验证。

This project is not affiliated with Apple, Xiaomi, or HyperOS. Podcast artwork and
media belong to their publishers and are loaded from external services.
本项目与 Apple、小米或 HyperOS 没有隶属关系。播客封面和音频归发布方所有。

## License / 许可证

This repository is a secondary development based on upstream
[lljszzc/Castflow](https://github.com/lljszzc/Castflow) under the MIT License.
Project code and original artwork use the MIT License. See [LICENSE](LICENSE) and
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

本仓库基于上游项目 [lljszzc/Castflow](https://github.com/lljszzc/Castflow) 在 MIT License
下进行二次开发与维护。项目代码和原创图像使用 MIT License。第三方说明见
[LICENSE](LICENSE) 与 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
