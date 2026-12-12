package dev.podcast.nativeapp

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp as lerpFloat
import coil.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

internal fun clock(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

private class PlayerMorphShape(
    private val progress: State<Float>,
    private val sourceHeight: Float,
    private val destinationRadii: List<Float>
) : Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val radii = playerSurfaceCornerRadii(sourceHeight, destinationRadii, progress.value)
        val maxRadius = minOf(size.width, size.height) / 2f
        fun radius(index: Int): CornerRadius {
            val r = radii[index].coerceIn(0f, maxRadius)
            return CornerRadius(r, r)
        }
        val path = Path().apply {
            addRoundRect(
                RoundRect(
                    0f,
                    0f,
                    size.width,
                    size.height,
                    radius(0),
                    radius(1),
                    radius(2),
                    radius(3)
                )
            )
        }
        return Outline.Generic(path)
    }
}

@Composable
private fun MorphBoundsLayout(
    progress: State<Float>,
    source: Rect,
    viewport: Size,
    content: @Composable () -> Unit
) {
    Layout(content = content, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
        val bounds = playerContainerBounds(source, viewport, progress.value)
        val left = bounds.left.roundToInt()
        val top = bounds.top.roundToInt()
        val width = (bounds.right.roundToInt() - left).coerceAtLeast(1)
        val height = (bounds.bottom.roundToInt() - top).coerceAtLeast(1)
        val childConstraints = Constraints.fixed(width, height)
        val placeables = measurables.map { it.measure(childConstraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEach { it.place(left, top) }
        }
    }
}

@Composable
private fun PlayerMorphGlassShell(
    progress: State<Float>,
    source: Rect,
    viewport: Size,
    shape: Shape
) {
    MorphBoundsLayout(progress = progress, source = source, viewport = viewport) {
        Glass(
            Modifier.fillMaxSize(),
            shape = shape,
            variant = GlassVariant.Standard
        ) {}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayer(
    item: PodcastItem,
    show: PodcastItem?,
    onShow: (PodcastItem) -> Unit,
    overlayOpen: Boolean,
    playing: Boolean,
    loading: Boolean,
    player: Player?,
    subtitles: SubtitleManager,
    chapterRepository: ChapterRepository,
    playbackPreferences: PlaybackPreferences,
    localStore: LocalPodcastStore,
    isSaved: Boolean,
    isDownloaded: Boolean,
    expandProgress: MutableFloatState,
    sourceBounds: Rect?,
    sourceCoverBounds: Rect?,
    onDismiss: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    onQueue: () -> Unit,
    onSave: () -> Unit,
    onDownload: () -> Unit,
    onEpisodeInfo: () -> Unit,
    onSleep: (Int) -> Unit,
    onExtendSleep: (Int) -> Unit,
    onSleepEndOfEpisode: () -> Unit,
    onStatusCoverage: (Boolean) -> Unit,
    playerGlass: HazeState = remember { HazeState() }
) {
    val extracted = rememberArtworkColors(item.artwork)
    val palette = extracted.copy(background = extracted.playerBackground, foreground = Color.White)
    val theme = CastflowTokens.colors
    val context = LocalContext.current
    val background by animateColorAsState(palette.background.copy(alpha = 1f), label = "playerBackdrop")
    val pageGlass = LocalGlassState.current
    var menu by remember { mutableStateOf(false) }
    var normalMenuAnchor by remember { mutableStateOf<Rect?>(null) }
    var subtitleMenuAnchor by remember { mutableStateOf<Rect?>(null) }
    var sleep by remember { mutableStateOf(false) }
    var speedSheet by remember { mutableStateOf(false) }
    var effectsSheet by remember { mutableStateOf(false) }
    var chaptersSheet by remember(item.id) { mutableStateOf(false) }
    val playbackSettings by playbackPreferences.state.collectAsStateWithLifecycle()
    val sleepTimer by PlaybackRuntimeState.sleepTimer.collectAsStateWithLifecycle()
    val activeSpeed by PlaybackRuntimeState.activeSpeed.collectAsStateWithLifecycle()
    val activeAudioConfig by PlaybackRuntimeState.activeAudioConfig.collectAsStateWithLifecycle()
    val usingShowOverride by PlaybackRuntimeState.usingShowOverride.collectAsStateWithLifecycle()
    val localRevision by localStore.revision.collectAsStateWithLifecycle()
    val showSettings = remember(item.showId, localRevision) {
        item.showId.takeIf(String::isNotBlank)?.let(localStore::showSettings)
    }
    var episodeChapters by remember(item.id) { mutableStateOf<List<EpisodeChapter>>(emptyList()) }
    var currentPosForChapters by remember(item.id) { mutableLongStateOf(0L) }
    var actualDuration by remember(item.id) { mutableLongStateOf(0L) }
    val chapterDuration = actualDuration.takeIf { it > 0 } ?: item.duration
    val measuredCoverBounds = remember { AtomicReference<Rect?>(null) }
    val subtitleState by subtitles.state.collectAsStateWithLifecycle()
    val subtitleEnabled by subtitles.enabled.collectAsStateWithLifecycle()
    val subtitleModel by subtitles.modelState.collectAsStateWithLifecycle()
    var subtitlesOpen by remember(item.id) { mutableStateOf(false) }
    val subtitleProgress by animateFloatAsState(
        targetValue = if (subtitlesOpen) 1f else 0f,
        animationSpec = tween(420, easing = MotionTokens.enter),
        label = "subtitleMode"
    )
    LaunchedEffect(item.id) {
        val position = player
            ?.takeIf { it.currentMediaItem?.mediaId == item.id }
            ?.currentPosition
            ?.coerceAtLeast(0L)
            ?: 0L
        currentPosForChapters = position
        subtitles.load(item, position)
    }
    DisposableEffect(player, item.id) {
        fun updateChapterPosition() {
            val active = player?.takeIf { it.currentMediaItem?.mediaId == item.id }
            currentPosForChapters = active?.currentPosition?.coerceAtLeast(0L) ?: 0L
            actualDuration = active?.duration?.coerceAtLeast(0L) ?: 0L
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = updateChapterPosition()
        }
        updateChapterPosition()
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(item.id, item.description, item.chaptersUrl, chapterDuration) {
        episodeChapters = chapterRepository.loadChapters(item.copy(duration = chapterDuration))
    }
    LaunchedEffect(player, item.id, playing, episodeChapters.size) {
        if (episodeChapters.isNotEmpty() && player != null) {
            while (true) {
                val active = player.takeIf { it.currentMediaItem?.mediaId == item.id }
                currentPosForChapters = active?.currentPosition?.coerceAtLeast(0L) ?: 0L
                if (!playing) break
                delay(1_000)
            }
        }
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    if (window.width <= 0 || window.height <= 0) return
    val viewport = Size(window.width.toFloat(), window.height.toFloat())
    val heightPx = viewport.height
    val screenWidth = viewport.width
    val heightDp = with(density) { window.height.toDp() }
    val widthDp = with(density) { window.width.toDp() }
    val shortLayout = heightDp < 680.dp || density.fontScale > 1.15f
    val coverDp = minOf(
        (widthDp - 60.dp).coerceAtLeast(0.dp) * .88f,
        heightDp * if (shortLayout) .23f else .43f
    )
    val coverSide = with(density) { coverDp.toPx() }
    val coverScale = animateFloatAsState(
        targetValue = if (playing) 1.035f else .965f,
        animationSpec = tween(480, easing = MotionTokens.enter),
        label = "playbackCoverScale"
    )
    val fallbackRadius = with(density) { 32.dp.toPx() }
    val cornerRadii = screenCornerRadii(fallbackRadius)
    val statusHeight = WindowInsets.statusBars.getTop(density).toFloat()
    val sourceContainer = remember(window, sourceBounds) {
        sourceBounds ?: Rect(
            16.dp.value * density.density,
            heightPx - 70.dp.value * density.density,
            screenWidth - 16.dp.value * density.density,
            heightPx - 20.dp.value * density.density
        )
    }
    val sourceCover = remember(window, sourceCoverBounds, sourceContainer) {
        sourceCoverBounds ?: Rect(
            sourceContainer.left + 11.dp.value * density.density,
            sourceContainer.center.y - 14.5f * density.density,
            sourceContainer.left + 40.dp.value * density.density,
            sourceContainer.center.y + 14.5f * density.density
        )
    }
    val fallbackCoverBounds = Rect(
        (screenWidth - coverSide) / 2f,
        statusHeight + 70.dp.value * density.density,
        (screenWidth + coverSide) / 2f,
        statusHeight + 70.dp.value * density.density + coverSide
    )
    val morphShape = remember(expandProgress, sourceContainer, cornerRadii) {
        PlayerMorphShape(expandProgress, sourceContainer.height, cornerRadii)
    }
    val velocity = remember { VelocityTracker() }
    var animationJob by remember { mutableStateOf<Job?>(null) }
    var dragStartProgress by remember { mutableFloatStateOf(1f) }
    var dragDistance by remember { mutableFloatStateOf(0f) }
    var closing by remember { mutableStateOf(false) }
    var trackingBack by remember { mutableStateOf(false) }
    val closeLabel = stringResource(R.string.collapse_player)
    val coverageCallback by rememberUpdatedState(onStatusCoverage)
    val travelPx = heightPx.coerceAtLeast(1f)

    fun settleToProgress(target: Float, animation: AnimationSpec<Float>, initialVelocity: Float = 0f) {
        animationJob?.cancel()
        closing = target < .5f
        animationJob = scope.launch {
            animatePlayerProgress(expandProgress, target, animation, initialVelocity)
            if (target < .5f) onDismiss() else closing = false
        }
    }

    fun recoverPlayer(initialVelocity: Float = 0f) {
        settleToProgress(1f, MotionTokens.playerRecover(), initialVelocity)
    }

    fun closePlayer(initialVelocity: Float = 0f) {
        if (closing || trackingBack) return
        settleToProgress(0f, MotionTokens.playerCollapse(), initialVelocity)
    }

    LaunchedEffect(Unit) {
        animationJob = scope.launch {
            animatePlayerProgress(expandProgress, 1f, MotionTokens.playerExpand())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            animationJob?.cancel()
            coverageCallback(false)
        }
    }
    LaunchedEffect(sourceContainer, statusHeight) {
        snapshotFlow {
            val p = expandProgress.floatValue.coerceIn(0f, 1f)
            scaleRectAboutCenter(sourceContainer, 1f - .06f * p, viewport).top * (1f - p) <= statusHeight
        }.collect { coverageCallback(it) }
    }

    val anySheetOpen = overlayOpen || menu || speedSheet || sleep || effectsSheet || chaptersSheet
    if (Build.VERSION.SDK_INT >= 33) {
        PredictiveBackHandler(enabled = !anySheetOpen && !closing && !subtitlesOpen) { events ->
            trackingBack = true
            try {
                animationJob?.cancel()
                events.collect { event ->
                    expandProgress.floatValue = PlayerGesturePolicy.backProgress(event.progress)
                }
            } catch (cancel: CancellationException) {
                recoverPlayer()
                throw cancel
            } finally {
                trackingBack = false
            }
            closePlayer()
        }
    } else {
        BackHandler(enabled = !anySheetOpen && !closing && !subtitlesOpen) { closePlayer() }
    }
    BackHandler(enabled = subtitlesOpen && !anySheetOpen) { subtitlesOpen = false }

    val showMorphGlass by remember { derivedStateOf { expandProgress.floatValue < .999f } }
    CompositionLocalProvider(LocalGlassState provides playerGlass) {
        Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(travelPx, sourceContainer, subtitlesOpen, anySheetOpen) {
                    if (subtitlesOpen || anySheetOpen) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                        val pointerId = down.id
                        var lastY = down.position.y
                        var dragging = false
                        var completed = false
                        var dragTarget = expandProgress.floatValue.coerceIn(0f, 1f)
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                if (dragging && !closing && !trackingBack) {
                                    val initialVelocity = PlayerGesturePolicy.progressVelocity(
                                        velocity.calculateVelocity().y,
                                        travelPx
                                    )
                                    if (PlayerGesturePolicy.releaseToCollapsed(dragTarget, initialVelocity)) {
                                        closePlayer(initialVelocity)
                                    } else {
                                        recoverPlayer(initialVelocity)
                                    }
                                }
                                completed = true
                                break
                            }
                            val deltaY = change.position.y - lastY
                            lastY = change.position.y
                            if (!dragging && abs(change.position.y - down.position.y) > viewConfiguration.touchSlop) {
                                dragging = true
                                dragStartProgress = expandProgress.floatValue.coerceIn(0f, 1f)
                                dragTarget = dragStartProgress
                                dragDistance = 0f
                                velocity.resetTracking()
                                animationJob?.cancel()
                            }
                            if (dragging && !closing && !trackingBack) {
                                change.consume()
                                dragDistance += deltaY
                                velocity.addPosition(change.uptimeMillis, Offset(0f, dragDistance))
                                dragTarget = PlayerGesturePolicy.progressForDrag(
                                    dragStartProgress,
                                    dragDistance,
                                    travelPx
                                )
                                expandProgress.floatValue = dragTarget
                            }
                        }
                        if (!completed && dragging && !closing && !trackingBack) recoverPlayer()
                    }
                }
        ) {
            if (showMorphGlass) {
                CompositionLocalProvider(LocalGlassState provides pageGlass) {
                    PlayerMorphGlassShell(
                        progress = expandProgress,
                        source = sourceContainer,
                        viewport = viewport,
                        shape = morphShape
                    )
                }
            }
            Box(Modifier.fillMaxSize().hazeSource(playerGlass)) {
            MorphBoundsLayout(
                progress = expandProgress,
                source = sourceContainer,
                viewport = viewport
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(morphShape),
                    contentAlignment = Alignment.TopStart
                ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = playerSurfaceTintAlpha(expandProgress.floatValue)
                        }
                        .background(background)
                )
                Box(
                    Modifier
                        .requiredSize(widthDp, heightDp)
                        .graphicsLayer {
                            val content = playerContentProgress(expandProgress.floatValue)
                            alpha = content
                            translationY = (1f - content) * 16.dp.toPx()
                        }
                ) {
                    CompositionLocalProvider(LocalContentColor provides palette.foreground) {
                        Box(Modifier.fillMaxSize()) {
                            if (subtitleProgress > .001f) {
                                SubtitleCompactHeader(
                                    item = item,
                                    show = show,
                                    onShow = onShow,
                                    onEpisodeInfo = onEpisodeInfo,
                                    isSaved = isSaved,
                                    progress = subtitleProgress,
                                    palette = palette,
                                    onSave = onSave,
                                    onMore = { menu = true },
                                    onMenuAnchor = { subtitleMenuAnchor = it },
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .systemBarsPadding()
                                        .padding(start = 24.dp, top = 54.dp, end = 24.dp)
                                )
                            }
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .systemBarsPadding()
                                    .padding(horizontal = 30.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .semantics { contentDescription = closeLabel }
                                        .glassTap { closePlayer() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        Modifier
                                            .size(48.dp, 4.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(palette.foreground.copy(alpha = .4f))
                                    )
                                }
                                Spacer(Modifier.height(22.dp * (1f - subtitleProgress)))
                                Spacer(Modifier.size(coverDp * (1f - subtitleProgress)))
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .then(
                                            if (shortLayout && subtitleProgress < .5f) {
                                                Modifier.verticalScroll(rememberScrollState())
                                            } else Modifier
                                        )
                                ) {
                                    Row(
                                        Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                alpha = 1f - subtitleProgress
                                                translationY = subtitleProgress * 18.dp.toPx()
                                                scaleX = 1f - subtitleProgress * .04f
                                                scaleY = 1f - subtitleProgress * .04f
                                            },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        NormalPlayerIdentity(
                                            item = item,
                                            show = show,
                                            onShow = onShow,
                                            onEpisodeInfo = onEpisodeInfo,
                                            isSaved = isSaved,
                                            coverSize = coverDp,
                                            palette = palette,
                                            onSave = onSave,
                                            onMore = { menu = true },
                                            onMenuAnchor = { normalMenuAnchor = it },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (subtitleProgress > .001f) {
                                        InlineSubtitleContent(
                                            item = item,
                                            state = subtitleState,
                                            modelState = subtitleModel,
                                            onDeviceEnabled = subtitleEnabled,
                                            player = player,
                                            foreground = palette.foreground,
                                            progress = subtitleProgress,
                                            onSeek = onSeek,
                                            onStartOnDevice = {
                                                val position = player
                                                    ?.takeIf { it.currentMediaItem?.mediaId == item.id }
                                                    ?.currentPosition
                                                    ?.coerceAtLeast(0L)
                                                    ?: 0L
                                                subtitles.startOnDevice(item, position)
                                            },
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(top = 72.dp, bottom = 4.dp)
                                        )
                                    }
                                }
                                if (episodeChapters.isNotEmpty() && subtitleProgress < .5f) {
                                    val activeChapter = ChapterParser.currentChapterIndex(episodeChapters, currentPosForChapters)
                                        .takeIf { it in episodeChapters.indices }
                                        ?.let { episodeChapters[it] }

                                    Row(
                                        Modifier
                                            .padding(top = 6.dp, bottom = 2.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(palette.foreground.copy(alpha = .12f))
                                            .glassTap { chaptersSheet = true }
                                            .padding(horizontal = 12.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        LocalizedIcon(Icons.AutoMirrored.Rounded.FormatListBulleted, null, Modifier.size(14.dp), tint = palette.foreground.copy(alpha = .85f))
                                        Text(
                                            activeChapter?.title ?: localizedString("章节"),
                                            color = palette.foreground.copy(alpha = .90f),
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                key(item.id) { PlaybackTimeline(player, item.id, palette, onSeek) }
                                val sideControl = lerp(64.dp, 42.dp, subtitleProgress)
                                val playControl = lerp(84.dp, 52.dp, subtitleProgress)
                                val sideIcon = lerp(40.dp, 27.dp, subtitleProgress)
                                val playIcon = lerp(76.dp, 46.dp, subtitleProgress)
                                val rewindMs = playbackSettings.rewindSeconds * 1_000L
                                val forwardMs = playbackSettings.forwardSeconds * 1_000L
                                val effectsActive = activeAudioConfig.skipSilence || activeAudioConfig.loudnessBoost || activeAudioConfig.monoAudio
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = lerp(if (shortLayout) 10.dp else 28.dp, 6.dp, subtitleProgress)),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(
                                                palette.foreground.copy(
                                                    alpha = if (kotlin.math.abs(activeSpeed - 1f) > 0.02f) .18f else .08f
                                                )
                                            )
                                            .glassTap { speedSheet = true }
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            formatSpeedLabel(activeSpeed),
                                            color = palette.foreground,
                                            fontSize = lerpFloat(14f, 12f, subtitleProgress).sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    SoftIconButton(
                                        onClick = {
                                            player?.let {
                                                onSeek((it.currentPosition - rewindMs).coerceAtLeast(0))
                                            }
                                        },
                                        Modifier.size(sideControl),
                                        enabled = player?.currentMediaItem?.mediaId == item.id &&
                                            player.isCurrentMediaItemSeekable && player.duration > 0
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            LocalizedIcon(Icons.Rounded.Replay, "快退", Modifier.size(sideIcon))
                                            Text(
                                                playbackSettings.rewindSeconds.toString(),
                                                color = palette.foreground,
                                                fontSize = lerpFloat(10f, 8f, subtitleProgress).sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(top = 3.dp)
                                            )
                                        }
                                    }
                                    SoftIconButton(onToggle, Modifier.size(playControl), enabled = !loading) {
                                        if (loading) {
                                            PlaybackLoading(lerp(48.dp, 32.dp, subtitleProgress), palette.foreground)
                                        } else {
                                            LocalizedIcon(
                                                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                if (playing) "暂停" else "播放",
                                                Modifier.size(playIcon)
                                            )
                                        }
                                    }
                                    SoftIconButton(
                                        onClick = {
                                            player?.let {
                                                onSeek((it.currentPosition + forwardMs).coerceAtMost(it.duration))
                                            }
                                        },
                                        Modifier.size(sideControl),
                                        enabled = player?.currentMediaItem?.mediaId == item.id &&
                                            player.isCurrentMediaItemSeekable && player.duration > 0
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            LocalizedIcon(Icons.Rounded.Refresh, "快进", Modifier.size(sideIcon))
                                            Text(
                                                playbackSettings.forwardSeconds.toString(),
                                                color = palette.foreground,
                                                fontSize = lerpFloat(10f, 8f, subtitleProgress).sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(top = 3.dp)
                                            )
                                        }
                                    }
                                    Box(
                                        Modifier
                                            .size(lerp(44.dp, 36.dp, subtitleProgress))
                                            .clip(CircleShape)
                                            .background(palette.foreground.copy(alpha = if (effectsActive) .20f else .08f))
                                            .glassTap { effectsSheet = true },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        LocalizedIcon(
                                            Icons.Rounded.GraphicEq,
                                            "音频增强",
                                            Modifier.size(lerp(24.dp, 20.dp, subtitleProgress)),
                                            tint = palette.foreground
                                        )
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().padding(bottom = lerp(24.dp, 10.dp, subtitleProgress)),
                                    horizontalArrangement = Arrangement.SpaceAround,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier
                                            .size(lerp(46.dp, 40.dp, subtitleProgress))
                                            .clip(CircleShape)
                                            .background(
                                                palette.foreground.copy(
                                                    alpha = .08f + .10f * subtitleProgress
                                                )
                                            )
                                            .glassTap { subtitlesOpen = !subtitlesOpen },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        LocalizedIcon(
                                            Icons.Rounded.Subtitles,
                                            if (subtitlesOpen) "返回大图标播放页" else "前往字幕播放页",
                                            Modifier.size(lerp(26.dp, 22.dp, subtitleProgress)),
                                            tint = palette.foreground
                                        )
                                    }
                                    Box(
                                        Modifier
                                            .size(lerp(46.dp, 40.dp, subtitleProgress))
                                            .clip(CircleShape)
                                            .background(
                                                palette.foreground.copy(
                                                    alpha = if (episodeChapters.isNotEmpty()) .14f else .06f
                                                )
                                            )
                                            .glassTap { chaptersSheet = true },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        LocalizedIcon(
                                            Icons.AutoMirrored.Rounded.FormatListBulleted,
                                            stringResource(R.string.player_chapters_notes),
                                            Modifier.size(lerp(24.dp, 20.dp, subtitleProgress)),
                                            tint = palette.foreground
                                        )
                                    }
                                    Row(
                                        Modifier
                                            .height(lerp(46.dp, 40.dp, subtitleProgress))
                                            .clip(RoundedCornerShape(23.dp))
                                            .background(
                                                palette.foreground.copy(
                                                    alpha = if (sleepTimer.active) .20f else .06f
                                                )
                                            )
                                            .glassTap { sleep = true }
                                            .padding(horizontal = if (sleepTimer.active) 12.dp else 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        LocalizedIcon(
                                            Icons.Rounded.Bedtime,
                                            "睡眠定时",
                                            Modifier.size(lerp(24.dp, 20.dp, subtitleProgress)),
                                            tint = palette.foreground
                                        )
                                        if (sleepTimer.active) {
                                            Text(
                                                if (sleepTimer.endOfEpisode) localizedString("本集") else clock(sleepTimer.remainingMs),
                                                color = palette.foreground,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                    SoftIconButton(onClick = onQueue) {
                                        LocalizedIcon(Icons.AutoMirrored.Rounded.QueueMusic, "待播列表")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }

            Box(
                Modifier
                    .offset(
                        x = (widthDp - coverDp) / 2f,
                        y = with(density) { statusHeight.toDp() } + 70.dp
                    )
                    .size(coverDp)
                    .onGloballyPositioned {
                        if (subtitleProgress < .05f) {
                            measuredCoverBounds.set(it.boundsInWindow())
                        }
                    }
            )

            val compactCoverSide = with(density) { 58.dp.toPx() }
            val compactCoverBounds = Rect(
                left = 24.dp.value * density.density,
                top = statusHeight + 54.dp.value * density.density,
                right = 24.dp.value * density.density + compactCoverSide,
                bottom = statusHeight + 54.dp.value * density.density + compactCoverSide
            )
            AsyncImage(
                remember(item.artwork) {
                    coil.request.ImageRequest.Builder(context)
                        .data(item.artwork)
                        .size(1024)
                        .crossfade(false)
                        .build()
                },
                item.title,
                Modifier
                    .size(coverDp)
                    .graphicsLayer {
                        val p = expandProgress.floatValue.coerceIn(0f, 1f)
                        val scaledSource = sourceCover
                        val breathing = 1f + (coverScale.value - 1f) * p * (1f - subtitleProgress)
                        val normalCover = measuredCoverBounds.get() ?: fallbackCoverBounds
                        val targetCover = lerpPlayerRect(
                            normalCover,
                            compactCoverBounds,
                            subtitleProgress
                        )
                        val geometry = coverLayerGeometry(
                            scaledSource,
                            targetCover,
                            p,
                            breathing
                        )
                        val sx = (geometry.width / coverSide).coerceAtLeast(.001f)
                        val sy = (geometry.height / coverSide).coerceAtLeast(.001f)
                        val averageScale = (sx + sy) / 2f
                        transformOrigin = TransformOrigin.Center
                        scaleX = sx
                        scaleY = sy
                        translationX = geometry.centerX - coverSide / 2f
                        translationY = geometry.centerY - coverSide / 2f
                        val fullRadius = lerpFloat(15.dp.toPx(), 7.dp.toPx(), subtitleProgress)
                        val visualRadius = 7.dp.toPx() + (fullRadius - 7.dp.toPx()) * p
                        shape = RoundedCornerShape((visualRadius / averageScale).toDp())
                        clip = true
                        val coverSurface = 1f - playerGlassProgress(p)
                        shadowElevation = (8.dp * coverSurface * (1f - subtitleProgress)).toPx()
                    }
                    .glassTap(onEpisodeInfo)
            )

            // Transparent mini controls must not intercept the full-player footer.
            if (showMorphGlass) Box(
                Modifier
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            sourceContainer.left.roundToInt(),
                            sourceContainer.top.roundToInt()
                        )
                    }
                    .width(with(density) { sourceContainer.width.toDp() })
                    .height(with(density) { sourceContainer.height.toDp() })
                    .graphicsLayer {
                        alpha = miniControlAlpha(expandProgress.floatValue)
                    }
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(Modifier.width(38.dp))
                    Column(Modifier.weight(1f)) {
                        androidx.compose.material3.Text(
                            item.title,
                            color = theme.text,
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        androidx.compose.material3.Text(
                            item.author,
                            color = theme.secondaryText,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    SoftIconButton(onToggle, Modifier.size(34.dp), enabled = !loading) {
                        if (loading) PlaybackLoading(22.dp, theme.text)
                        else LocalizedIcon(
                            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (playing) "暂停" else "播放",
                            Modifier.size(25.dp),
                            tint = theme.text
                        )
                    }
                    SoftIconButton(onNext, Modifier.size(32.dp)) {
                        LocalizedIcon(Icons.Rounded.SkipNext, "下一集", Modifier.size(24.dp), tint = theme.text)
                    }
                }
            }
            }

        }

        if (menu) {
            val menuAnchor = if (subtitleProgress >= .5f) subtitleMenuAnchor else normalMenuAnchor
            menuAnchor?.let { anchor ->
                GlassMenu(
                    anchorBounds = anchor,
                    actions = buildList {
                        add(GlassMenuAction("单集详情", Icons.Rounded.Info) { onEpisodeInfo() })
                        add(GlassMenuAction("章节", Icons.AutoMirrored.Rounded.FormatListBulleted) { chaptersSheet = true })
                        add(GlassMenuAction("音频增强", Icons.Rounded.GraphicEq) { effectsSheet = true })
                        add(GlassMenuAction("播放速度", Icons.Rounded.Speed) { speedSheet = true })
                        add(GlassMenuAction("睡眠定时", Icons.Rounded.Bedtime, dividerAfter = true) { sleep = true })
                        add(
                            GlassMenuAction(
                                if (isDownloaded) "删除下载" else "下载",
                                if (isDownloaded) Icons.Rounded.Delete else Icons.Rounded.Download
                            ) { onDownload() }
                        )
                    },
                    onDismiss = { menu = false },
                    inline = true
                )
            }
        }
        if (speedSheet) {
            PlaybackSpeedSheet(
                currentSpeed = activeSpeed,
                showId = item.showId,
                hasShowCustomSpeed = showSettings?.customSpeed != null,
                onApplyGlobal = { rate ->
                    playbackPreferences.update { it.copy(defaultSpeed = rate) }
                    onSpeed(rate)
                    PlaybackService.active?.applyAudioPreferences()
                },
                onApplyShow = { rate ->
                    if (item.showId.isNotBlank()) {
                        localStore.updateShowSettings(item.showId) { it.copy(customSpeed = rate) }
                        onSpeed(rate)
                        PlaybackService.active?.applyAudioPreferences()
                    }
                },
                onClearShowSpeed = {
                    if (item.showId.isNotBlank()) {
                        localStore.updateShowSettings(item.showId) { it.copy(customSpeed = null) }
                        onSpeed(playbackSettings.defaultSpeed)
                        PlaybackService.active?.applyAudioPreferences()
                    }
                },
                onDismiss = { speedSheet = false }
            )
        }
        if (effectsSheet) {
            AudioEffectsSheet(
                settings = playbackSettings,
                showOverrideActive = usingShowOverride && showSettings?.useCustomEffects == true,
                activeConfig = activeAudioConfig,
                onToggleSkipSilence = { enabled ->
                    if (showSettings?.useCustomEffects == true && item.showId.isNotBlank()) {
                        localStore.updateShowSettings(item.showId) { it.copy(skipSilence = enabled) }
                    } else {
                        playbackPreferences.update { it.copy(skipSilence = enabled) }
                    }
                    PlaybackService.active?.applyAudioPreferences()
                },
                onToggleLoudness = { enabled ->
                    if (showSettings?.useCustomEffects == true && item.showId.isNotBlank()) {
                        localStore.updateShowSettings(item.showId) { it.copy(loudnessBoost = enabled) }
                    } else {
                        playbackPreferences.update { it.copy(loudnessBoost = enabled) }
                    }
                    PlaybackService.active?.applyAudioPreferences()
                },
                onToggleMono = { enabled ->
                    if (showSettings?.useCustomEffects == true && item.showId.isNotBlank()) {
                        localStore.updateShowSettings(item.showId) { it.copy(monoAudio = enabled) }
                    } else {
                        playbackPreferences.update { it.copy(monoAudio = enabled) }
                    }
                    PlaybackService.active?.applyAudioPreferences()
                },
                onToggleRewindAfterPause = { enabled ->
                    playbackPreferences.update { it.copy(rewindAfterPause = enabled) }
                },
                onSelectRewindSeconds = { sec ->
                    playbackPreferences.update { it.copy(rewindSeconds = sec) }
                },
                onSelectForwardSeconds = { sec ->
                    playbackPreferences.update { it.copy(forwardSeconds = sec) }
                },
                onClearShowOverride = {
                    if (item.showId.isNotBlank()) {
                        localStore.updateShowSettings(item.showId) { it.copy(useCustomEffects = false) }
                        PlaybackService.active?.applyAudioPreferences()
                    }
                },
                onDismiss = { effectsSheet = false }
            )
        }
        if (sleep) {
            SleepTimerSheet(
                timerState = sleepTimer,
                onSetMinutes = onSleep,
                onExtendMinutes = onExtendSleep,
                onSetEndOfEpisode = onSleepEndOfEpisode,
                onCancel = { onSleep(0) },
                onDismiss = { sleep = false }
            )
        }
        if (chaptersSheet) {
            ChaptersSheet(
                chapters = episodeChapters,
                currentPositionMs = currentPosForChapters,
                episodeDurationMs = chapterDuration,
                description = item.description,
                onSeek = onSeek,
                onDismiss = { chaptersSheet = false }
            )
        }
        }
    }
}

@Composable
private fun PlayerShowLink(
    show: PodcastItem?,
    author: String,
    palette: ArtworkColors,
    compact: Boolean,
    onShow: (PodcastItem) -> Unit
) {
    val link = if (show != null) Modifier.glassTap { onShow(show) } else Modifier
    Row(link.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            show?.title?.ifBlank { author } ?: author,
            modifier = Modifier.weight(1f, fill = false),
            fontSize = if (compact) 12.sp else 18.sp,
            lineHeight = if (compact) 15.sp else 22.sp,
            color = palette.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (show != null) {
            Icon(Icons.Rounded.ChevronRight, stringResource(R.string.player_open_show),
                Modifier.size(if (compact) 16.dp else 20.dp), tint = palette.secondary)
        }
    }
}

@Composable
private fun NormalPlayerIdentity(
    item: PodcastItem,
    show: PodcastItem?,
    onShow: (PodcastItem) -> Unit,
    onEpisodeInfo: () -> Unit,
    isSaved: Boolean,
    coverSize: androidx.compose.ui.unit.Dp,
    palette: ArtworkColors,
    onSave: () -> Unit,
    onMore: () -> Unit,
    onMenuAnchor: (Rect) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            var titleOverflows by remember(item.id, item.title, coverSize) { mutableStateOf(false) }
            Box(Modifier.glassTap(onEpisodeInfo)) {
                androidx.compose.material3.Text(
                    item.title,
                    modifier = Modifier.fillMaxWidth().clipToBounds().then(
                        if (titleOverflows) Modifier.basicMarquee(
                            initialDelayMillis = 1_400,
                            repeatDelayMillis = 2_000,
                            velocity = 18.dp
                        ) else Modifier
                    ),
                    fontSize = 22.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (titleOverflows) 1 else 2,
                    softWrap = !titleOverflows,
                    overflow = if (titleOverflows) TextOverflow.Clip else TextOverflow.Ellipsis,
                    onTextLayout = { if (!titleOverflows) titleOverflows = it.hasVisualOverflow }
                )
            }
            PlayerShowLink(show, item.author, palette, compact = false, onShow)
        }
        Spacer(Modifier.width(12.dp))
        Row(Modifier.offset(x = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SoftIconButton(
                onSave,
                Modifier.background(palette.foreground.copy(alpha = if (isSaved) .22f else .12f), RoundedCornerShape(50))
            ) {
                LocalizedIcon(
                    if (isSaved) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    if (isSaved) "取消保存" else "保存单集"
                )
            }
            SoftIconButton(
                onClick = onMore,
                modifier = Modifier.onGloballyPositioned { onMenuAnchor(it.boundsInWindow()) }
            ) {
                LocalizedIcon(Icons.Rounded.MoreVert, "更多播放操作")
            }
        }
    }
}

@Composable
private fun SubtitleCompactHeader(
    item: PodcastItem,
    show: PodcastItem?,
    onShow: (PodcastItem) -> Unit,
    onEpisodeInfo: () -> Unit,
    isSaved: Boolean,
    progress: Float,
    palette: ArtworkColors,
    onSave: () -> Unit,
    onMore: () -> Unit,
    onMenuAnchor: (Rect) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(58.dp)
            .graphicsLayer {
                alpha = progress
                translationY = (1f - progress) * -10.dp.toPx()
                val scale = .94f + progress * .06f
                scaleX = scale
                scaleY = scale
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.size(58.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                item.title,
                modifier = Modifier.glassTap(onEpisodeInfo),
                fontSize = 16.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            PlayerShowLink(show, item.author, palette, compact = true, onShow)
        }
        SoftIconButton(onSave, Modifier.size(38.dp)) {
            LocalizedIcon(
                if (isSaved) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                if (isSaved) "取消保存" else "保存单集",
                Modifier.size(21.dp)
            )
        }
        SoftIconButton(
            onClick = onMore,
            modifier = Modifier
                .size(38.dp)
                .onGloballyPositioned { onMenuAnchor(it.boundsInWindow()) }
        ) {
            LocalizedIcon(Icons.Rounded.MoreVert, "更多播放操作", Modifier.size(21.dp))
        }
    }
}

@Composable
private fun InlineSubtitleContent(
    item: PodcastItem,
    state: SubtitleUiState,
    modelState: SubtitleModelState,
    onDeviceEnabled: Boolean,
    player: Player?,
    foreground: Color,
    progress: Float,
    onSeek: (Long) -> Unit,
    onStartOnDevice: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier.graphicsLayer {
            alpha = progress
            translationY = (1f - progress) * 24.dp.toPx()
            val scale = .97f + progress * .03f
            scaleX = scale
            scaleY = scale
        }
    ) {
        when (state) {
            SubtitleUiState.Idle -> SubtitleLoading(foreground, "正在载入字幕", Modifier.fillMaxSize())
            is SubtitleUiState.Loading -> SubtitleLoading(
                foreground,
                "正在载入原生字幕",
                Modifier.fillMaxSize()
            )
            is SubtitleUiState.Ready -> TranscriptCueList(
                cues = state.subtitle.cues,
                episodeId = item.id,
                player = player,
                foreground = foreground,
                onSeek = onSeek,
                modifier = Modifier.fillMaxSize()
            )
            is SubtitleUiState.Transcribing -> Column(Modifier.fillMaxSize()) {
                LocalizedText(
                    when (state.stage) {
                        TranscriptionStage.PreparingAudio -> "正在连接字幕音频"
                        TranscriptionStage.Recognizing -> "正在使用 Moonshine 识别字幕"
                        TranscriptionStage.Finalizing -> "正在整理端侧字幕"
                    },
                    color = foreground.copy(alpha = .54f),
                    fontSize = 12.sp
                )
                LinearProgressIndicator(
                    progress = { state.progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 8.dp),
                    color = foreground.copy(alpha = .78f),
                    trackColor = foreground.copy(alpha = .11f)
                )
                if (state.cues.isEmpty()) {
                    SubtitleLoading(foreground, "Moonshine 正在识别", Modifier.weight(1f))
                } else {
                    TranscriptCueList(
                        cues = state.cues,
                        episodeId = item.id,
                        player = player,
                        foreground = foreground,
                        onSeek = onSeek,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            is SubtitleUiState.Unavailable -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LocalizedText(
                    state.reason,
                    color = foreground.copy(alpha = .66f),
                    fontSize = 14.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                if (state.modelReady) {
                    SoftFilledButton(
                        onClick = onStartOnDevice,
                        modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = foreground,
                            contentColor = Color(0xFF3B3937)
                        )
                    ) {
                        LocalizedText("使用端侧模型识别字幕", fontSize = 14.sp)
                    }
                } else {
                    LocalizedText(
                        if (onDeviceEnabled) {
                            "Moonshine 模型尚未下载，请在设置中下载"
                        } else {
                            "端侧字幕默认关闭，可在设置中开启并下载 Moonshine 模型"
                        },
                        modifier = Modifier.padding(top = 12.dp),
                        color = foreground.copy(alpha = .46f),
                        fontSize = 12.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
            is SubtitleUiState.Failed -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LocalizedText(
                    state.message,
                    color = foreground.copy(alpha = .70f),
                    fontSize = 14.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                if (modelState.ready) {
                    SoftTextButton(onClick = onStartOnDevice, modifier = Modifier.padding(top = 10.dp)) {
                        LocalizedText("重试端侧识别", color = foreground, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

internal fun lerpPlayerRect(start: Rect, end: Rect, fraction: Float): Rect {
    val t = fraction.coerceIn(0f, 1f)
    return Rect(
        left = start.left + (end.left - start.left) * t,
        top = start.top + (end.top - start.top) * t,
        right = start.right + (end.right - start.right) * t,
        bottom = start.bottom + (end.bottom - start.bottom) * t
    )
}

@Composable
private fun SubtitleLoading(color: Color, label: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier = Modifier.size(32.dp),
                color = color.copy(alpha = .78f),
                strokeWidth = 2.dp
            )
            LocalizedText(
                label,
                modifier = Modifier.padding(top = 16.dp),
                color = color.copy(alpha = .6f),
                fontSize = 14.sp
            )
        }
    }
}

@Composable
private fun TranscriptCueList(
    cues: List<SubtitleCue>,
    episodeId: String,
    player: Player?,
    foreground: Color,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val listState = rememberLazyListState()
    var position by remember(episodeId) { mutableLongStateOf(0L) }
    var moving by remember(episodeId) { mutableStateOf(false) }
    val currentIndex by remember(cues) {
        derivedStateOf { currentCueIndex(cues, position) }
    }
    DisposableEffect(player, episodeId) {
        fun update() {
            val active = player?.takeIf { it.currentMediaItem?.mediaId == episodeId }
            position = active?.currentPosition?.coerceAtLeast(0L) ?: 0L
            moving = active?.isPlaying == true
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = update()
        }
        update()
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(player, episodeId, moving, lifecycle) {
        if (moving && player != null) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val active = player.takeIf { it.currentMediaItem?.mediaId == episodeId }
                    position = active?.currentPosition?.coerceAtLeast(0L) ?: 0L
                    delay(160)
                }
            }
        }
    }
    LaunchedEffect(currentIndex) {
        val target = currentIndex
        if (target < 0 || listState.isScrollInProgress) return@LaunchedEffect
        withFrameNanos { }
        val layout = listState.layoutInfo
        val viewportStart = layout.viewportStartOffset
        val viewportSize = (layout.viewportEndOffset - viewportStart).coerceAtLeast(1)
        val anchor = viewportStart + (viewportSize * .30f)
        val item = layout.visibleItemsInfo.firstOrNull { it.index == target }
        if (item == null) {
            listState.animateScrollToItem(target, -anchor.roundToInt())
            return@LaunchedEffect
        }
        val delta = item.offset - anchor
        if (abs(delta) <= .5f) return@LaunchedEffect
        if (abs(delta) > viewportSize * .72f) {
            listState.scrollToItem(target, -anchor.roundToInt())
        } else {
            val duration = (380 + abs(delta) / viewportSize * 520f)
                .roundToInt()
                .coerceIn(420, 760)
            listState.animateScrollBy(
                delta,
                tween(duration, easing = MotionTokens.enter)
            )
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp)
    ) {
        itemsIndexed(
            cues,
            key = { index, cue -> "${cue.startMs}:$index" }
        ) { index, cue ->
            val active = index == currentIndex
            val past = index < currentIndex
            val emphasis by animateFloatAsState(
                if (active) 1f else 0f,
                tween(360, easing = MotionTokens.enter),
                label = "cueEmphasis"
            )
            val baseAlpha = if (past) .26f else .46f
            Text(
                cue.text,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .glassTap { onSeek(cue.startMs) }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .graphicsLayer {
                        val scale = .975f + emphasis * .025f
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin.Center
                    },
                color = foreground.copy(
                    alpha = (baseAlpha + (1f - baseAlpha) * emphasis).coerceIn(0f, 1f)
                ),
                fontFamily = FontFamily.Serif,
                fontSize = lerpFloat(17f, 19f, emphasis).sp,
                lineHeight = 27.sp,
                fontWeight = if (emphasis > .55f) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}

internal fun currentCueIndex(cues: List<SubtitleCue>, positionMs: Long): Int {
    if (cues.isEmpty()) return -1
    var low = 0
    var high = cues.lastIndex
    var found = -1
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (cues[middle].startMs <= positionMs) {
            found = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    if (found < 0) return -1
    if (found == cues.lastIndex && positionMs > cues[found].endMs + 2_000L) return -1
    return found
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackTimeline(player: Player?, episodeId: String, palette: ArtworkColors, onSeek: (Long) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var duration by remember { mutableLongStateOf(0) }
    var position by remember { mutableLongStateOf(0) }
    var seekable by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    DisposableEffect(player, episodeId) {
        fun update() {
            val active = player?.takeIf { it.currentMediaItem?.mediaId == episodeId }
            duration = active?.duration?.coerceAtLeast(0) ?: 0
            position = active?.currentPosition?.coerceAtLeast(0) ?: 0
            seekable = duration > 0 && active?.isCurrentMediaItemSeekable == true
            moving = active?.isPlaying == true
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = update()
        }
        update()
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(player, moving, lifecycle) {
        if (moving && player != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                position = player.currentPosition.coerceAtLeast(0)
                delay(500)
            }
        }
    }
    var preview by remember(seekable) { mutableStateOf<Float?>(null) }
    val shown = preview?.toLong()?.coerceIn(0, duration) ?: position
    val range = duration.coerceAtLeast(1).toFloat()
    val thickness by animateDpAsState(if (preview == null) 5.dp else 9.dp, tween(140), label = "scrubThickness")
    val progressLabel = stringResource(R.string.playback_progress)
    Slider(
        value = shown.toFloat().coerceIn(0f, range),
        onValueChange = { preview = it },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = progressLabel },
        enabled = seekable,
        valueRange = 0f..range,
        onValueChangeFinished = {
            if (seekable && player?.currentMediaItem?.mediaId == episodeId) preview?.let {
                position = it.toLong().coerceIn(0, duration)
                onSeek(position)
            }
            preview = null
        },
        thumb = {},
        track = { slider ->
            Box(Modifier.fillMaxWidth().height(thickness).clip(RoundedCornerShape(50))
                .background(palette.foreground.copy(alpha = .20f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((slider.value / range).coerceIn(0f, 1f))
                    .background(palette.foreground.copy(alpha = if (preview == null) .78f else 1f)))
            }
        }
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(clock(shown), color = palette.secondary)
        Text(if (duration > 0) "−" + clock(duration - shown) else "—", color = palette.secondary)
    }
}
