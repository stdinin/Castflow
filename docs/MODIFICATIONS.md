# Castflow 二次开发修改记录与验证报告

- **主工程基线**：`Castflow` v1.4.0（commit `151bbc9`，MIT License，`android-client`，`applicationId = "dev.podcast.nativeapp"`，`minSdk = 29`，`targetSdk = 36`）
- **参考来源**：`FocusPodcast` v2.8.5（commit `bf21b66`，GPL-3.0 License，**仅用于功能架构与交互逻辑研究，零代码/零资源/零文案复制**）
- **许可证合规**：所有新增模块均在 Castflow 工程内采用 Kotlin + Jetpack Compose + Media3 独立净室实现，仓库整体严格保持 MIT License，并在 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) 中明确声明未引入任何 GPL 代码或资产。

---

## 一、优先修复的现有易用性与稳定性问题

| 优先级 | 问题现象 | 根因 | 修复方案与涉及文件 |
|---|---|---|---|
| **P0** | 未登录 Apple 账户时，资料库所有页面几乎完全不可用 | `CastflowViewModel` 仅从 Apple API 拉取资料库数据 | 引入 `LocalPodcastStore` 与统一资料库聚合逻辑，未登录也可完整使用 RSS 订阅、本地关注/保存、播放历史与下载管理（`LocalPodcastStore.kt`、`CastflowViewModel.kt`、`MainActivity.kt`） |
| **P0** | 关注节目 / 保存单集 / 置顶按钮缺少实时选中态 | 按钮状态未绑定响应式状态流，重复点击无法直观反馈 | 新增 `isShowFollowed` / `isEpisodeSaved` / `toggleFollowShow` / `toggleSaveEpisode` 及响应式 `localRevision` / `effectiveLayoutRevision`（`CastflowViewModel.kt`、`MainActivity.kt`、`EpisodeDetails.kt`、`FullPlayer.kt`） |
| **P0** | 离线已下载单集播放时仍请求远端音频 | 播放入口直接取 `item.audio`，未先检索 `Downloads` 本地 URI | 在 `CastflowViewModel.resolveLocalOrRemoteAudio()` 中优先返回已完成的本地 `DownloadManager` 文件 URI，离线可直接起播（`Downloads.kt`、`CastflowViewModel.kt`、`MainActivity.kt`） |
| **P0** | 全屏播放器底部存在重复睡眠定时入口、倍速状态不统一 | `FullPlayer` 底栏多放了睡眠定时图标，倍速读取分散在 `library-layout` | 移除重复入口，重构底栏为「字幕 · 章节 · 睡眠定时（含倒计时）· 队列」，统一由 `PlaybackPreferences` + `PlaybackRuntimeState` 驱动（`FullPlayer.kt`、`PlaybackPreferences.kt`） |
| **P1** | RSS 单集打开详情/字幕时可能误请求 Apple Catalog API | 未区分 Apple 纯数字 ID 与本地 RSS ID | 新增 `isAppleCatalogId(id)` 守卫，`ProgressStore`、`SubtitleManager`、`SubtitleRepository`、`EpisodeDetails` 与 `CastflowViewModel` 仅对 Apple ID 触发 Apple 远端请求 |
| **P1** | `Downloads` 仅支持纯数字 Apple ID 作为文件名 | 原实现直接校验 `id.all(Char::isDigit)` | 新增 `downloadFileName(id)`，Apple ID 保持 `<id>.audio`，RSS ID 安全映射为 `ep_<24hex>.audio`（`Downloads.kt`） |
| **P1** | 播放队列重启恢复后丢失 `showId` / `feedUrl` / `chaptersUrl` | `playback-queue` 仅序列化了标题/作者/封面/URI | 新增 `buildPodcastMediaItem()` 与 `MediaItem.toPodcastItem()`，完整写入 `MediaMetadata.extras` 与持久化 JSON（`PlaybackService.kt`） |
| **P1** | `PlaybackService.checkpoint()` 在 IO 协程中访问 `player.currentPosition` 及自动切集未标记完播 | 跨线程访问 ExoPlayer 存在崩溃隐患；`MEDIA_ITEM_TRANSITION_REASON_AUTO` 未触发完播/自动删下载 | 在主线程先捕获 `currentPos`，追踪 `lastActiveMediaId` / `lastActiveDurationMs` 并在自动切集时正确标记完播与执行自动清理（`PlaybackService.kt`） |
| **P1** | 设置页和音频弹层开关仅右侧滑块可点、英文下拉菜单偶发换行 | `SettingsToggleRow` / `SheetToggleRow` 未绑定整行点击；`GlassMenu` 宽度上限 204dp 偏窄 | 开关行全行支持 `.glassTap` 切换；`GlassMenu` 宽度调至 `204..238.dp`；节目详情页筛选胶囊动态适配封面主色（`SettingsScreen.kt`、`PlayerEnhancementSheets.kt`、`GlassMenu.kt`、`PodcastManagementSheets.kt`、`MainActivity.kt`） |

