# Castflow 与 FocusPodcast 深度对比分析及二次开发架构方案

> **分析基准**
> - **主工程**：Castflow `v1.4.0`（commit `151bbc9`，应用 ID `dev.podcast.nativeapp`，MIT License）
> - **参考工程**：FocusPodcast `v2.8.5`（commit `bf21b66`，基于 AntennaPod 架构演化，GPL-3.0 License）
> - **合规声明**：本文档及后续二次开发严格遵守 MIT 与 GPL-3.0 许可证边界。FocusPodcast 仅作为功能体系、交互模式与用户场景的调研参考，**不复制、不引入任何 FocusPodcast 源码、资源文件或 GPL 依赖**；所有新增能力均在 Castflow 主工程内以 Kotlin / Jetpack Compose / AndroidX Media3 独立实现，保持项目 MIT 许可兼容性。

---

## 一、项目基础画像与技术栈对比

| 维度 | Castflow (v1.4.0) | FocusPodcast (v2.8.5) | 差异与结论 |
| --- | --- | --- | --- |
| **设计语言** | Apple Podcasts 极简美学 + 能力分级柔光玻璃（Haze RenderEffect + AGSL Fresnel）+ 三套固定主题（浅色/深灰/OLED纯黑） | Material Design 3 + 抽屉导航 + RetroMusic 多套播放页主题 + 动态取色 | **必须完整保留 Castflow 视觉语言**，所有新增功能采用 `CastflowTokens` / `Glass` / `SoftSheet` / `SoftOptions` / `GlassMenu` 体系 |
| **UI 技术栈** | 纯 Jetpack Compose + Material3 (仅底座组件) + Haze + Coil + Palette KTX | 传统 Android View / XML + Fragment + ViewPager2 + RecyclerView + ButterKnife + Glide | Castflow 技术栈更现代、代码更精炼（39 个源码文件），易于模块化演进 |
| **媒体播放引擎** | AndroidX Media3 (`ExoPlayer 1.11.1` + `MediaSessionService`) | 旧版 ExoPlayer `2.15.1` + `MediaBrowserServiceCompat` + Chromecast | Castflow 的 Media3 底座更新、更现代；可在其上直接扩展音效、跳静音、定时与章节能力 |
| **异步与架构** | Kotlin Coroutines + `StateFlow` / `SharedFlow` + `CastflowViewModel` + `CastflowGraph` | RxJava 2 + GreenRobot EventBus + WorkManager + 多模块（20 个子模块） | 延续 Castflow 轻量协程 + StateFlow 架构，避免引入重型依赖 |
| **数据与来源** | 强依赖 Apple Podcasts 未公开 Web API（`amp-api.podcasts.apple.com`）；无独立 RSS 订阅库 | 本地 SQLite 数据库（7 张表）+ 完整 RSS 2.0 / Atom 1.0 解析 + OPML + 本地文件夹 + gPodder/Nextcloud | **最大短板**：Castflow 未登录 Apple 账号时资料库几乎不可用，且无法订阅任意 RSS/OPML 播客 |
| **特色优势** | Apple 账号同步、原生 Podcasting 2.0 字幕 + Moonshine 端侧离线字幕识别、精致一镜到底播放页动画、GitHub Releases 签名更新 | 完整播客管理（RSS/OPML/分组/筛选/排序）、深度播放控制（音效/跳静音/人声增强/跳过片头片尾/章节/丰富睡眠定时）、完善下载管理与自动清理 | 结合两者优势：以 Castflow 的现代底座与 Apple 风格为体，补齐 FocusPodcast 的专业播客管理与播放效率能力 |
| **许可证** | **MIT License** | **GPL-3.0**（含部分继承自 AntennaPod 的 MIT 组件） | 严格净室独立实现，维护 `THIRD_PARTY_NOTICES.md`，零 GPL 代码污染 |

---

## 二、核心维度逐项差异对比

### 2.1 页面结构与导航流程

