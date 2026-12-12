package dev.podcast.nativeapp
import androidx.core.net.toUri

import androidx.core.content.edit

import android.content.ComponentName
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import android.os.Bundle
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.lazy.rememberLazyListState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val castflowViewModel: CastflowViewModel by viewModels()
    private var playerRequest by mutableIntStateOf(0)
    private var shortcutRequest by mutableIntStateOf(0)
    private var shortcutDestination by mutableStateOf<ShortcutDestination?>(null)
    private fun acceptIntent(intent: android.content.Intent) {
        if(intent.action == "dev.podcast.OPEN_PLAYER") playerRequest++
        ShortcutDestination.fromAction(intent.action)?.let {
            shortcutDestination = it
            shortcutRequest++
        }
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptIntent(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) acceptIntent(intent)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT))
        AppUpdater.get(applicationContext).initializeOnColdStart()
        setContent {
            val context = LocalContext.current
            val themePreferences = remember { ThemePreferences(context.applicationContext) }
            var themeSelection by remember { mutableStateOf(themePreferences.read()) }
            var renderedThemeSelection by remember { mutableStateOf(themeSelection) }
            val systemIsDark = androidx.compose.foundation.isSystemInDarkTheme()
            val scope = rememberCoroutineScope()
            val wipeProgress = remember { Animatable(1f) }
            val wipeFade = remember { Animatable(1f) }
            var wipeColor by remember { mutableStateOf<Color?>(null) }
            var wipeAccent by remember { mutableStateOf<Color?>(null) }
            var wipeIsDark by remember { mutableStateOf<Boolean?>(null) }
            var wipeJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
            CastflowTheme(renderedThemeSelection) {
                Box(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalGlassState provides remember { HazeState() }) {
                        PodcastApp(
                            viewModel = castflowViewModel,
                            playerRequest,
                            shortcutDestination,
                            shortcutRequest,
                            themeSelection,
                            onThemeSelection = { next ->
                                if (next != themeSelection && wipeColor == null) {
                                    val nextColors = themeColorsFor(next, systemIsDark)
                                    wipeJob?.cancel()
                                    wipeJob = scope.launch {
                                        wipeProgress.snapTo(0f)
                                        wipeFade.snapTo(1f)
                                        wipeColor = nextColors.background
                                        wipeAccent = nextColors.accent
                                        wipeIsDark = nextColors.isDark
                                        themeSelection = next
                                        themePreferences.write(next)
                                        wipeProgress.animateTo(1f, MotionTokens.themeWipe())
                                        renderedThemeSelection = next
                                        delay(32)
                                        wipeFade.animateTo(0f, MotionTokens.themeWipeFade())
                                        wipeColor = null
                                        wipeAccent = null
                                        wipeIsDark = null
                                    }
                                }
                            },
                            systemBarDarkOverride = wipeIsDark
                        )
                    }
                    wipeColor?.let { incoming ->
                        ThemeWipeOverlay(
                            incomingColor = incoming,
                            accentColor = wipeAccent ?: incoming,
                            progress = wipeProgress.value,
                            opacity = wipeFade.value
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        castflowViewModel.setForeground(true)
    }

    override fun onStop() {
        castflowViewModel.setForeground(false)
        super.onStop()
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PodcastApp(
    viewModel: CastflowViewModel,
    playerRequest: Int = 0,
    shortcutDestination: ShortcutDestination? = null,
    shortcutRequest: Int = 0,
    themeSelection: ThemeSelection = ThemeSelection(),
    onThemeSelection: (ThemeSelection) -> Unit = {},
    systemBarDarkOverride: Boolean? = null
) {
    val context = LocalContext.current
    val colors = CastflowTokens.colors
    val scope = rememberCoroutineScope()
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val api = viewModel.api
    val appUpdater = remember { AppUpdater.get(context.applicationContext) }
    var compact by remember { mutableStateOf(false) }
    val gestureThreshold = with(LocalDensity.current) { 18.dp.toPx() }
    val progress = viewModel.progress
    val libraryPreferences = viewModel.libraryPreferences
    val signedIn = uiState.signedIn
    val tab = uiState.tab
    val section = uiState.section
    var autoCheckUpdates by remember {
        mutableStateOf(appUpdater.autoCheckUpdatesEnabled)
    }
    var layoutRevision by remember { mutableIntStateOf(0) }
    val libraryRevision by viewModel.libraryRevision.collectAsStateWithLifecycle()
    val localRevision by viewModel.localStore.revision.collectAsStateWithLifecycle()
    val progressRevision by viewModel.progress.revision.collectAsStateWithLifecycle()
    val downloadEntries by viewModel.downloadEntries.collectAsStateWithLifecycle()
    val downloadStorageBytes by viewModel.downloadStorageBytes.collectAsStateWithLifecycle()
    val appleFollowedIds by viewModel.appleFollowedShowIds.collectAsStateWithLifecycle()
    val appleSavedIds by viewModel.appleSavedEpisodeIds.collectAsStateWithLifecycle()
    val rssPreview by viewModel.rssPreview.collectAsStateWithLifecycle()
    val opmlImport by viewModel.opmlImport.collectAsStateWithLifecycle()
    val refreshingRss by viewModel.refreshingRss.collectAsStateWithLifecycle()
    val playbackSettings by viewModel.playbackPreferences.state.collectAsStateWithLifecycle()
    val activeSpeed by PlaybackRuntimeState.activeSpeed.collectAsStateWithLifecycle()
    val localSnapshot = remember(localRevision) { viewModel.localStore.current() }
    val progressMap = remember(progressRevision) { viewModel.progress.allProgress() }
    val downloadedIds = remember(downloadEntries) {
        downloadEntries.filterValues { it.completed }.keys
    }
    val playedIds = remember(progressMap) {
        progressMap.filterValues { it.completed }.keys
    }
    val allSavedIds = remember(localRevision, appleSavedIds) {
        localSnapshot.localSavedEpisodes.map { it.id }.toSet() + appleSavedIds
    }
    val allTags = remember(localRevision) { viewModel.localStore.allTags() }
    val tagsByShowId = remember(localRevision) { viewModel.localStore.tagsByShowId() }
    val unplayedCountByShowId = remember(localRevision, progressRevision) {
        localSnapshot.rssSubscriptions.associate { sub ->
            sub.show.id to sub.episodes.count { ep -> progressMap[ep.id]?.completed != true }
        }
    }
    val latestEpisodeMsByShowId = remember(localRevision) { viewModel.localStore.latestEpisodeMsByShowId() }
    val effectiveLayoutRevision = layoutRevision + libraryRevision
    var menu by remember { mutableStateOf(false) }
    var menuAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var editor by remember { mutableStateOf<String?>(null) }
    var appSettings by remember { mutableStateOf(false) }
    var updateDialog by remember { mutableStateOf(false) }
    var updateGlassState by remember { mutableStateOf<HazeState?>(null) }
    var rssSheetInitialUrl by remember { mutableStateOf<String?>(null) }
    var opmlSheet by remember { mutableStateOf(false) }
    var showSettingsTarget by remember { mutableStateOf<PodcastItem?>(null) }
    var selectedLibraryTag by remember { mutableStateOf("") }
    var downloadFilter by remember { mutableStateOf(DownloadFilterMode.ALL) }
    var showEpisodeSearch by remember { mutableStateOf(false) }
    var episodeSearchQuery by remember { mutableStateOf("") }
    var episodeFilterOverride by remember { mutableStateOf<EpisodeFilterMode?>(null) }
    var episodeSortOverride by remember { mutableStateOf<EpisodeSortOrder?>(null) }
    val query = uiState.query
    val submittedQuery = uiState.submittedQuery
    val searchCategory = uiState.searchCategory
    val detail = uiState.detail
    var showDescription by remember(detail) { mutableStateOf(detail?.description.orEmpty()) }
    LaunchedEffect(detail) {
        // The catalog listing used by OPML imports only includes a link to the show.
        if (detail != null && detail.description.isBlank()) {
            val id = catalogShowId(detail) ?: return@LaunchedEffect
            try {
                showDescription = api.podcast(id).description
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            }
        }
    }
    var episodeInfo by remember { mutableStateOf<PodcastItem?>(null) }
    val rows = uiState.rows
    val shelves = uiState.shelves
    val categories = uiState.categories
    val browseCategory = uiState.browseCategory
    val homeWarning = uiState.homeWarning
    val loading = uiState.loading
    val error = uiState.error
    var auth by remember { mutableStateOf(false) }
    var miniPlayerBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var miniPlayerCoverBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val playerExpandProgress = remember { mutableFloatStateOf(0f) }
    var fullPlayer by remember { mutableStateOf(false) }
    LaunchedEffect(fullPlayer) {
        val activity = context as? android.app.Activity ?: return@LaunchedEffect
        val attributes = activity.window.attributes
        attributes.preferredRefreshRate = if (fullPlayer) 120f else 0f
        activity.window.attributes = attributes
    }
    LaunchedEffect(playerRequest) {
        if (playerRequest > 0 && !fullPlayer) {
            playerExpandProgress.floatValue = 0f
            fullPlayer = true
        }
    }
    LaunchedEffect(detail?.id) {
        compact = detail != null
        showEpisodeSearch = false
        episodeSearchQuery = ""
        episodeFilterOverride = null
        episodeSortOverride = null
    }
    LaunchedEffect(shortcutRequest) {
        if(shortcutRequest > 0) shortcutDestination?.let { destination ->
            auth = false
            playerExpandProgress.floatValue = 0f
            fullPlayer = false
            episodeInfo = null
            viewModel.applyShortcut(destination)
        }
    }
    val playerCoversBars = remember { mutableStateOf(false) }
    var queue by remember { mutableStateOf(false) }
    var queueRefresh by remember { mutableIntStateOf(0) }
    var current by remember { mutableStateOf<PodcastItem?>(null) }
    var player by remember { mutableStateOf<MediaController?>(null) }
    val snackbar = remember { SnackbarHostState() }
    suspend fun SnackbarHostState.showLocalizedSnackbar(message: String) = showSnackbar(uiText(message,context))
    val opmlOpenLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.readBytes().toString(Charsets.UTF_8)
                    } ?: error("无法读取所选文件")
                }
            }.onSuccess { xml ->
                viewModel.loadOpmlText(xml)
                opmlSheet = true
            }.onFailure { err ->
                snackbar.showLocalizedSnackbar(err.message ?: "无法读取所选文件")
            }
        }
    }
    val opmlExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/xml")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val xml = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { viewModel.buildOpmlExportXml() }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(xml.toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入导出文件")
                }
            }.onSuccess {
                snackbar.showLocalizedSnackbar("已导出 OPML")
            }.onFailure { err ->
                snackbar.showLocalizedSnackbar(err.message ?: "OPML 导出失败")
            }
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message -> snackbar.showLocalizedSnackbar(message) }
    }
    var pendingPlayback by remember { mutableStateOf<PodcastItem?>(null) }
    val playbackRequests = viewModel.playbackRequest
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    fun syncController(p: Player?) {
        playing = p != null && p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playerError == null
        buffering = p != null && p.playWhenReady && p.playbackState == Player.STATE_BUFFERING
        val media = p?.currentMediaItem
        if (media == null) current = null
        else if (current?.id != media.mediaId) {
            val fromMedia = media.toPodcastItem(p.duration.coerceAtLeast(0))
            val localMatch = viewModel.localStore.findEpisode(media.mediaId)
            current = if (localMatch != null) mergeEpisodeMetadata(fromMedia, localMatch) else fromMedia
        }
    }
    DisposableEffect(player) {
        val controller = player
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onEvents(p: androidx.media3.common.Player, events: androidx.media3.common.Player.Events) {
                syncController(p)
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) queueRefresh++
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                buffering = false; playing = false
                scope.launch { snackbar.showLocalizedSnackbar("音频加载失败，请重试") }
            }
        }
        syncController(controller)
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }
    val playbackLoading = pendingPlayback != null || buffering
    BackHandler(enabled = (browseCategory != null || detail != null || tab == "排行榜" || (tab == "资料库" && section != "概览")) && !auth && !fullPlayer) { viewModel.back() }
    val detailColors = rememberArtworkColors(detail?.artwork ?: "")
    val usesArtworkPage = detail != null && !colors.isDark
    val bg by animateColorAsState(if (usesArtworkPage) detailColors.background else colors.background, label = "coverBackground")
    val ink = if (usesArtworkPage) detailColors.foreground else colors.text
    val secondaryInk = if (usesArtworkPage) detailColors.secondary else colors.secondaryText
    val pageMotionKey = NavigationMotionKey(
        tab,
        section,
        browseCategory?.id,
        detail?.id,
        searchCategory.takeIf {
            tab == "搜索" &&
                submittedQuery.isNotBlank() &&
                detail == null &&
                browseCategory == null
        }
    )
    val pageRootKey = pageRootKey(
        language = contentLanguage(),
        tab = tab,
        section = section,
        detailId = detail?.id,
        browseCategoryId = browseCategory?.id,
        searchCategory = searchCategory,
        submittedQuery = submittedQuery
    )
    val pageKey = pageKey(pageRootKey, uiState)
    val searchRoot = if (tab == "搜索" && detail == null && browseCategory == null) pageRootKey else null
    val pageReady = uiState.pageKey == pageKey
    val pageRows = if (pageReady) rows else emptyList()
    val pageShelves = if (pageReady) shelves else emptyList()
    val pageCategories = if (pageReady) categories else emptyList()
    val pageHomeWarning = if (pageReady) homeWarning else ""
    val pageHasMore = pageReady && uiState.hasMore
    val pageLoading = !pageReady || loading
    val pageError = error.takeIf { pageReady }
    val pageEntranceOffset = with(LocalDensity.current) {
        if (detail != null || browseCategory != null) 6.dp.toPx() else 0f
    }
    val dockLift = dockBottomLift()
    val dockCurrent = pendingPlayback ?: current
    val dockReservedHeight = (if (dockCurrent != null) 107.dp else 56.dp) + dockLift
    DisposableEffect(Unit) {
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        var disposed = false
        future.addListener({
            if (!disposed) try {
                player = future.get()
            } catch (_: java.util.concurrent.ExecutionException) {
                scope.launch { snackbar.showLocalizedSnackbar("播放器正在连接，请重试") }
            }
        }, context.mainExecutor)
        onDispose { disposed = true; MediaController.releaseFuture(future) }
    }
    fun togglePlayback() {
        val controller = player ?: return
        when {
            controller.playbackState == Player.STATE_ENDED -> {
                controller.seekToDefaultPosition()
                controller.play()
            }
            controller.playbackState == Player.STATE_IDLE -> {
                controller.prepare()
                controller.play()
            }
            controller.playWhenReady -> controller.pause()
            else -> controller.play()
        }
    }

    fun play(
        item: PodcastItem,
        enqueue: Boolean = false,
        playNext: Boolean = false,
        startAtMs: Long? = null,
        queueItems: List<PodcastItem> = emptyList()
    ) {
        val queueOnly = enqueue || playNext
        val request = if (queueOnly) playbackRequests.value else viewModel.newPlaybackRequest()
        if (!queueOnly) pendingPlayback = item
        scope.launch {
            try {
                val ep = kotlinx.coroutines.withTimeout(30000) { viewModel.resolveLocalOrRemoteAudio(item) }
                if (!queueOnly && request != playbackRequests.value) return@launch
                if (ep.audio.isBlank()) {
                    if (!queueOnly) pendingPlayback = null
                    snackbar.showLocalizedSnackbar("本单集未提供可用的公开音频")
                    return@launch
                }
                val controller = player ?: run {
                    if (!queueOnly) pendingPlayback = null
                    snackbar.showLocalizedSnackbar("播放器正在连接，请重试")
                    return@launch
                }
                fun media(target: PodcastItem): MediaItem {
                    val localUri = viewModel.downloads.localAudioUri(target.id)
                    return buildPodcastMediaItem(target, localUri ?: target.audio)
                }
                val media = media(ep)
                if (playNext) {
                    val insertAt = if (controller.mediaItemCount == 0) 0
                    else (controller.currentMediaItemIndex + 1).coerceIn(0, controller.mediaItemCount)
                    controller.addMediaItem(insertAt, media)
                    if (controller.mediaItemCount == 1) controller.prepare()
                    queueRefresh++
                    snackbar.showLocalizedSnackbar("已设为下一集播放")
                    return@launch
                }
                if (enqueue) {
                    controller.addMediaItem(media)
                    if (controller.mediaItemCount == 1) controller.prepare()
                    queueRefresh++
                    snackbar.showLocalizedSnackbar("已加入待播列表")
                    return@launch
                }
                val resume = startAtMs ?: kotlinx.coroutines.withTimeout(30000) {
                    progress.resume(ep.id, api, signedIn)
                }
                if (request != playbackRequests.value) return@launch
                current = ep
                val contextualQueue = if (queueItems.none { it.id == ep.id } && ep.showId.isNotBlank()) {
                    try {
                        if (ep.showId.startsWith("rss_")) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                viewModel.localStore.episodesForRssShow(ep.showId)
                            }
                        } else if (isAppleCatalogId(ep.showId)) {
                            api.episodes(ep.showId).items
                        } else emptyList()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                } else queueItems
                if (request != playbackRequests.value) return@launch
                val playbackQueue = buildPlaybackQueue(ep, contextualQueue)
                val currentIndex = playbackQueue.indexOfFirst { it.id == ep.id }.coerceAtLeast(0)
                controller.setMediaItems(playbackQueue.map(::media), currentIndex, resume)
                controller.prepare()
                val showCfg = ep.showId.takeIf(String::isNotBlank)?.let(viewModel.localStore::showSettings)
                val effective = resolveEffectiveAudioConfig(playbackSettings.globalAudioConfig, showCfg)
                controller.setPlaybackSpeed(effective.speed)
                PlaybackService.active?.applyAudioPreferences()
                controller.play()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                if (!queueOnly && request == playbackRequests.value) pendingPlayback = null
                if (queueOnly || request == playbackRequests.value) {
                    snackbar.showLocalizedSnackbar(
                        if (e is kotlinx.coroutines.TimeoutCancellationException) "音频加载超时，请重试"
                        else e.message ?: "无法播放"
                    )
                }
            } finally {
                if (!queueOnly && request == playbackRequests.value) pendingPlayback = null
            }
        }
    }
    val effectiveDarkForSystemBars = systemBarDarkOverride ?: colors.isDark
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    CastflowSystemBars(
        effectiveDark = effectiveDarkForSystemBars,
        auth = auth,
        fullPlayer = fullPlayer,
        background = bg,
        playerCoversBars = playerCoversBars
    )
    fun closeFullPlayer() {
        scope.launch {
            animatePlayerProgress(
                state = playerExpandProgress,
                target = 0f,
                animationSpec = MotionTokens.playerCollapse()
            )
            fullPlayer = false
        }
    }
    Box(Modifier.fillMaxSize().background(bg)) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = playerExpandProgress.floatValue.coerceIn(0f, 1f)
                val scale = 1f - .06f * playerDepthProgress(p)
                scaleX = scale
                scaleY = scale
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
            }
    ) {
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = bg, contentColor = ink, contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            Spacer(Modifier.height(dockReservedHeight))
        }) { padding ->
        val density = LocalDensity.current
        var searchTitleHeightPx by remember { mutableFloatStateOf(0f) }
        val searchTitleBottomDp = maxOf(70.dp, with(density) { searchTitleHeightPx.toDp() })
        val searchExpandedTop = statusBarTop + searchTitleBottomDp + 12.dp
        val searchCompactTop = statusBarTop + 28.dp
        val searchCollapseDistancePx = with(density) { (searchExpandedTop - searchCompactTop).toPx() }
        val showSearchCategories = searchRoot != null && submittedQuery.isNotBlank()
        val searchMorphAnim = remember { androidx.compose.animation.core.Animatable(0f) }
        var searchHeaderOffsetPx by remember { mutableIntStateOf(0) }
        var lastSearchSubmittedQuery by remember { mutableStateOf("") }
        var pendingCategorySwitchAnimation by remember { mutableStateOf(false) }
        val pageSearchTerm = submittedQuery.takeIf { searchRoot != null }
        val carriedSearchOffsetPx = remember(pageMotionKey, pageSearchTerm) {
            val offset = if (showSearchCategories) {
                searchCategoryInitialScrollOffset(
                    previousQuery = lastSearchSubmittedQuery,
                    nextQuery = submittedQuery,
                    previousHeaderOffsetPx = searchHeaderOffsetPx,
                    collapseDistancePx = searchCollapseDistancePx
                )
            } else {
                0
            }
            pendingCategorySwitchAnimation = showSearchCategories && lastSearchSubmittedQuery == submittedQuery
            lastSearchSubmittedQuery = if (showSearchCategories) submittedQuery else ""
            offset
        }
        val searchMorph = if (searchRoot != null) searchMorphAnim.value else 0f
        val chartSectionIndicator by animateFloatAsState(
            targetValue = listOf("节目", "单集", "订阅节目").indexOf(section).coerceAtLeast(0).toFloat(),
            animationSpec = spring(1f, 420f),
            label = "chartSegmentSelection"
        )
        Box(Modifier.fillMaxSize()) {
        key(pageMotionKey, pageSearchTerm) {
        val pageMotion = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(Unit) { pageMotion.animateTo(1f, MotionTokens.page()) }
        val savedPosition = if (showSearchCategories) null else PageMemory.positions[pageKey]
        val pageListState = rememberLazyListState(
            savedPosition?.first ?: 0,
            savedPosition?.second ?: carriedSearchOffsetPx
        )
        LaunchedEffect(pageListState, searchCollapseDistancePx, searchRoot) {
            if (searchRoot == null) {
                searchHeaderOffsetPx = 0
                searchMorphAnim.snapTo(0f)
                return@LaunchedEffect
            }
            snapshotFlow {
                val index = pageListState.firstVisibleItemIndex
                val offset = pageListState.firstVisibleItemScrollOffset
                val maxOffset = searchCollapseDistancePx.roundToInt().coerceAtLeast(0)
                val headerOffset = if (index > 0) maxOffset else offset.coerceIn(0, maxOffset)
                val progress = searchFieldMorphProgress(index, offset, searchCollapseDistancePx)
                headerOffset to progress
            }.collect { (headerOffset, target) ->
                searchHeaderOffsetPx = headerOffset
                if (pendingCategorySwitchAnimation) {
                    pendingCategorySwitchAnimation = false
                    if (abs(searchMorphAnim.value - target) > .01f) {
                        searchMorphAnim.animateTo(target, spring(1f, 420f))
                    } else {
                        searchMorphAnim.snapTo(target)
                    }
                } else {
                    searchMorphAnim.snapTo(target)
                }
            }
        }
        val currentPageKey by rememberUpdatedState(pageKey)
        DisposableEffect(pageListState, pageMotionKey) {
            onDispose {
                if (!showSearchCategories) {
                    PageMemory.positions[currentPageKey] =
                        pageListState.firstVisibleItemIndex to pageListState.firstVisibleItemScrollOffset
                }
            }
        }
        val scrollIntent = remember(pageListState, gestureThreshold) { object : NestedScrollConnection {
            var travel = 0f
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if(source == NestedScrollSource.UserInput && abs(available.y) > .5f) {
                    if(sign(travel) != sign(available.y)) travel = 0f
                    travel += available.y
                    if(abs(travel) >= gestureThreshold) {
                        if(travel < 0 && pageListState.canScrollForward) compact = true
                        if(travel > 0) compact = false
                        travel = 0f
                    }
                }
                return Offset.Zero
            }
        } }
        val currentShowSettings = remember(detail?.id, localRevision) {
            detail?.let { viewModel.localStore.showSettings(it.id) }
        }
        val activeEpisodeFilter = episodeFilterOverride ?: currentShowSettings?.episodeFilter ?: EpisodeFilterMode.ALL
        val activeEpisodeSort = episodeSortOverride ?: currentShowSettings?.episodeSort ?: EpisodeSortOrder.NEWEST
        val displayedRows = remember(
            pageRows,
            detail?.id,
            tab,
            section,
            activeEpisodeFilter,
            activeEpisodeSort,
            episodeSearchQuery,
            progressMap,
            downloadedIds,
            allSavedIds,
            selectedLibraryTag,
            localSnapshot.showFilterMode,
            localSnapshot.showSortOrder,
            downloadFilter,
            downloadEntries
        ) {
            when {
                detail != null -> filterAndSortEpisodes(
                    episodes = pageRows,
                    filter = activeEpisodeFilter,
                    sort = activeEpisodeSort,
                    searchQuery = episodeSearchQuery,
                    progressById = progressMap,
                    downloadedIds = downloadedIds,
                    savedIds = allSavedIds
                )
                tab == "资料库" && section == "节目" -> filterAndSortShows(
                    shows = pageRows,
                    filter = localSnapshot.showFilterMode,
                    sort = localSnapshot.showSortOrder,
                    selectedTag = selectedLibraryTag,
                    tagsByShowId = tagsByShowId,
                    unplayedCountByShowId = unplayedCountByShowId,
                    latestEpisodeMsByShowId = latestEpisodeMsByShowId
                )
                tab == "资料库" && section == "下载" -> pageRows.filter { ep ->
                    val entry = downloadEntries[ep.id]
                    when (downloadFilter) {
                        DownloadFilterMode.ALL -> true
                        DownloadFilterMode.ACTIVE -> entry?.active == true
                        DownloadFilterMode.COMPLETED -> entry?.completed == true
                        DownloadFilterMode.FAILED -> entry?.retryable == true
                    }
                }
                else -> pageRows
            }
        }
        LazyColumn(Modifier.fillMaxSize().graphicsLayer {
            val progress = pageMotion.value
            alpha = .86f + .14f * progress
            translationY = (1f - progress) * pageEntranceOffset
        }.hazeSource(LocalGlassState.current).background(bg).nestedScroll(scrollIntent), state = pageListState, contentPadding = PaddingValues(start = 22.dp, top = statusBarTop, end = 22.dp, bottom = (padding.calculateBottomPadding() + 92.dp).coerceAtLeast(200.dp)), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "page-header") {
                PageHeader(
                    title = if (detail != null) "" else browseCategory?.title ?: tab,
                    showBack = browseCategory != null || detail != null || tab == "排行榜" || (tab == "资料库" && section != "概览"),
                    onBack = viewModel::back,
                    modifier = Modifier
                        .graphicsLayer {
                            val titleFade = if (searchRoot != null) (1f - searchMorph * 1.15f).coerceIn(0f, 1f) else 1f
                            alpha = (.86f + .14f * pageMotion.value) * titleFade
                        }
                        .onGloballyPositioned {
                            if (searchRoot != null && it.size.height > 0) {
                                searchTitleHeightPx = it.size.height.toFloat()
                            }
                        }
                )
            }
            if (searchRoot != null) {
                item(key = "fixed-search-space") {
                    Spacer(Modifier.height(if (showSearchCategories) 106.dp else 50.dp))
                }
            }
            if (searchRoot != null && looksLikeFeedUrl(query)) {
                item(key = "rss-url-banner") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(colors.accentContainer)
                            .glassTap {
                                rssSheetInitialUrl = query.trim()
                                viewModel.previewRssUrl(query.trim())
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LocalizedIcon(Icons.Rounded.RssFeed, null, Modifier.size(22.dp), tint = colors.accent)
                        Column(Modifier.weight(1f)) {
                            LocalizedText("订阅此 RSS 源", color = colors.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            androidx.compose.material3.Text(
                                query.trim(),
                                color = colors.secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        LocalizedIcon(Icons.Rounded.ChevronRight, null, tint = colors.accent)
                    }
                }
            }
            if (detail != null) item(key = "show-detail-header") {
                val show = detail ?: return@item
                val latestEpisode = remember(pageRows) {
                    pageRows.filter { it.type == "podcast-episodes" }.maxByOrNull { it.pubDateMs }
                }
                val isPinned = remember(effectiveLayoutRevision, show.id) {
                    libraryPreferences.pins().any { it.id == show.id }
                }
                val isFollowed = remember(localRevision, appleFollowedIds, show.id) {
                    viewModel.isShowFollowed(show.id)
                }
                Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(show.artwork, show.title, Modifier.fillMaxWidth(.68f).aspectRatio(1f).clip(RoundedCornerShape(18.dp)))
                    androidx.compose.material3.Text(show.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (show.author.isNotBlank()) {
                        androidx.compose.material3.Text(show.author, fontSize = 18.sp, color = secondaryInk)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftIconButton(onClick = { viewModel.togglePin(show) }) {
                            LocalizedIcon(
                                if (isPinned) Icons.Rounded.PushPin else Icons.Rounded.Add,
                                if (isPinned) "取消置顶" else "置顶",
                                tint = ink
                            )
                        }
                        SoftFilledButton(
                            onClick = { latestEpisode?.let { play(it, queueItems = pageRows) } },
                            enabled = latestEpisode != null,
                            modifier = Modifier.weight(1f).height(50.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = bg)
                        ) {
                            LocalizedIcon(Icons.Rounded.PlayArrow, null)
                            LocalizedText("播放最新单集", fontSize = 16.sp)
                        }
                        SoftIconButton(onClick = { viewModel.toggleFollowShow(show) }) {
                            LocalizedIcon(
                                if (isFollowed) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
                                if (isFollowed) "已关注" else "关注节目",
                                tint = ink
                            )
                        }
                        SoftIconButton(onClick = { showSettingsTarget = show }) {
                            LocalizedIcon(Icons.Rounded.Tune, "节目设置", tint = ink)
                        }
                    }
                    var expanded by remember(show.id) { mutableStateOf(false) }
                    if (showDescription.isNotBlank()) {
                        androidx.compose.material3.Text(
                            remember(showDescription) { ChapterParser.plainNotes(showDescription) },
                            color = secondaryInk,
                            maxLines = if (expanded) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().glassTap { expanded = !expanded }
                        )
                    }
                    if (showDescription.isNotBlank() || show.id.startsWith("rss_")) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (showDescription.isNotBlank()) {
                                SoftTextButton(onClick = { expanded = !expanded }) {
                                    LocalizedText(if (expanded) "收起简介" else "更多", color = ink)
                                }
                            }
                            if (show.id.startsWith("rss_")) {
                                SoftTextButton(onClick = { viewModel.refreshRssShow(show.id) }, enabled = !refreshingRss) {
                                    LocalizedText(if (refreshingRss) "正在刷新" else "刷新订阅源", color = ink)
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        LocalizedText("单集", Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        SoftIconButton(onClick = { showEpisodeSearch = !showEpisodeSearch }, modifier = Modifier.size(40.dp)) {
                            LocalizedIcon(Icons.Rounded.Search, "搜索单集", tint = ink)
                        }
                        SoftTextButton(onClick = {
                            val nextSort = EpisodeSortOrder.entries[(activeEpisodeSort.ordinal + 1) % EpisodeSortOrder.entries.size]
                            episodeSortOverride = nextSort
                            viewModel.localStore.updateShowSettings(show.id) { it.copy(episodeSort = nextSort) }
                        }) {
                            LocalizedText(activeEpisodeSort.labelKey, color = ink, fontSize = 13.sp)
                        }
                    }
                    if (showEpisodeSearch) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                                .clip(RoundedCornerShape(21.dp))
                                .background(ink.copy(alpha = .09f))
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BasicTextField(
                                value = episodeSearchQuery,
                                onValueChange = { episodeSearchQuery = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                textStyle = TextStyle(color = ink, fontSize = 14.sp),
                                cursorBrush = SolidColor(ink),
                                decorationBox = { inner ->
                                    if (episodeSearchQuery.isEmpty()) LocalizedText("筛选本节目单集", color = secondaryInk, fontSize = 14.sp)
                                    inner()
                                }
                            )
                            if (episodeSearchQuery.isNotEmpty()) {
                                SoftIconButton(onClick = { episodeSearchQuery = "" }, modifier = Modifier.size(30.dp)) {
                                    LocalizedIcon(Icons.Rounded.Close, "清除搜索", Modifier.size(16.dp), tint = secondaryInk)
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EpisodeFilterMode.entries.forEach { mode ->
                            SoftFilterPill(
                                label = mode.labelKey,
                                selected = activeEpisodeFilter == mode,
                                inkOverride = if (usesArtworkPage) ink else null
                            ) {
                                episodeFilterOverride = mode
                                viewModel.localStore.updateShowSettings(show.id) { it.copy(episodeFilter = mode) }
                            }
                        }
                    }
                }
            }
            if (tab == "资料库" && section == "节目" && detail == null) {
                item(key = "library-shows-controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ShowFilterMode.entries.forEach { mode ->
                                SoftFilterPill(label = mode.labelKey, selected = localSnapshot.showFilterMode == mode) {
                                    viewModel.localStore.updateShowListPreferences(localSnapshot.showSortOrder, mode)
                                }
                            }
                            SoftFilterPill(
                                label = localSnapshot.showSortOrder.labelKey,
                                selected = localSnapshot.showSortOrder != ShowSortOrder.RECENT_ADDED
                            ) {
                                val next = ShowSortOrder.entries[(localSnapshot.showSortOrder.ordinal + 1) % ShowSortOrder.entries.size]
                                viewModel.localStore.updateShowListPreferences(next, localSnapshot.showFilterMode)
                            }
                        }
                        if (allTags.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SoftFilterPill(label = "全部分组", selected = selectedLibraryTag.isBlank()) {
                                    selectedLibraryTag = ""
                                }
                                allTags.forEach { tag ->
                                    SoftFilterPill(label = tag, selected = selectedLibraryTag == tag, localize = false) {
                                        selectedLibraryTag = if (selectedLibraryTag == tag) "" else tag
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (tab == "资料库" && section == "下载" && detail == null) {
                item(key = "downloads-header-controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(colors.muted)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                LocalizedText("本机离线存储", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                androidx.compose.material3.Text(
                                    Formatter.formatShortFileSize(context, downloadStorageBytes),
                                    color = colors.secondaryText,
                                    fontSize = 13.sp
                                )
                            }
                            SoftTextButton(onClick = viewModel::clearPlayedDownloads) {
                                LocalizedText("清理已播", fontSize = 13.sp)
                            }
                            if (pageRows.isNotEmpty()) {
                                SoftTextButton(onClick = viewModel::clearAllDownloads) {
                                    LocalizedText("清空", color = colors.error, fontSize = 13.sp)
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DownloadFilterMode.entries.forEach { mode ->
                                SoftFilterPill(label = mode.labelKey, selected = downloadFilter == mode) {
                                    downloadFilter = mode
                                }
                            }
                        }
                    }
                }
            }
            if (tab == "排行榜" && detail == null) item {
                SoftSegmentedControl(
                    labels = listOf("节目", "单集", "订阅节目"),
                    selected = section,
                    onSelected = viewModel::selectSection,
                    indicatorProgress = chartSectionIndicator
                )
            }
            if(tab == "主页" && detail == null && pageHomeWarning.isNotBlank()) item { LocalizedText("暂未载入：$pageHomeWarning",color = colors.secondaryText,fontSize = 13.sp); SoftTextButton(onClick = viewModel::refresh) { LocalizedText("重试") } }
            if (tab == "新发现" && detail == null && pageShelves.isEmpty()) item { LocalizedText("编辑精选", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
            if (pageLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            pageError?.let { message -> item { LocalizedText(message, color = MaterialTheme.colorScheme.error); SoftTextButton(onClick = viewModel::refresh) { LocalizedText("重试") } } }
            if (!pageLoading && displayedRows.isEmpty() && pageShelves.isEmpty() && pageError == null && !(tab == "搜索" && submittedQuery.isBlank() && pageCategories.isNotEmpty()) && !(tab == "资料库" && section == "概览" && detail == null)) {
                item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        LocalizedIcon(Icons.Rounded.Headphones, null, Modifier.size(54.dp), tint = colors.secondaryText)
                        LocalizedText(
                            when {
                                tab == "资料库" && section != "下载" && !signedIn -> "订阅 RSS 播客，或登录 Apple 播客同步资料库"
                                showSearchCategories -> if (searchCategory == "节目") "没有找到匹配的节目" else "没有找到匹配的单集"
                                searchRoot != null -> "搜索你感兴趣的声音"
                                else -> "这里暂时没有内容"
                            },
                            color = colors.secondaryText
                        )
                        if (tab == "资料库" && section != "下载") {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (section != "概览") {
                                    SoftFilledButton(onClick = { rssSheetInitialUrl = "" }) { LocalizedText("订阅 RSS") }
                                }
                                if (!signedIn) {
                                    SoftTextButton(onClick = { auth = true }) { LocalizedText("登录") }
                                }
                            }
                        }
                    }
                }
            }
            if(tab == "搜索" && submittedQuery.isBlank() && browseCategory == null && detail == null) {
                if (localSnapshot.searchHistory.isNotEmpty()) {
                    item(key = "search-history") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                LocalizedText("最近搜索", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                SoftTextButton(onClick = { viewModel.localStore.clearSearchHistory() }) {
                                    LocalizedText("清除", fontSize = 13.sp, color = colors.secondaryText)
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                localSnapshot.searchHistory.forEach { term ->
                                    SoftFilterPill(label = term, selected = false, localize = false) {
                                        viewModel.submitSearch(term)
                                    }
                                }
                            }
                        }
                    }
                }
                item { LocalizedText("浏览分类",fontSize = 24.sp,fontWeight = FontWeight.Bold) }
                items(pageCategories.chunked(2)) { group -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    group.forEach { category -> Box(Modifier.weight(1f).height(90.dp).clip(RoundedCornerShape(16.dp)).background(Color(category.color)).glassTap { viewModel.openCategory(category) }) {
                        AsyncImage(category.artwork,null,Modifier.fillMaxHeight().fillMaxWidth(.5f).align(Alignment.CenterEnd),contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        LocalizedText(category.title,Modifier.align(Alignment.BottomStart).fillMaxWidth(.7f).padding(12.dp),fontWeight = FontWeight.Bold,fontSize = 17.sp,color = Color.White,maxLines = 2)
                    } }; if(group.size == 1) Spacer(Modifier.weight(1f))
                } }
            } else if((tab == "主页" || tab == "新发现") && detail == null && pageShelves.isNotEmpty()) {
                items(pageShelves, key = { it.id }) { shelf -> Column(Modifier.animateItem(fadeInSpec = tween(180),fadeOutSpec = tween(120),placementSpec = tween(220)),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val chart = DiscoveryChart.entries.firstOrNull { it.shelfId == shelf.id }
                    if (chart == null) {
                        LocalizedText(shelf.title, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Row(Modifier.fillMaxWidth().glassTap { viewModel.openChart(chart.section) }.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            LocalizedText(chart.title, Modifier.weight(1f), fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            LocalizedIcon(Icons.Rounded.ChevronRight, null)
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val cardWidth = shelfCardWidth(maxWidth)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(shelf.items, key = { it.id }) { entry -> Column(Modifier.width(cardWidth).glassTap { if(entry.type == "podcasts") viewModel.openDetail(entry) else episodeInfo = entry }) {
                                AsyncImage(entry.artwork,entry.title,Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                androidx.compose.material3.Text(entry.title,Modifier.padding(top = 8.dp), maxLines = 2,overflow = TextOverflow.Ellipsis)
                                androidx.compose.material3.Text(entry.author,maxLines = 1,overflow = TextOverflow.Ellipsis,color = colors.secondaryText,fontSize = 13.sp)
                            } }
                        }
                    }
                } }
            } else if(tab == "资料库" && section == "概览" && detail == null) {
                item {
                    LibraryHubHeader(
                        preferences = libraryPreferences,
                        revision = effectiveLayoutRevision,
                        rssCount = localSnapshot.rssSubscriptions.size,
                        refreshingRss = refreshingRss,
                        onCategory = viewModel::selectSection,
                        onShow = viewModel::openDetail,
                        onSubscribeRss = { rssSheetInitialUrl = "" },
                        onManageOpml = { opmlSheet = true },
                        onRefreshRss = viewModel::refreshAllRssSubscriptions
                    )
                }
                if (pageRows.isEmpty() && !pageLoading) {
                    item {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(colors.muted)
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            LocalizedText("订阅 RSS 播客，或登录 Apple 播客同步资料库", color = colors.secondaryText, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                SoftFilledButton(onClick = { rssSheetInitialUrl = "" }) { LocalizedText("订阅 RSS 播客") }
                                if (!signedIn) SoftTextButton(onClick = { auth = true }) { LocalizedText("登录") }
                            }
                        }
                    }
                } else {
                    items(pageRows.chunked(2)) { group ->
                        LibraryGridRow(group, tagsByShowId, unplayedCountByShowId, viewModel::openDetail)
                    }
                }
            } else if(tab == "资料库" && section == "节目" && detail == null) {
                items(displayedRows.chunked(2)) { group ->
                    LibraryGridRow(group, tagsByShowId, unplayedCountByShowId, viewModel::openDetail)
                }
            } else items(displayedRows, key = { it.type + it.id }, contentType = { it.type }) { item ->
                val epProgress = progressMap[item.id]
                val isPlayed = epProgress?.completed == true
                val isDownloaded = item.id in downloadedIds
                val isSaved = item.id in allSavedIds
                val playFraction = episodePlaybackFraction(item.duration, epProgress)
                Column(Modifier.animateItem(fadeInSpec = tween(180),fadeOutSpec = tween(120),placementSpec = tween(240))) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .glassTap { if (item.type == "podcasts") viewModel.openDetail(item) else episodeInfo = item }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Artwork(item, 70)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            androidx.compose.material3.Text(
                                item.title,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isPlayed) secondaryInk else ink
                            )
                            val metaLine = buildList {
                                if (item.author.isNotBlank()) add(item.author)
                                if (item.type != "podcasts") {
                                    formatEpisodeDate(item.pubDateMs).takeIf(String::isNotBlank)?.let(::add)
                                    formatDurationShort(item.duration).takeIf(String::isNotBlank)?.let(::add)
                                    if (isDownloaded) add(localizedString("已下载"))
                                    if (isPlayed) add(localizedString("已播放"))
                                }
                            }.joinToString(" · ")
                            androidx.compose.material3.Text(
                                metaLine,
                                fontSize = 12.sp,
                                color = secondaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (item.type != "podcasts" && playFraction > 0.01f && !isPlayed) {
                                Box(
                                    Modifier
                                        .padding(top = 4.dp)
                                        .fillMaxWidth(.65f)
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(ink.copy(alpha = .14f))
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(playFraction)
                                            .background(if (detail != null) ink else colors.accent)
                                    )
                                }
                            }
                        }
                        if (item.type != "podcasts") {
                            val currentEpisode = current?.id == item.id && pendingPlayback == null
                            val isPlayingEpisode = currentEpisode && playing
                            val isLoadingEpisode = pendingPlayback?.id == item.id || (currentEpisode && buffering)
                            val controlColor = if (detail != null) ink else colors.accent
                            SoftIconButton(
                                enabled = !isLoadingEpisode,
                                onClick = {
                                    if (currentEpisode) togglePlayback()
                                    else play(item, queueItems = if (detail != null) displayedRows else emptyList())
                                }
                            ) {
                                if (isLoadingEpisode) PlaybackLoading(24.dp, controlColor)
                                else LocalizedIcon(
                                    if (isPlayingEpisode) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle,
                                    if (isPlayingEpisode) "暂停" else "播放",
                                    tint = controlColor
                                )
                            }
                        }
                        if(item.type != "podcasts") Box {
                            var actions by remember(item.id) { mutableStateOf(false) }
                            var actionsAnchor by remember(item.id) { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                            SoftIconButton(
                                onClick = { actions = true },
                                modifier = Modifier.onGloballyPositioned { actionsAnchor = it.boundsInWindow() }
                            ) { LocalizedIcon(Icons.Rounded.MoreVert, "单集操作", tint = ink) }
                            if (actions) {
                                actionsAnchor?.let { anchor ->
                                    GlassMenu(
                                        anchorBounds = anchor,
                                        actions = listOf(
                                            GlassMenuAction("插播下一集", Icons.Rounded.QueuePlayNext) { play(item, playNext = true) },
                                            GlassMenuAction("稍后播放", Icons.AutoMirrored.Rounded.PlaylistAdd, dividerAfter = true) { play(item, enqueue = true) },
                                            GlassMenuAction(
                                                if (isSaved) "取消保存" else "保存单集",
                                                if (isSaved) Icons.Rounded.BookmarkRemove else Icons.Rounded.BookmarkAdd
                                            ) { viewModel.toggleSaveEpisode(item) },
                                            GlassMenuAction(
                                                if (isDownloaded || (tab == "资料库" && section == "下载")) "删除下载" else "下载",
                                                if (isDownloaded || (tab == "资料库" && section == "下载")) Icons.Rounded.Delete else Icons.Rounded.Download
                                            ) { viewModel.download(item) },
                                            GlassMenuAction(
                                                if (isPlayed) "标为未播放" else "标为已播放",
                                                if (isPlayed) Icons.Rounded.RadioButtonUnchecked else Icons.Rounded.CheckCircle
                                            ) { viewModel.markEpisodePlayed(item, !isPlayed) }
                                        ),
                                        onDismiss = { actions = false }
                                    )
                                }
                            }
                        }
                    }
                    if(tab == "资料库" && section == "下载") DownloadStatus(viewModel, item)
                    HorizontalDivider(color = colors.divider)
                }
            }
            if (pageHasMore) item { SoftTextButton(enabled = !pageLoading, onClick = viewModel::loadMore) { LocalizedText("加载更多") } }
        }
        TopScrollEdgeEffect(
            pageListState,
            bg,
            Modifier.align(Alignment.TopCenter).zIndex(1f)
        )
        }
        if (searchRoot != null) {
            GlassSearchField(
                query = query,
                onQueryChange = viewModel::updateQuery,
                onSearch = {
                    if (looksLikeFeedUrl(query)) {
                        rssSheetInitialUrl = query.trim()
                        viewModel.previewRssUrl(query.trim())
                    } else {
                        viewModel.submitSearch()
                    }
                },
                expandedTop = searchExpandedTop,
                compactTop = searchCompactTop,
                compactProgress = searchMorph,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(2f)
            )
            if (showSearchCategories) {
                val searchFieldTop = lerp(searchExpandedTop, searchCompactTop, searchMorph)
                val searchFieldHeight = lerp(56.dp, 40.dp, searchMorph)
                val segmentHeight = lerp(46.dp, 42.dp, searchMorph)
                SoftSegmentedControl(
                    labels = listOf("节目", "单集"),
                    selected = searchCategory,
                    onSelected = viewModel::selectSearchCategory,
                    glass = true,
                    height = segmentHeight,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(
                            start = 22.dp,
                            top = searchFieldTop + searchFieldHeight + 10.dp,
                            end = 22.dp
                        )
                        .zIndex(2f)
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = statusBarTop + 24.dp, end = 22.dp)
                .zIndex(2f)
        ) {
            MoreMenuButton(
                onClick = { menu = true },
                modifier = Modifier.onGloballyPositioned { menuAnchor = it.boundsInWindow() }
            )
        }
        if (menu) {
            menuAnchor?.let { anchor ->
                GlassMenu(
                    anchorBounds = anchor,
                    actions = primaryMenuActions(
                        onEditPins = { editor = "编辑置顶项" },
                        onEditCategories = { editor = "编辑类别" },
                        onSettings = { appSettings = true },
                        onAccount = { auth = true },
                        onSubscribeRss = { rssSheetInitialUrl = "" },
                        onManageOpml = { opmlSheet = true }
                    ),
                    onDismiss = { menu = false }
                )
            }
        }
        }
    }
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = .18f * playerDepthProgress(playerExpandProgress.floatValue)
            }
            .background(Color.Black)
    )
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        BottomDock(
            compact,
            tab,
            dockCurrent,
            playing,
            playbackLoading,
            playerExpandProgress = playerExpandProgress,
            showPlayer = !fullPlayer,
            onTab = viewModel::selectTab,
            onExpand = { compact = false },
            onPlayer = {
                scope.launch {
                    playerExpandProgress.floatValue = 0f
                    fullPlayer = true
                }
            },
            onToggle = ::togglePlayback,
            onNext = { player?.seekToNextMediaItem() },
            onPlayerBounds = { if (!fullPlayer) miniPlayerBounds = it },
            onCoverBounds = { if (!fullPlayer) miniPlayerCoverBounds = it }
        )
    }
    editor?.let { action -> LibraryEditor(libraryPreferences, action == "编辑置顶项", { editor = null }) { layoutRevision++; editor = null } }
    AnimatedVisibility(
        appSettings,
        enter = fadeIn(tween(220)) + slideInVertically(tween(300, easing = MotionTokens.enter)) { it / 18 },
        exit = fadeOut(tween(170)) + slideOutVertically(tween(240, easing = MotionTokens.exit)) { it / 20 }
    ) {
        SettingsScreen(
            themeSelection = themeSelection,
            onThemeSelection = onThemeSelection,
            region = api.storefront,
            signedIn = signedIn,
            preferences = libraryPreferences,
            playbackPreferences = viewModel.playbackPreferences,
            rssSubscriptionCount = localSnapshot.rssSubscriptions.size,
            downloadStorageBytes = downloadStorageBytes,
            player = player,
            subtitles = viewModel.subtitles,
            autoCheckUpdatesEnabled = autoCheckUpdates,
            onAutoCheckUpdatesChanged = {
                autoCheckUpdates = it
                appUpdater.autoCheckUpdatesEnabled = it
            },
            onDismiss = { appSettings = false },
            onSubscribeRss = {
                appSettings = false
                rssSheetInitialUrl = ""
            },
            onManageOpml = {
                appSettings = false
                opmlSheet = true
            },
            onRefreshAllRss = {
                appSettings = false
                viewModel.refreshAllRssSubscriptions()
            },
            onManageDownloads = {
                appSettings = false
                viewModel.selectTab("资料库")
                viewModel.selectSection("下载")
            },
            onManageAccount = {
                appSettings = false
                auth = true
            },
            onCheckUpdate = {
                updateGlassState = null
                updateDialog = true
            }
        )
    }
    AnimatedVisibility(auth,enter = fadeIn(tween(180)) + slideInVertically(tween(260,easing = MotionTokens.enter)) { it/12 },exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { it/12 }) { AccountScreen(signedIn,api.storefront,api,viewModel::mediaUserToken, { auth = false }, { viewModel.setSignedIn(true); auth = false; viewModel.refresh() }, {
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            viewModel.signOut()
            auth = false
        }
    }) }
    val playerGlass = remember { HazeState() }
    if (fullPlayer) (pendingPlayback ?: current)?.let { source ->
        val localEpisode = remember(source.id, localRevision) { viewModel.localStore.findEpisode(source.id) }
        val initial = if (source.description.isBlank() && localEpisode != null) {
            mergeEpisodeMetadata(source, localEpisode).copy(audio = source.audio)
        } else source
        var displayed by remember(initial) { mutableStateOf(initial) }
        LaunchedEffect(initial) {
            // Media3 restores queue entries without long descriptions.
            if (isAppleCatalogId(initial.id) && (initial.description.isBlank() || initial.showId.isBlank())) {
                try {
                    displayed = mergeEpisodeMetadata(initial, api.episode(initial.id)).copy(audio = initial.audio)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
        }
        val showId = displayed.showId
        val knownShow = remember(showId, detail, localRevision) {
            detail?.takeIf { it.id == showId } ?: viewModel.localStore.allLocalShows().find { it.id == showId }
        }
        var parentShow by remember(showId, knownShow) { mutableStateOf(knownShow) }
        LaunchedEffect(showId, knownShow) {
            if (knownShow == null && isAppleCatalogId(showId)) {
                try {
                    parentShow = api.podcast(showId)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
        }
        FullPlayer(
            item = displayed,
            show = parentShow,
            onShow = { show ->
                if (detail?.id != show.id) viewModel.openDetail(show)
                closeFullPlayer()
            },
            overlayOpen = episodeInfo != null || queue,
            playerGlass = playerGlass,
            playing = playing,
            loading = playbackLoading,
            player = player,
            subtitles = viewModel.subtitles,
            chapterRepository = viewModel.chapters,
            playbackPreferences = viewModel.playbackPreferences,
            localStore = viewModel.localStore,
            isSaved = displayed.id in allSavedIds,
            isDownloaded = displayed.id in downloadedIds,
            expandProgress = playerExpandProgress,
            sourceBounds = miniPlayerBounds,
            sourceCoverBounds = miniPlayerCoverBounds,
            onDismiss = {
                fullPlayer = false
                playerExpandProgress.floatValue = 0f
            },
            onToggle = ::togglePlayback,
            onNext = { player?.seekToNextMediaItem() },
            onSeek = { position ->
                if (player?.currentMediaItem?.mediaId == displayed.id) player?.seekTo(position)
                else play(displayed, startAtMs = position)
            },
            onSpeed = { player?.setPlaybackSpeed(it); PlaybackService.active?.setTemporarySpeed(it) },
            onQueue = { queue = true },
            onSave = { viewModel.toggleSaveEpisode(displayed) },
            onDownload = { viewModel.download(displayed) },
            onEpisodeInfo = { episodeInfo = displayed },
            onSleep = { PlaybackService.active?.setSleep(it) },
            onExtendSleep = { PlaybackService.active?.extendSleep(it) },
            onSleepEndOfEpisode = { PlaybackService.active?.setSleepEndOfEpisode() },
            onStatusCoverage = { playerCoversBars.value = it }
        )
    }
    CompositionLocalProvider(LocalGlassState provides if (fullPlayer) playerGlass else LocalGlassState.current) {
        episodeInfo?.let { item ->
            val isCurrent = current?.id == item.id && pendingPlayback == null
            val info = remember(item, localRevision) {
                if (item.description.isNotBlank()) item
                else viewModel.localStore.findEpisode(item.id)?.let { item.copy(description = it.description) } ?: item
            }
            EpisodeDetails(
                initial = if (isCurrent) info.copy(duration = player?.duration?.takeIf { it > 0 } ?: info.duration) else info,
                api = api,
                chapterRepository = viewModel.chapters,
                currentPlaying = if (isCurrent) playing else null,
                isSaved = item.id in allSavedIds,
                isDownloaded = item.id in downloadedIds,
                isPlayed = item.id in playedIds,
                onDismiss = { episodeInfo = null },
                onPlay = {
                    if (isCurrent) togglePlayback()
                    else play(it, queueItems = if (detail != null) pageRows else emptyList())
                },
                onPlayAt = { ep, posMs ->
                    if (isCurrent) player?.seekTo(posMs)
                    else play(ep, startAtMs = posMs, queueItems = if (detail != null) pageRows else emptyList())
                },
                onPlayNext = { play(it, playNext = true) },
                onSave = { viewModel.toggleSaveEpisode(it) },
                onQueue = { play(it, enqueue = true) },
                onDownload = { viewModel.download(it) },
                onMark = { ep, complete -> viewModel.markEpisodePlayed(ep, complete) }
            )
        }
        if (queue) {
            val controller = player
            val entries = remember(queueRefresh, controller?.mediaItemCount) {
                (0 until (controller?.mediaItemCount ?: 0)).map { controller!!.getMediaItemAt(it) }
            }
            EnhancedQueueSheet(
                entries = entries,
                currentIndex = controller?.currentMediaItemIndex?.coerceAtLeast(0) ?: 0,
                currentPositionMs = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L,
                speed = activeSpeed,
                playedIds = playedIds,
                onSelectIndex = { index ->
                    if (controller?.currentMediaItemIndex != index) controller?.seekToDefaultPosition(index)
                    controller?.play()
                },
                onMove = { from, to ->
                    if (to in entries.indices) {
                        controller?.moveMediaItem(from, to)
                        queueRefresh++
                    }
                },
                onRemove = { index ->
                    if (entries.size == 1) {
                        fullPlayer = false
                        playerExpandProgress.floatValue = 0f
                        queue = false
                    }
                    controller?.removeMediaItem(index)
                    queueRefresh++
                },
                onRemovePlayed = {
                    if (controller != null) {
                        for (i in (controller.mediaItemCount - 1) downTo 0) {
                            val id = controller.getMediaItemAt(i).mediaId
                            if (id in playedIds && i != controller.currentMediaItemIndex) {
                                controller.removeMediaItem(i)
                            }
                        }
                        queueRefresh++
                    }
                },
                onClearAll = {
                    fullPlayer = false
                    playerExpandProgress.floatValue = 0f
                    controller?.clearMediaItems()
                    queueRefresh++
                    queue = false
                },
                onDismiss = { queue = false }
            )
        }
    }
    rssSheetInitialUrl?.let { initialUrl ->
        SubscribeRssSheet(
            initialUrl = initialUrl,
            existingTags = allTags,
            previewState = rssPreview,
            onPreview = viewModel::previewRssUrl,
            onSubscribe = viewModel::subscribeRssPreview,
            onDismiss = {
                viewModel.clearRssPreview()
                rssSheetInitialUrl = null
            }
        )
    }
    if (opmlSheet) {
        val subscribedUrls = remember(localRevision) {
            localSnapshot.rssSubscriptions.map { rssSubscriptionKey(it.feedUrl) }.toSet()
        }
        OpmlImportSheet(
            state = opmlImport,
            subscribedUrls = subscribedUrls,
            onPickFile = { opmlOpenLauncher.launch(arrayOf("*/*")) },
            onExportOpml = { opmlExportLauncher.launch("castflow-subscriptions.opml") },
            onImportSelected = viewModel::importOpmlEntries,
            onRetryFailures = viewModel::retryOpmlFailures,
            onViewShows = {
                opmlSheet = false
                viewModel.selectTab("资料库")
            },
            onDismiss = { opmlSheet = false }
        )
    }
    showSettingsTarget?.let { targetShow ->
        val settings = remember(targetShow.id, localRevision) { viewModel.localStore.showSettings(targetShow.id) }
        ShowSettingsSheet(
            show = targetShow,
            settings = settings,
            allTags = allTags,
            onUpdateSettings = { transform ->
                viewModel.localStore.updateShowSettings(targetShow.id, transform)
                PlaybackService.active?.applyAudioPreferences()
            },
            onRefreshRss = if (targetShow.id.startsWith("rss_")) {
                { viewModel.refreshRssShow(targetShow.id) }
            } else null,
            onMarkAllPlayed = { completed -> viewModel.markAllEpisodesPlayed(pageRows, completed) },
            onCopiedFeedUrl = { scope.launch { snackbar.showLocalizedSnackbar("已复制链接") } },
            onDismiss = { showSettingsTarget = null }
        )
    }
    if (updateDialog) {
        UpdateDialog(
            appUpdater,
            glassState = updateGlassState,
            onDismiss = {
                updateDialog = false
                updateGlassState = null
            }
        )
    }
    }
}

@Composable
private fun CastflowSystemBars(
    effectiveDark: Boolean,
    auth: Boolean,
    fullPlayer: Boolean,
    background: Color,
    playerCoversBars: State<Boolean>
) {
    val context = LocalContext.current
    val lightStatusIcons = !effectiveDark &&
        (auth || (!playerCoversBars.value && background.luminance() > .179f))
    val lightNavigationIcons = !effectiveDark && (auth || !fullPlayer)
    SideEffect {
        val activity = context as? android.app.Activity ?: return@SideEffect
        androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = lightStatusIcons
            isAppearanceLightNavigationBars = lightNavigationIcons
        }
    }
}

@Composable
private fun SoftSegmentedControl(
    labels: List<String>,
    selected: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    glass: Boolean = false,
    height: androidx.compose.ui.unit.Dp = 46.dp,
    indicatorProgress: Float? = null
) {
    val colors = CastflowTokens.colors
    val shape = RoundedCornerShape(32.dp)
    val selectedIndex = labels.indexOf(selected).coerceAtLeast(0)
    val animatedIndicator by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(1f, 420f),
        label = "segmentSelection"
    )
    val indicator = indicatorProgress ?: animatedIndicator
    val body: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cell = maxWidth / labels.size.coerceAtLeast(1)
            Box(
                Modifier
                    .offset { androidx.compose.ui.unit.IntOffset((cell * indicator).roundToPx(), 0) }
                    .padding(4.dp)
                    .width((cell - 8.dp).coerceAtLeast(0.dp))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(30.dp))
                    .background(colors.selection)
            )
            Row(Modifier.fillMaxSize()) {
                labels.forEach { label ->
                    val active = label == selected
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .glassTap { if (!active) onSelected(label) },
                        contentAlignment = Alignment.Center
                    ) {
                        LocalizedText(
                            label,
                            color = if (active) colors.accent else colors.text,
                            fontSize = 14.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
    if (glass) {
        Glass(
            modifier.fillMaxWidth().height(height),
            shape = shape,
            variant = GlassVariant.Standard
        ) {
            body()
        }
    } else {
        Box(
            modifier
                .fillMaxWidth()
                .height(height)
                .clip(shape)
                .background(colors.muted)
                .border(.75.dp, colors.dividerStrong, shape)
        ) {
            body()
        }
    }
}

@Composable
private fun GlassSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    expandedTop: androidx.compose.ui.unit.Dp,
    compactTop: androidx.compose.ui.unit.Dp,
    compactProgress: Float,
    modifier: Modifier = Modifier
) {
    val colors = CastflowTokens.colors
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    fun submit() {
        keyboard?.hide()
        focusManager.clearFocus()
        onSearch()
    }
    val progress = compactProgress.coerceIn(0f, 1f)
    val fieldHeight = lerp(56.dp, 40.dp, progress)
    val fieldTop = lerp(expandedTop, compactTop, progress)
    val fieldEnd = lerp(22.dp, 82.dp, searchFieldHorizontalProgress(progress))
    Box(
        modifier
            .fillMaxWidth()
            .padding(start = 22.dp, top = fieldTop, end = fieldEnd)
    ) {
        Glass(
            Modifier.fillMaxWidth().height(fieldHeight),
            shape = RoundedCornerShape(32.dp),
            variant = GlassVariant.Standard
        ) {
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxSize().focusRequester(focusRequester),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                textStyle = TextStyle(color = colors.text, fontSize = 16.sp, lineHeight = 20.sp),
                cursorBrush = SolidColor(colors.accent),
                decorationBox = { innerTextField ->
                    Row(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SoftIconButton(
                            onClick = { if (query.isBlank()) focusRequester.requestFocus() else submit() },
                            modifier = Modifier.size(40.dp)
                        ) {
                            LocalizedIcon(Icons.Rounded.Search, "搜索", Modifier.size(22.dp), tint = colors.text.copy(alpha = .82f))
                        }
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                LocalizedText(
                                    "节目、单集与创作者",
                                    color = colors.text.copy(alpha = .74f),
                                    fontSize = 16.sp,
                                    lineHeight = 20.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        }
                        if (query.isNotEmpty()) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(50))
                                    .glassTap { onQueryChange("") },
                                contentAlignment = Alignment.Center
                            ) {
                                LocalizedIcon(
                                    Icons.Rounded.Close,
                                    "清除搜索",
                                    Modifier.size(18.dp),
                                    tint = colors.secondaryText
                                )
                            }
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun PageHeader(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showBack) {
            SoftIconButton(onClick = onBack) {
                LocalizedIcon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
            }
        }
        LocalizedText(
            title,
            Modifier.weight(1f),
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 32.sp,
            maxLines = 2
        )
        Spacer(Modifier.size(48.dp))
    }
}

@Composable private fun ThemeWipeOverlay(
    incomingColor: Color,
    accentColor: Color,
    progress: Float,
    opacity: Float
) {
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = opacity }) {
        val extent = size.width + size.height
        val cut = progress.coerceIn(0f, 1f) * extent
        val veil = Brush.linearGradient(
            colors = listOf(
                incomingColor,
                androidx.compose.ui.graphics.lerp(incomingColor, accentColor, .18f),
                incomingColor
            ),
            start = Offset.Zero,
            end = Offset(size.width, size.height)
        )
        if (cut <= 0f) return@Canvas
        if (cut >= extent) {
            drawRect(veil)
            return@Canvas
        }

        val boundaryStart: Offset
        val boundaryEnd: Offset
        val path = Path()
        when {
            cut <= size.width -> {
                boundaryStart = Offset(cut, 0f)
                boundaryEnd = Offset(0f, cut)
                path.moveTo(0f, 0f)
                path.lineTo(boundaryStart.x, boundaryStart.y)
                path.lineTo(boundaryEnd.x, boundaryEnd.y)
            }
            cut <= size.height -> {
                boundaryStart = Offset(size.width, cut - size.width)
                boundaryEnd = Offset(0f, cut)
                path.moveTo(0f, 0f)
                path.lineTo(size.width, 0f)
                path.lineTo(boundaryStart.x, boundaryStart.y)
                path.lineTo(boundaryEnd.x, boundaryEnd.y)
            }
            else -> {
                boundaryStart = Offset(size.width, cut - size.width)
                boundaryEnd = Offset(cut - size.height, size.height)
                path.moveTo(0f, 0f)
                path.lineTo(size.width, 0f)
                path.lineTo(boundaryStart.x, boundaryStart.y)
                path.lineTo(boundaryEnd.x, boundaryEnd.y)
                path.lineTo(0f, size.height)
            }
        }
        path.close()
        drawPath(path, veil)
        drawLine(
            color = if (incomingColor.luminance() > .5f) {
                Color.Black.copy(alpha = .14f)
            } else {
                Color.White.copy(alpha = .30f)
            },
            start = boundaryStart,
            end = boundaryEnd,
            strokeWidth = 1.dp.toPx()
        )
    }
}
@Composable private fun Artwork(item: PodcastItem, size: Int) {
    val colors = CastflowTokens.colors
    AsyncImage(item.artwork, item.title, Modifier.size(size.dp).clip(RoundedCornerShape(14.dp)).background(colors.placeholder))
}

