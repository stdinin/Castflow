package dev.podcast.nativeapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import coil.compose.AsyncImage
import kotlin.math.round

@Composable
fun PlaybackSpeedSheet(
    currentSpeed: Float,
    showId: String,
    hasShowCustomSpeed: Boolean,
    onApplyGlobal: (Float) -> Unit,
    onApplyShow: (Float) -> Unit,
    onClearShowSpeed: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    var speed by remember(currentSpeed) {
        mutableFloatStateOf(currentSpeed.coerceIn(PlaybackPreferences.MIN_SPEED, PlaybackPreferences.MAX_SPEED))
    }
    var applyToShowOnly by remember(showId, hasShowCustomSpeed) {
        mutableStateOf(showId.isNotBlank() && hasShowCustomSpeed)
    }

    fun commit(value: Float) {
        val snapped = (round(value * 20f) / 20f).coerceIn(PlaybackPreferences.MIN_SPEED, PlaybackPreferences.MAX_SPEED)
        speed = snapped
        if (applyToShowOnly && showId.isNotBlank()) onApplyShow(snapped) else onApplyGlobal(snapped)
    }

    SoftSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LocalizedText("播放速度", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    formatSpeedLabel(speed),
                    color = colors.accent,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SoftIconButton(
                    onClick = { commit(speed - 0.1f) },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.muted)
                ) {
                    LocalizedIcon(Icons.Rounded.Remove, "减速", Modifier.size(20.dp), tint = colors.text)
                }
                Slider(
                    value = speed,
                    onValueChange = { speed = (round(it * 20f) / 20f).coerceIn(PlaybackPreferences.MIN_SPEED, PlaybackPreferences.MAX_SPEED) },
                    onValueChangeFinished = { commit(speed) },
                    valueRange = PlaybackPreferences.MIN_SPEED..PlaybackPreferences.MAX_SPEED,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = colors.accent,
                        activeTrackColor = colors.accent,
                        inactiveTrackColor = colors.dividerStrong
                    )
                )
                SoftIconButton(
                    onClick = { commit(speed + 0.1f) },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.muted)
                ) {
                    LocalizedIcon(Icons.Rounded.Add, "加速", Modifier.size(20.dp), tint = colors.text)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaybackPreferences.speedPresets.chunked(4).forEach { rowPresets ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowPresets.forEach { preset ->
                            val selected = kotlin.math.abs(speed - preset) < 0.025f
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) colors.accentContainer else colors.muted)
                                    .border(
                                        1.dp,
                                        if (selected) colors.choiceBorder else Color.Transparent,
                                        RoundedCornerShape(14.dp)
                                    )
                                    .glassTap { commit(preset) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    formatSpeedLabel(preset),
                                    color = if (selected) colors.accent else colors.text,
                                    fontSize = 14.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
            if (showId.isNotBlank()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.muted)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        LocalizedText("仅应用于当前节目", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        LocalizedText("为该节目记住独立倍速", fontSize = 13.sp, color = colors.secondaryText)
                    }
                    GlassToggle(
                        checked = applyToShowOnly,
                        onCheckedChange = { checked ->
                            applyToShowOnly = checked
                            if (checked) onApplyShow(speed) else onClearShowSpeed()
                        }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
fun AudioEffectsSheet(
    settings: PlaybackSettingsState,
    showOverrideActive: Boolean,
    activeConfig: PlaybackAudioConfig,
    onToggleSkipSilence: (Boolean) -> Unit,
    onToggleLoudness: (Boolean) -> Unit,
    onToggleMono: (Boolean) -> Unit,
    onToggleRewindAfterPause: (Boolean) -> Unit,
    onSelectRewindSeconds: (Int) -> Unit,
    onSelectForwardSeconds: (Int) -> Unit,
    onClearShowOverride: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    SoftSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LocalizedText("音频增强与跳转", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (showOverrideActive) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.accentContainer)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LocalizedText("当前正在使用该节目的专属音效", Modifier.weight(1f), color = colors.accent, fontSize = 13.sp)
                    SoftTextButton(onClick = onClearShowOverride) {
                        LocalizedText("恢复全局", color = colors.accent, fontSize = 13.sp)
                    }
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.muted)
            ) {
                SheetToggleRow(
                    title = "跳过静音",
                    subtitle = "自动缩短播客中的空白停顿",
                    icon = Icons.Rounded.GraphicEq,
                    checked = activeConfig.skipSilence,
                    onCheckedChange = onToggleSkipSilence
                )
                HorizontalDivider(Modifier.padding(start = 56.dp, end = 16.dp), color = colors.divider)
                SheetToggleRow(
                    title = "人声增强",
                    subtitle = "适度提升对话响度，嘈杂环境更清晰",
                    icon = Icons.Rounded.Equalizer,
                    checked = activeConfig.loudnessBoost,
                    onCheckedChange = onToggleLoudness
                )
                HorizontalDivider(Modifier.padding(start = 56.dp, end = 16.dp), color = colors.divider)
                SheetToggleRow(
                    title = "单声道混音",
                    subtitle = "合并左右声道，适合单耳佩戴耳机",
                    icon = Icons.Rounded.Headphones,
                    checked = activeConfig.monoAudio,
                    onCheckedChange = onToggleMono
                )
                HorizontalDivider(Modifier.padding(start = 56.dp, end = 16.dp), color = colors.divider)
                SheetToggleRow(
                    title = "暂停后智能回退",
                    subtitle = "暂停超过一分钟恢复播放时自动微幅回退",
                    icon = Icons.Rounded.Replay,
                    checked = settings.rewindAfterPause,
                    onCheckedChange = onToggleRewindAfterPause
                )
            }
            LocalizedText("快退时长", color = colors.secondaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 30, 45).forEach { sec ->
                    IntervalChoicePill(
                        seconds = sec,
                        selected = settings.rewindSeconds == sec,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelectRewindSeconds(sec) }
                    )
                }
            }
            LocalizedText("快进时长", color = colors.secondaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 15, 30, 45, 60).forEach { sec ->
                    IntervalChoicePill(
                        seconds = sec,
                        selected = settings.forwardSeconds == sec,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelectForwardSeconds(sec) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
fun SleepTimerSheet(
    timerState: SleepTimerState,
    onSetMinutes: (Int) -> Unit,
    onExtendMinutes: (Int) -> Unit,
    onSetEndOfEpisode: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    SoftSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LocalizedText("睡眠定时", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (timerState.active) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.accentContainer)
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (timerState.endOfEpisode) {
                        LocalizedText("本集播放结束后暂停", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
                    } else {
                        Text(
                            clock(timerState.remainingMs),
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.accent
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SoftTextButton(onClick = { onExtendMinutes(5) }) {
                                Text("+5m", color = colors.accent, fontWeight = FontWeight.SemiBold)
                            }
                            SoftTextButton(onClick = { onExtendMinutes(10) }) {
                                Text("+10m", color = colors.accent, fontWeight = FontWeight.SemiBold)
                            }
                            SoftTextButton(onClick = { onExtendMinutes(15) }) {
                                Text("+15m", color = colors.accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    SoftTextButton(onClick = { onCancel(); onDismiss() }) {
                        LocalizedText("取消定时", color = colors.error)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 30, 45, 60).chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { minutes ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.muted)
                                    .glassTap { onSetMinutes(minutes); onDismiss() },
                                contentAlignment = Alignment.Center
                            ) {
                                LocalizedText("$minutes 分钟", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (timerState.endOfEpisode) colors.accentContainer else colors.muted)
                        .glassTap { onSetEndOfEpisode(); onDismiss() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LocalizedIcon(
                        Icons.Rounded.Bedtime,
                        null,
                        Modifier.size(20.dp),
                        tint = if (timerState.endOfEpisode) colors.accent else colors.text
                    )
                    LocalizedText(
                        "本集结束时暂停",
                        Modifier.weight(1f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (timerState.endOfEpisode) colors.accent else colors.text
                    )
                    if (timerState.endOfEpisode) {
                        LocalizedIcon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = colors.accent)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
fun ChaptersSheet(
    chapters: List<EpisodeChapter>,
    currentPositionMs: Long,
    episodeDurationMs: Long,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    val activeIndex = remember(chapters, currentPositionMs) {
        ChapterParser.currentChapterIndex(chapters, currentPositionMs)
    }
    SoftSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 10.dp)
        ) {
            LocalizedText("章节", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            if (chapters.isEmpty()) {
                LocalizedText("当前单集未包含章节信息", color = colors.secondaryText, modifier = Modifier.padding(vertical = 24.dp))
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(chapters, key = { index, ch -> "${ch.startMs}:$index" }) { index, chapter ->
                        val active = index == activeIndex
                        val durationMs = ChapterParser.chapterDurationMs(chapters, index, episodeDurationMs)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) colors.accentContainer else colors.muted)
                                .glassTap { onSeek(chapter.startMs); onDismiss() }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                clock(chapter.startMs),
                                color = if (active) colors.accent else colors.secondaryText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    chapter.title,
                                    color = if (active) colors.accent else colors.text,
                                    fontSize = 15.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (durationMs > 0L) {
                                    Text(
                                        formatDurationShort(durationMs),
                                        color = colors.secondaryText,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                            if (active) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(colors.accent))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
fun EnhancedQueueSheet(
    entries: List<MediaItem>,
    currentIndex: Int,
    currentPositionMs: Long,
    speed: Float,
    playedIds: Set<String>,
    onSelectIndex: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onRemovePlayed: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    val remainingMs = remember(entries, currentIndex, currentPositionMs, speed) {
        val durations = entries.map { it.mediaMetadata.extras?.getLong(EXTRA_DURATION, 0L) ?: 0L }
        remainingQueueDurationMs(durations, currentIndex, currentPositionMs, speed)
    }
    SoftSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    LocalizedText("待播列表", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    if (entries.isNotEmpty()) {
                        val remainingLabel = if (remainingMs > 0L) " · ${formatDurationShort(remainingMs)}" else ""
                        Text(
                            "${entries.size}$remainingLabel",
                            color = colors.secondaryText,
                            fontSize = 13.sp
                        )
                    }
                }
                if (entries.any { it.mediaId in playedIds }) {
                    SoftTextButton(onClick = onRemovePlayed) {
                        LocalizedText("移除已播", fontSize = 13.sp)
                    }
                }
                if (entries.isNotEmpty()) {
                    SoftIconButton(onClick = onClearAll, modifier = Modifier.size(40.dp)) {
                        LocalizedIcon(Icons.Rounded.DeleteSweep, "清空队列", Modifier.size(22.dp), tint = colors.error)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (entries.isEmpty()) {
                LocalizedText("尚无待播单集", color = colors.secondaryText, modifier = Modifier.padding(vertical = 28.dp))
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(entries, key = { index, item -> "${item.mediaId}:$index" }) { index, media ->
                        val active = index == currentIndex
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) colors.accentContainer else colors.muted)
                                .glassTap { onSelectIndex(index); onDismiss() }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AsyncImage(
                                media.mediaMetadata.artworkUri?.toString().orEmpty(),
                                null,
                                Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.placeholder)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    media.mediaMetadata.title?.toString().orEmpty().ifBlank { localizedString("单集") },
                                    color = if (active) colors.accent else colors.text,
                                    fontSize = 14.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = media.mediaMetadata.artist?.toString().orEmpty()
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        subtitle,
                                        color = colors.secondaryText,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            SoftIconButton(
                                onClick = { onMove(index, index - 1) },
                                enabled = index > 0,
                                modifier = Modifier.size(34.dp)
                            ) {
                                LocalizedIcon(Icons.Rounded.ArrowUpward, "上移", Modifier.size(18.dp))
                            }
                            SoftIconButton(
                                onClick = { onMove(index, index + 1) },
                                enabled = index < entries.lastIndex,
                                modifier = Modifier.size(34.dp)
                            ) {
                                LocalizedIcon(Icons.Rounded.ArrowDownward, "下移", Modifier.size(18.dp))
                            }
                            SoftIconButton(
                                onClick = { onRemove(index) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                LocalizedIcon(Icons.Rounded.Close, "移除", Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun SheetToggleRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = CastflowTokens.colors
    Row(
        Modifier
            .fillMaxWidth()
            .glassTap { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(32.dp)
                .background(colors.elevated.copy(alpha = if (colors.isDark) .50f else .68f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            LocalizedIcon(icon, null, Modifier.size(18.dp), tint = colors.text)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            LocalizedText(title, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            LocalizedText(subtitle, color = colors.secondaryText, fontSize = 12.sp)
        }
        GlassToggle(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun IntervalChoicePill(
    seconds: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = CastflowTokens.colors
    Box(
        modifier
            .height(38.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.accentContainer else colors.muted)
            .border(
                1.dp,
                if (selected) colors.choiceBorder else Color.Transparent,
                RoundedCornerShape(14.dp)
            )
            .glassTap(onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "${seconds}s",
            color = if (selected) colors.accent else colors.text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}