| 页面 / 入口 | Castflow 现状 | FocusPodcast 参考能力 | 差距与改造策略 |
| --- | --- | --- | --- |
| **主导航** | 底部悬浮玻璃 4 Tab：`主页`、`新发现`、`资料库`、`搜索`（滚动自动收缩为胶囊）+ 右上角玻璃更多按钮 | 左侧抽屉导航（订阅/单集/队列/收藏/下载/历史/发现/分组树）+ 底部常驻迷你播放器 | 保留 Castflow 4 Tab 与悬浮玻璃底栏；在 `资料库`、右上角菜单与 `搜索` 中优雅融合 RSS 订阅、OPML、分组与队列入口 |
| **主页 / 新发现** | Apple 编辑精选、新单集、继续播放、最近播放、热门榜单（横向三卡露出设计） | iTunes 分类榜单、国家切换、发现页直达 OPML 与本地文件夹 | 保留 Apple 精选与榜单；未登录时在主页融入本地 RSS「最新单集」与「继续播放」，让未登录用户也能立即使用 |
| **资料库** | 仅展示置顶节目、5 个分类入口（`节目`/`已保存`/`最新单集`/`最近播放`/`下载`）和 Apple 关注的「最近添加」；**未登录时除下载外几乎为空** | 完整本地订阅网格、分组/标签筛选、订阅排序/过滤、单集筛选、收藏、播放历史、收听统计 | **重点改造**：资料库融合 Apple 账号数据与本地 RSS 订阅库；新增分组标签条、订阅排序/过滤、本地保存与播放历史、快速添加 RSS 与 OPML 入口 |
| **节目详情页** | 动态封面取色背景、播放最新单集、简介展开、单集列表；**存在关注/取消关注按钮同时显示且无状态反馈的问题** | 模糊头图、明确订阅状态切换、单集搜索/筛选/排序、多选批量操作、每档节目独立设置（倍速/跳片头片尾/音效/自动下载/标签） | 修复关注/置顶实时状态反馈；新增节目内单集搜索、筛选（全部/未播/已下载）、排序（最新/最早/时长）、全部标为已播、单节目专属设置面板（SoftSheet） |
| **单集详情页** | `EpisodeDetails` BottomSheet，固定请求 Apple `api.episode(id)`；**非数字 ID（RSS 单集）会报错**；操作按钮拥挤且无状态 | 横向滑动切换上下单集、可点击时间轴跳转的 Shownotes、独立章节 Tab、清晰下载/队列/收藏状态 | 支持 RSS 与 Apple 双源单集详情；Shownotes 时间码可点击直接跳转播放；展示章节列表；按钮状态化（已保存/已下载/已在队列）并支持「插播下一集」与分享任意链接 |
| **搜索页** | 柔光玻璃联动搜索框 + 分类卡片 + 节目/单集双 Tab 独立分页；**无搜索历史、无法直接粘贴 RSS URL** | 剪贴板 URL 自动识别、搜索历史标签、多引擎播客/单集搜索、本地订阅与单集搜索 | 保留搜索栏联动动效；新增可清除的本地搜索历史胶囊；输入框识别 `http(s)://` 自动浮现「订阅 RSS 源」玻璃操作卡片；支持搜索结果一键本地订阅或解析 RSS |
| **完整播放器** | 封面呼吸缩放、连续进度条、慢速跑马灯标题、内嵌字幕模式；**存在重复的睡眠定时按钮（出现两次）、倍速按钮不显示当前倍速、无章节、无音效、无定时倒计时** | 丰富播放控制：精确倍速滑块与预设、自定义快进/快退秒数、跳过静音、人声增强、单声道、暂停后智能回退、章节切换与列表、倒计时睡眠定时（支持延长/本集结束）、驱动模式 | **重点打磨**：移除重复睡眠按钮；倍速按钮实时显示当前倍率（如 `1.25×`）并支持 0.5×~3.0× 精调；新增音效面板（跳过静音/人声增强/单声道/跳过片头片尾）；新增章节视图与跳转；升级睡眠定时（实时倒计时、延长、本集结束、淡出暂停）；自定义快进/快退时长 |
| **待播队列** | 简易 `SoftSheet` 列表，仅展示标题、上移与移除；**无封面、无当前播放标识、无下移/清空/插播下一集、无总剩余时长** | 队列总集数与速度修正后总剩余时长、拖拽排序、插播下一集/队尾、锁定队列、排序、清空 | 升级为 Apple 风格精致队列面板：显示队列总数与倍速修正总剩余时长、当前播放高亮、封面缩略图、上移/下移/移除、清空队列、一键移除已播；列表操作同时支持「插播下一集」与「加入队尾」 |
| **下载管理** | 仅在 `资料库 -> 下载` 中平铺列表；**`Downloads.enqueue` 强制要求纯数字 ID（RSS 崩溃）；播放时未自动命中本地已下载文件；无存储占用统计、无取消/批量清理、无播完自动删除** | 分页区分「已完成」与「下载中/日志」、实时字节进度、取消/重试、磁盘空间与缓存上限管理、播完自动删除、收藏保护 | 解除纯数字 ID 限制兼容 RSS 与 Apple 单集；播放前自动优先使用本地离线文件；下载页新增分类过滤（全部/下载中/已完成/失败）、存储占用统计、取消下载、清除已播下载/全部清理，并在设置支持「播放完成后自动删除」 |

### 2.2 数据管理与持久化对比