@Composable
private fun DownloadStatus(viewModel: CastflowViewModel, item: PodcastItem) {
    val entries by viewModel.downloadEntries.collectAsStateWithLifecycle()
    val colors = CastflowTokens.colors
    val context = LocalContext.current
    entries[item.id]?.let { entry ->
        Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val sizeInfo = if (entry.totalBytes > 0L && entry.completed) {
                    " · ${Formatter.formatShortFileSize(context, entry.totalBytes)}"
                } else ""
                androidx.compose.material3.Text(
                    localizedString(entry.status) + sizeInfo,
                    color = if (entry.retryable) colors.error else colors.secondaryText,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f)
                )
                if (entry.active) {
                    SoftTextButton(onClick = { viewModel.cancelDownload(item.id) }) {
                        LocalizedText("取消下载", color = colors.error, fontSize = 13.sp)
                    }
                }
                if (entry.retryable) {
                    SoftTextButton(onClick = { viewModel.retryDownload(item) }) {
                        LocalizedText("重试下载", fontSize = 13.sp)
                    }
                }
            }
            if (entry.active && entry.progressPercent in 0..100) {
                LinearProgressIndicator(
                    progress = { entry.progressPercent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.accent,
                    trackColor = colors.accentContainer
                )
            }
        }
    }
}