---

## 二、参考 FocusPodcast 独立实现的新功能

### 1. RSS / Atom 订阅与本机资料库
- **`RssFeedParser.kt`**：独立实现 RSS 2.0、Atom 1.0、iTunes、Media RSS、Podcasting 2.0（`podcast:chapters` / `podcast:transcript`）及 Podlove Simple Chapters 解析；禁用 DOCTYPE 与外部实体（防 XXE）；支持 RFC 822 / ISO 8601 日期、多种时长格式解析及确定性 ID（`rss_*` / `rssep_*`）；内置公共 HTTPS 安全拉取器 `RssFeedHttp`。
- **`LocalPodcastStore.kt`**：基于 `AtomicFile` 原子读写的本机 JSON 资料库（`filesDir/local-library/library-v1.json`），存储 RSS 订阅与单集、内联章节、本地关注节目、本地保存单集、播放历史（上限 200）、单节目设置（分组标签、自定义倍速、跳片头/片尾、音频增强覆盖、默认筛选/排序）与搜索历史（上限 12）。
- **`PodcastManagementSheets.kt` (`SubscribeRssSheet`)**：延用 Castflow `SoftSheet` 柔光弹层风格，支持剪贴板 RSS 链接自动识别与粘贴、解析预览、节目分组标签选择与一键订阅；同时在搜索页输入 RSS/Atom 链接时自动展示「订阅此 RSS 源」快捷横幅。

### 2. OPML 1.0 / 2.0 导入导出
- **`OpmlCodec.kt`**：独立实现防 XXE 的 OPML 解析与标准 OPML 2.0 XML 导出；自动将嵌套 `<outline>` 目录映射为节目分组标签，按规范化 Feed URL 去重并安全转义 XML 特殊字符。
- **`PodcastManagementSheets.kt` (`OpmlImportSheet`)**：对接 Android SAF（`OpenDocument` / `CreateDocument`），支持勾选导入、全选/反选、并发抓取与实时成功/失败进度条展示，以及导出本机与 Apple 已知 Feed 的订阅列表。

### 3. 播客管理、分组标签、筛选与排序
- **`EpisodeOrganization.kt`**：纯函数引擎实现单集筛选（全部 / 未播放 / 播放中 / 已下载 / 已保存）、单集排序（最新发布 / 最早发布 / 时长最短 / 时长最长）、节目筛选（全部 / 有未播 / RSS 订阅 / Apple 关注）、节目排序（最近添加 / 最近更新 / 未播最多 / 名称排序）、分组标签过滤及剩余队列时长换算。
- **`LibraryPreferences.kt` & `MainActivity.kt`**：资料库概览新增快捷操作胶囊（订阅 RSS / 导入导出 OPML / 刷新订阅）；节目网格卡片新增未播角标、RSS 徽标与主分组标签；节目详情页新增单集内搜索框、筛选胶囊（自适应封面动态主题色）、排序切换与「节目设置」弹层（`ShowSettingsSheet`）。