| 能力 | Castflow 现状 | FocusPodcast 参考能力 | 改造方案 |
| --- | --- | --- | --- |
| **订阅存储** | 无本地订阅库，依赖 Apple `/v1/me/library/podcasts` + `PageDiskCache`（7天过期缓存） | SQLite `feeds` / `episodes` / `medias` / `favorites` / `playlist` / `chapters` 持久存储 | 新增轻量化、原子写入的本地存储层 `LocalPodcastStore`（JSON 原子文件持久化，零重型 DB 迁移风险、支持纯 JVM 单元测试），统一管理 RSS 订阅、本地保存单集、本地播放历史、每节目偏好（`ShowPreferences`）与分组标签 |
| **进度与状态** | `ProgressStore` 仅允许数字 ID，离线未登录时无法标记已播/未播 | 本地持久化 `position` / `duration` / `lastPlayedTime` / `played` 状态 | 扩展 `ProgressStore` 支持任意单集 ID（RSS + Apple）的本地进度、已播状态与最近播放时间戳；Apple 远端同步仅对已登录且纯数字 ID 触发，完全不破坏原有同步逻辑 |
| **OPML 导入导出** | 无 | 支持 OPML 2.0 读写、勾选导入、SAF 导出与分享 | 独立实现 `OpmlCodec`（支持 OPML 1.0/2.0 嵌套目录映射为分组标签）+ SAF 导入预览面板 + 一键导出分享 |
| **队列恢复** | `PlaybackService` 仅保存 `id/uri/title/author/artwork`，重启后丢失 `showId/feedUrl/guid/duration`，导致字幕与跳转节目失效 | 完整 `playlist` 表关联全部 `FeedItem` 元数据 | 扩展队列快照 JSON 持久化完整单集元数据（向后兼容旧版队列数据） |

---

## 三、现存易用性问题清单（优先解决 — 对应要求 4）

1. **[P0] 全屏播放器重复按钮与状态不可见**：`FullPlayer.kt` 第 575 行与第 613 行出现两个完全相同的睡眠定时图标；倍速按钮固定显示“倍速”不显示当前倍率；睡眠定时开启后无倒计时反馈。
2. **[P0] 未登录用户资料库不可用**：未登录 Apple 账号时，点击资料库任何非下载分类仅提示登录，无法维护本地订阅、保存单集、最新单集和最近播放记录。
3. **[P0] 播放已下载单集仍走在线流媒体**：`MainActivity.play()` 未查询本地已完成下载文件，离线场景下无法自动无缝切换本地音频播放。
4. **[P0] 节目详情与单集操作缺少状态反馈**：节目详情同时渲染「关注」与「取消关注」；置顶图标点击后未立即刷新；单集菜单同时列出「保存单集」与「取消保存」；播放器收藏按钮永远为空心星。
5. **[P0] 单集列表缺少关键信息与整理工具**：单集行仅显示标题和作者，缺少发布日期、时长、播放进度条、已播/已下载标记；节目详情内无法搜索、筛选或排序单集。
6. **[P0] 下载模块与进度存储对非数字 ID 报错**：`Downloads.enqueue` 与 `PlaybackService` 正则限定 `\d+`，导致 RSS 单集无法下载、无法记录本地进度、无法打开单集详情。
7. **[P1] 待播队列交互弱**：缺少封面、当前播放指示、下移、清空队列、总剩余时长及「插播下一集」能力。
8. **[P1] 队列恢复丢失元数据**：重启应用恢复上次播放后，因队列未存 `feedUrl`/`showId`/`duration`/`guid`，原生字幕和节目关联失效。

---

## 四、二次开发总体架构与分阶段计划

### 核心设计原则
- **唯一主工程**：所有改造均在 `Castflow/android-client` 内增量演进，保留 `applicationId = "dev.podcast.nativeapp"`、`minSdk = 29`、`targetSdk = 36`。
- **零破坏 Apple 账号链路**：保留 `AccountScreen.kt` 官方 HTTPS WebView 登录、`CookieManager` 凭据隔离、`Api.kt` 全部 Apple 接口与 401 串行刷新机制、Moonshine 端侧字幕与 GitHub Releases 更新器。
- **100% 延续 Castflow 视觉规范**：所有新增界面（RSS 订阅面板、OPML 导入导出面板、节目设置面板、音效与倍速面板、章节面板、升级版队列与下载管理）全部复用 `CastflowTokens`、`Glass`、`SoftSheet`、`SoftDialog`、`SoftOptions`、`GlassMenu`、`GlassToggle`、`SoftSegmentedControl` 与三套固定配色，**绝不引入 Material 默认弹窗、FAB 或侧滑抽屉**。
- **双语资源严格同步**：所有新增中文界面文案与错误提示同步写入 `UiStrings.kt`、`values/strings.xml`、`values-zh/strings.xml` 与 `values-b+zh+Hant/strings.xml`，持续通过 `UiStringsTest` 强制校验。