### 4. 播放控制、章节、音频增强与队列
- **`PlaybackPreferences.kt` & `PlaybackService.kt`**：
  - 0.5×–3.0× 精细倍速（0.05× 步进，支持全局默认、单节目覆盖与临时仅本集生效）。
  - 自定义快退 / 快进时长（5–60 秒，全屏播放器与设置页同步显示）。
  - Media3 原生「跳过静音」(`skipSilenceEnabled`)、`LoudnessEnhancer` (+900 mB)「人声增强」、独立 PCM16 `MonoDownmixAudioProcessor`「单声道混音」。
  - 「暂停后智能回退」（暂停 1 分钟/1 小时/1 天以上分别自动回退 3s/10s/20s）与单节目「跳过片头 / 跳过片尾」自动化。
  - 「睡眠定时」支持分钟预设、本集结束时暂停、+5/+15 分钟延长及最后 10 秒平滑淡出音量。
- **`ChapterParser.kt` & `PlayerEnhancementSheets.kt`**：
  - 多源章节加载（Podlove XML -> Podcasting 2.0 JSON -> Shownotes 时间戳提取）与 LRU 缓存。
  - 全屏播放器新增 `PlaybackSpeedSheet`、`AudioEffectsSheet`、`SleepTimerSheet`、`ChaptersSheet`、`EnhancedQueueSheet` 五套原生 Castflow 柔光弹层；队列支持剩余时长显示、上移/下移/移至下一集/移除与清空后续；单集操作菜单支持「插播下一集」「稍后播放」「标为已播放/未播放」。

### 5. 下载管理与存储控制
- **`Downloads.kt` & `MainActivity.kt` & `SettingsScreen.kt`**：
  - 支持下载中实时百分比进度条、字节数展示、取消进行中下载、清理已播下载、清空全部下载与本机离线存储占用统计。
  - 下载页新增状态筛选胶囊（全部 / 下载中 / 已完成 / 失败）。
  - 设置页新增「播完自动删除下载」开关，自动跳过并保护用户已保存的单集。

---

## 三、文件变更清单

### 新增源码文件（8 个核心/UI 文件）
- `android-client/app/src/main/java/dev/podcast/nativeapp/RssFeedParser.kt`
- `android-client/app/src/main/java/dev/podcast/nativeapp/OpmlCodec.kt`
- `android-client/app/src/main/java/dev/podcast/nativeapp/ChapterParser.kt`
- `android-client/app/src/main/java/dev/podcast/nativeapp/PlaybackPreferences.kt`
- `android-client/app/src/main/java/dev/podcast/nativeapp/EpisodeOrganization.kt`
- `android-client/app/src/main/java/dev/podcast/nativeapp/LocalPodcastStore.kt`
- `android-client/app/src/main/java/dev/podcast/nativeapp/PlayerEnhancementSheets.kt`
- `android-client/app/src/main/java/dev/podcast/nativeapp/PodcastManagementSheets.kt`

### 修改源码与资源文件（20 个）
- 核心与服务：`Api.kt`、`CastflowGraph.kt`、`CastflowViewModel.kt`、`Downloads.kt`、`PageDiskCache.kt`、`PlaybackService.kt`、`ProgressStore.kt`、`SubtitleManager.kt`、`SubtitleRepository.kt`
- 界面与交互：`MainActivity.kt`、`FullPlayer.kt`、`EpisodeDetails.kt`、`LibraryPreferences.kt`、`SettingsScreen.kt`、`GlassMenu.kt`
- 国际化与构建：`UiStrings.kt`、`res/values/strings.xml`、`res/values-zh/strings.xml`、`res/values-b+zh+Hant/strings.xml`、`app/build.gradle.kts`