### 新增与演进模块规划

| 模块 / 文件 | 职责说明 | 独立净室实现要点 |
| --- | --- | --- |
| `RssFeedParser.kt` | RSS 2.0 / Atom 1.0 / iTunes / Podcasting 2.0 解析器 | 基于安全配置 `DocumentBuilderFactory`（防 XXE），提取节目信息、单集音频、发布时间、时长、描述、`podcast:transcript`、Podlove 章节与 `podcast:chapters` URL |
| `ChapterParser.kt` | 章节解析与合并引擎 | 解析 Podcasting 2.0 JSON 章节、Podlove XML 章节及单集简介时间码（`HH:MM:SS` / `MM:SS`）自动提取章节 |
| `OpmlCodec.kt` | OPML 1.0/2.0 导入解析与导出生成 | 支持嵌套 `<outline>` 分组自动识别为播客标签，UTF-8 安全转义与去重 |
| `LocalPodcastStore.kt` | 本地播客订阅、分组、单集缓存、本地收藏、历史与节目级设置仓库 | 原子文件写入（`AtomicFile`），管理 `RssSubscription`、`ShowSettings`（独立倍速/跳片头片尾/音效/自动下载/分组标签）、本地收藏与播放历史 |
| `PlaybackPreferences.kt` | 播放与音频增强配置管理 | 自定义快进/快退秒数、全局倍速与预设、跳过静音、人声增强、单声道、暂停后智能回退、播完自动删除下载、自动刷新间隔 |
| `PlaybackService.kt`（增强） | Media3 播放引擎升级 | 集成跳过静音（ExoPlayer 原生）、人声增强（`LoudnessEnhancer`）、单声道混音（Media3 `ChannelMixingAudioProcessor`）、暂停后智能回退、跳过片头/片尾、倒计时睡眠定时（支持延长与本集结束 + 10 秒音量淡出）、播完自动删除下载与完整队列元数据持久化 |
| `Downloads.kt`（增强） | 下载与离线存储管理升级 | 支持 RSS 与 Apple 任意 ID、播放优先命中本地文件、取消下载、批量清理（清除已播/全部清除）、下载状态统计与已用存储空间计算 |
| `PodcastManagementSheets.kt` | Castflow 风格播客管理 UI 组件 | RSS URL 订阅（剪贴板检测 + 实时预览）、OPML 导入勾选面板与导出分享、节目专属设置面板、分组标签编辑面板、筛选排序弹窗 |
| `PlayerEnhancementSheets.kt` | Castflow 风格播放控制 UI 组件 | 精细倍速滑块与预设面板、音效面板（跳过静音/人声增强/单声道/快进快退设置）、增强睡眠定时面板（倒计时/+5/+10/本集结束）、章节列表面板、升级版待播队列面板 |
| `CastflowViewModel.kt` / `MainActivity.kt` / `FullPlayer.kt` / `SettingsScreen.kt` / `EpisodeDetails.kt` / `LibraryPreferences.kt` | 现有界面融合与易用性修复 | 无缝合并 Apple 与本地 RSS 数据源、修复全部 P0/P1 易用性问题、补充单集元数据与进度条、完善搜索历史与 RSS URL 直达、扩展设置页分组卡片 |

### 测试与验收策略
1. **单元测试（JVM）**：保留原有 22 组测试全部通过，新增覆盖 `RssFeedParserTest`、`OpmlCodecTest`、`ChapterParserTest`、`LocalPodcastStoreTest`、`PlaybackEnhancementsTest`、`DownloadsEnhancedTest`、`EpisodeFilterSortTest` 等完整单元测试，并确保 `UiStringsTest` 100% 绿灯。
2. **静态检查**：`lintDebug` 零错误、无新增严重告警；运行 `python tools/scan_secrets.py --all` 确保零凭据泄漏。
3. **Android 模拟器 UI 与回归测试**：启动本地 Android AVD 模拟器，安装构建产物 APK，运行 `connectedDebugAndroidTest` Compose UI 测试，验证主导航、资料库、RSS 订阅面板、OPML 面板、搜索历史与 URL 识别、设置页面、播放器交互等核心链路并截取运行实机/模拟器界面复核视觉一致性。
4. **交付产物**：生成可安装 Debug APK 与压缩优化 Performance APK（保持 `dev.podcast.nativeapp`），完善 `CHANGELOG.md`、`docs/MODIFICATIONS.md`、`docs/COMPARISON_AND_ROADMAP.md` 与 `THIRD_PARTY_NOTICES.md`。