### 新增测试文件（7 个）
- 单元测试（6 个）：`RssFeedParserTest.kt`、`OpmlCodecTest.kt`、`ChapterParserTest.kt`、`LocalPodcastStoreTest.kt`、`PlaybackEnhancementsTest.kt`、`EpisodeOrganizationTest.kt`（并扩展 `GlassMenuTest.kt`）
- 仪器化 UI 测试（1 个）：`android-client/app/src/androidTest/java/dev/podcast/nativeapp/CastflowUiTest.kt`

### 文档文件（4 个）
- `docs/COMPARISON_AND_ROADMAP.md`（功能与架构差异对比及开发路线图）
- `docs/MODIFICATIONS.md`（本修改记录与测试报告）
- `CHANGELOG.md`（新增二次开发变更日志）
- `THIRD_PARTY_NOTICES.md`（明确 FocusPodcast GPL-3.0 仅作非引入参考）

---

## 四、编译、测试与验收结果

| 验证项 | 命令 / 环境 | 结果 |
|---|---|---|
| **Debug 单元测试** | `.\gradlew.bat testDebugUnitTest` | **通过**：共 28 个测试类、**138 项单元测试全部通过**（含 `UiStringsTest` 三语同步校验、原 22 组回归测试 + 新增 6 组核心测试），`:app:compileDebugKotlin` **0 警告** |
| **Android Lint 静态检查** | `.\gradlew.bat lintDebug` & `:app:lintVitalPerformance` | **通过**：0 Error |
| **Android 35 模拟器 Compose UI 测试** | `.\gradlew.bat connectedDebugAndroidTest`（AVD `PianjiVisual`, API 35 x86_64, 1080×2400） | **通过**：**6/6 UI 自动化测试通过**（覆盖主页/资料库导航、RSS/OPML 弹层开合、未登录本地 RSS 节目/详情/节目设置闭环、离线下载页、搜索识别 RSS URL 横幅、设置页开关持久化与 Apple 账户页回归） |
| **Debug APK 构建** | `.\gradlew.bat assembleDebug` | **通过**：`app-debug.apk`（124.87 MB） |
| **R8 混淆优化 APK 构建与实装冒烟** | `.\gradlew.bat assemblePerformance` + `adb install` on Android 35 AVD | **通过**：`app-performance.apk`（54.71 MB，开启 `isMinifyEnabled` + `isShrinkResources`），实装冷启动 1.47s，遍历主页/资料库/毛玻璃菜单/节目详情页 **0 崩溃（`AndroidRuntime:E` 为空）** |
| **视觉验收（浅色 / 深色）** | 模拟器 `screencap` 实机截屏逐页人工核验 | **通过**：主页、资料库、RSS/OPML 柔光弹层、下载管理、毛玻璃菜单、设置页与动态配色节目详情页均延续 Castflow Apple Podcasts 风格，无 Material 默认弹窗突兀感、无截断重叠 |
| **敏感信息扫描** | `python tools/scan_secrets.py --all` | **通过**：扫描 138 个文件，**0 findings** |

---

## 五、交付 APK 产物

> 注：按 `AGENTS.md` 安全规范，APK 与 `local.properties` 保持未提交状态，不入库 Git。

1. **推荐日常安装版（R8 混淆 + 资源压缩，Debug 签名可直接侧载）**
   - 路径：`android-client/app/build/outputs/apk/performance/app-performance.apk`
   - 包名与版本：`dev.podcast.nativeapp` / `versionName = 1.4.0`（`versionCode = 10400`）
   - 大小：`54.71 MB`（`57,363,814` bytes）
   - SHA-256：`49AC7B35626DA34DC1876A5BAFD4407D870BC209B94DDB8349F12DF7BD526A68`
2. **调试版（未混淆，便于开发调试与日志排查）**
   - 路径：`android-client/app/build/outputs/apk/debug/app-debug.apk`
   - 大小：`124.87 MB`（`130,935,939` bytes）
   - SHA-256：`3A2401BA6BCA8D049BD1090BB7389905B0E908C40FAA3420BB13D69E448C5B25`
