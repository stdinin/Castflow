package dev.podcast.nativeapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable
fun SoftFilterPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    localize: Boolean = true,
    inkOverride: Color? = null,
    onClick: () -> Unit
) {
    val colors = CastflowTokens.colors
    val pillBackground = when {
        inkOverride != null && selected -> inkOverride.copy(alpha = .18f)
        inkOverride != null -> inkOverride.copy(alpha = .08f)
        selected -> colors.accentContainer
        else -> colors.muted
    }
    val pillBorder = when {
        inkOverride != null && selected -> inkOverride.copy(alpha = .36f)
        inkOverride != null -> inkOverride.copy(alpha = .14f)
        selected -> colors.choiceBorder
        else -> colors.divider
    }
    val pillText = when {
        inkOverride != null && selected -> inkOverride
        inkOverride != null -> inkOverride.copy(alpha = .86f)
        selected -> colors.accent
        else -> colors.text
    }
    Box(
        modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(pillBackground)
            .border(
                1.dp,
                pillBorder,
                RoundedCornerShape(17.dp)
            )
            .glassTap(onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        if (localize) {
            LocalizedText(
                label,
                color = pillText,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
        } else {
            Text(
                label,
                color = pillText,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SubscribeRssSheet(
    initialUrl: String = "",
    existingTags: List<String>,
    previewState: RssPreviewState,
    onPreview: (String) -> Unit,
    onSubscribe: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    val context = LocalContext.current
    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl) }
    var groupTag by remember { mutableStateOf("") }
    var clipboardCandidate by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val clip = runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
        if (looksLikeFeedUrl(clip)) {
            clipboardCandidate = clip
            if (urlInput.isBlank()) urlInput = clip
        }
    }

    SoftSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(colors.accentContainer),
                    contentAlignment = Alignment.Center
                ) {
                    LocalizedIcon(Icons.Rounded.RssFeed, null, Modifier.size(20.dp), tint = colors.accent)
                }
                Column(Modifier.weight(1f)) {
                    LocalizedText("订阅 RSS 播客", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    LocalizedText("支持 RSS 2.0 与 Atom 订阅链接", fontSize = 13.sp, color = colors.secondaryText)
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .background(colors.muted)
                    .border(1.dp, colors.dividerStrong, RoundedCornerShape(25.dp))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = TextStyle(color = colors.text, fontSize = 15.sp),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (urlInput.isNotBlank()) onPreview(urlInput) }),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (urlInput.isEmpty()) {
                                Text("https://example.com/feed.xml", color = colors.secondaryText, fontSize = 15.sp)
                            }
                            inner()
                        }
                    }
                )
                if (clipboardCandidate.isNotBlank() && clipboardCandidate != urlInput) {
                    SoftIconButton(onClick = { urlInput = clipboardCandidate }, modifier = Modifier.size(36.dp)) {
                        LocalizedIcon(Icons.Rounded.ContentPaste, "粘贴链接", Modifier.size(18.dp), tint = colors.accent)
                    }
                }
            }

            SoftFilledButton(
                onClick = { onPreview(urlInput) },
                enabled = urlInput.isNotBlank() && previewState !is RssPreviewState.Loading,
                modifier = Modifier.fillMaxWidth()
            ) {
                LocalizedText("解析订阅源")
            }

            when (previewState) {
                RssPreviewState.Idle -> Unit
                RssPreviewState.Loading -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LocalizedText("正在解析订阅源", color = colors.secondaryText, fontSize = 13.sp)
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.accent,
                            trackColor = colors.accentContainer
                        )
                    }
                }
                is RssPreviewState.Failed -> {
                    LocalizedText(previewState.message, color = colors.error, fontSize = 14.sp)
                }
                is RssPreviewState.Ready -> {
                    val show = previewState.feed.show
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(colors.muted)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                show.artwork,
                                show.title,
                                Modifier
                                    .size(68.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.placeholder)
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(show.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (show.author.isNotBlank()) {
                                    Text(show.author, fontSize = 13.sp, color = colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                LocalizedText("${previewState.feed.episodes.size} 集单集", fontSize = 12.sp, color = colors.accent)
                            }
                        }
                        if (show.description.isNotBlank()) {
                            Text(
                                remember(show.description) {
                                    android.text.Html.fromHtml(show.description, 0).toString().trim()
                                },
                                color = colors.secondaryText,
                                fontSize = 13.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (existingTags.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                existingTags.forEach { tag ->
                                    SoftFilterPill(
                                        label = tag,
                                        selected = groupTag == tag,
                                        localize = false
                                    ) { groupTag = if (groupTag == tag) "" else tag }
                                }
                            }
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.elevated.copy(alpha = .7f))
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BasicTextField(
                                value = groupTag,
                                onValueChange = { groupTag = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                textStyle = TextStyle(color = colors.text, fontSize = 14.sp),
                                cursorBrush = SolidColor(colors.accent),
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (groupTag.isEmpty()) {
                                            LocalizedText("可选：添加分组标签", color = colors.secondaryText, fontSize = 14.sp)
                                        }
                                        inner()
                                    }
                                }
                            )
                        }
                        SoftFilledButton(
                            onClick = { onSubscribe(groupTag.trim()); onDismiss() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            LocalizedText(if (previewState.alreadySubscribed) "更新此订阅" else "订阅此播客")
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
fun OpmlImportSheet(
    state: OpmlImportUiState,
    subscribedUrls: Set<String>,
    onPickFile: () -> Unit,
    onExportOpml: () -> Unit,
    onImportSelected: (List<OpmlEntry>) -> Unit,
    onRetryFailures: () -> Unit,
    onViewShows: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    val selectedFlags = remember(state.entries) {
        mutableStateListOf<Boolean>().apply {
            state.entries.forEach { add(true) }
        }
    }
    val selectedEntries = state.entries.filterIndexed { index, entry ->
        selectedFlags.getOrNull(index) == true && entry.xmlUrl !in state.results
    }
    val allSelected = selectedFlags.isNotEmpty() && selectedFlags.all { it }

    SoftSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LocalizedText("OPML 订阅管理", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SoftFilledButton(
                    onClick = onPickFile,
                    enabled = !state.importing,
                    modifier = Modifier.weight(1f)
                ) {
                    LocalizedText("选择 OPML 文件")
                }
                SoftTextButton(
                    onClick = onExportOpml,
                    enabled = !state.importing,
                    modifier = Modifier.height(48.dp).background(colors.muted, RoundedCornerShape(24.dp))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LocalizedIcon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp), tint = colors.accent)
                        LocalizedText("导出 OPML", color = colors.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            state.error?.let { err ->
                LocalizedText(err, color = colors.error, fontSize = 14.sp)
            }

            if (state.importing || state.finished) {
                val fraction = if (state.totalCount > 0) state.completedCount.toFloat() / state.totalCount else 0f
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.muted)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LocalizedText(
                        when {
                            state.importing -> "正在导入 OPML 订阅"
                            state.successCount == 0 -> "OPML 导入失败"
                            state.failedCount > 0 -> "部分订阅源导入失败"
                            else -> "OPML 导入完成"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        stringResource(R.string.opml_import_progress, state.completedCount, state.totalCount, state.successCount, state.failedCount),
                        color = colors.secondaryText,
                        fontSize = 13.sp
                    )
                    if (state.importing) {
                        LinearProgressIndicator(
                            progress = { fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.accent,
                            trackColor = colors.accentContainer
                        )
                    }
                }
            }

            if (state.entries.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    LocalizedText("共发现 ${state.entries.size} 个订阅源", Modifier.weight(1f), color = colors.secondaryText, fontSize = 13.sp)
                    SoftTextButton(
                        enabled = !state.importing,
                        onClick = {
                            val next = !allSelected
                            for (i in selectedFlags.indices) selectedFlags[i] = next
                        }
                    ) {
                        LocalizedText(if (allSelected) "取消全选" else "全选", fontSize = 13.sp)
                    }
                }
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(state.entries, key = { index, item -> "${item.xmlUrl}:$index" }) { index, entry ->
                        val exists = rssSubscriptionKey(entry.xmlUrl) in subscribedUrls
                        val checked = selectedFlags.getOrNull(index) == true
                        val result = state.results[entry.xmlUrl]
                        val rowAction = if (state.importing) Modifier else Modifier.glassTap { selectedFlags[index] = !checked }
                        Row(
                            rowAction
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.muted)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                enabled = !state.importing,
                                onCheckedChange = { selectedFlags[index] = it }
                            )
                            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                                Text(entry.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val detailLine = listOfNotNull(
                                    entry.group.takeIf(String::isNotBlank),
                                    when {
                                        result?.error != null -> localizedString(result.error)
                                        result != null -> localizedString("${result.episodeCount} 集单集")
                                        exists -> localizedString("已订阅，导入时更新")
                                        else -> null
                                    }
                                ).joinToString(" · ")
                                if (detailLine.isNotBlank()) {
                                    Text(
                                        detailLine,
                                        fontSize = 12.sp,
                                        color = if (result?.error != null) colors.error else colors.secondaryText
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.finished && state.successCount > 0) {
                    SoftFilledButton(onClick = onViewShows, modifier = Modifier.fillMaxWidth()) {
                        LocalizedText("查看导入的节目")
                    }
                }
                if (state.finished && state.failedCount > 0) {
                    SoftTextButton(onClick = onRetryFailures, modifier = Modifier.fillMaxWidth()) {
                        LocalizedText("重试失败的订阅")
                    }
                }
                if (!state.finished || selectedEntries.isNotEmpty()) {
                    SoftFilledButton(
                        onClick = { onImportSelected(selectedEntries) },
                        enabled = selectedEntries.isNotEmpty() && !state.importing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        LocalizedText("导入所选订阅")
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
fun ShowSettingsSheet(
    show: PodcastItem,
    settings: ShowSettings,
    allTags: List<String>,
    onUpdateSettings: ((ShowSettings) -> ShowSettings) -> Unit,
    onRefreshRss: (() -> Unit)?,
    onMarkAllPlayed: (Boolean) -> Unit,
    onCopiedFeedUrl: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    val context = LocalContext.current
    var newTagInput by remember { mutableStateOf("") }

    SoftSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LocalizedText("节目设置", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(show.title, color = colors.secondaryText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)

            LocalizedText("分组标签", color = colors.secondaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            val combinedTags = (allTags + settings.tags).distinct()
            if (combinedTags.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    combinedTags.forEach { tag ->
                        val active = tag in settings.tags
                        SoftFilterPill(label = tag, selected = active, localize = false) {
                            onUpdateSettings { old ->
                                val next = if (active) old.tags - tag else old.tags + tag
                                old.copy(tags = next)
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.muted)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = newTagInput,
                        onValueChange = { newTagInput = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(color = colors.text, fontSize = 14.sp),
                        cursorBrush = SolidColor(colors.accent),
                        decorationBox = { inner ->
                            if (newTagInput.isEmpty()) LocalizedText("新建分组标签", color = colors.secondaryText, fontSize = 14.sp)
                            inner()
                        }
                    )
                }
                SoftIconButton(
                    onClick = {
                        val cleaned = newTagInput.trim()
                        if (cleaned.isNotBlank()) {
                            onUpdateSettings { it.copy(tags = it.tags + cleaned) }
                            newTagInput = ""
                        }
                    },
                    modifier = Modifier.size(42.dp).clip(CircleShape).background(colors.accentContainer)
                ) {
                    LocalizedIcon(Icons.Rounded.Add, "添加标签", Modifier.size(20.dp), tint = colors.accent)
                }
            }

            LocalizedText("专属播放速度", color = colors.secondaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SoftFilterPill(
                    label = "跟随全局",
                    selected = settings.customSpeed == null
                ) { onUpdateSettings { it.copy(customSpeed = null) } }
                listOf(0.8f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f).forEach { rate ->
                    SoftFilterPill(
                        label = formatSpeedLabel(rate),
                        selected = settings.customSpeed != null && kotlin.math.abs(settings.customSpeed - rate) < 0.02f,
                        localize = false
                    ) { onUpdateSettings { it.copy(customSpeed = rate) } }
                }
            }

            LocalizedText("跳过片头", color = colors.secondaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0, 15, 30, 45, 60, 90, 120).forEach { sec ->
                    SoftFilterPill(
                        label = if (sec == 0) localizedString("关闭") else "${sec}s",
                        selected = settings.skipIntroSeconds == sec,
                        localize = false
                    ) { onUpdateSettings { it.copy(skipIntroSeconds = sec) } }
                }
            }

            LocalizedText("跳过片尾", color = colors.secondaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0, 15, 30, 45, 60, 90, 120).forEach { sec ->
                    SoftFilterPill(
                        label = if (sec == 0) localizedString("关闭") else "${sec}s",
                        selected = settings.skipEndingSeconds == sec,
                        localize = false
                    ) { onUpdateSettings { it.copy(skipEndingSeconds = sec) } }
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.muted)
            ) {
                SheetToggleRow(
                    title = "使用独立音频增强",
                    subtitle = "覆盖全局跳静音、人声与单声道设置",
                    icon = Icons.Rounded.Equalizer,
                    checked = settings.useCustomEffects,
                    onCheckedChange = { enabled -> onUpdateSettings { it.copy(useCustomEffects = enabled) } }
                )
                if (settings.useCustomEffects) {
                    HorizontalDivider(Modifier.padding(start = 56.dp, end = 16.dp), color = colors.divider)
                    SheetToggleRow(
                        title = "跳过静音",
                        subtitle = "缩短空白停顿",
                        icon = Icons.Rounded.GraphicEq,
                        checked = settings.skipSilence,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(skipSilence = v) } }
                    )
                    HorizontalDivider(Modifier.padding(start = 56.dp, end = 16.dp), color = colors.divider)
                    SheetToggleRow(
                        title = "人声增强",
                        subtitle = "提升对话响度",
                        icon = Icons.Rounded.Equalizer,
                        checked = settings.loudnessBoost,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(loudnessBoost = v) } }
                    )
                    HorizontalDivider(Modifier.padding(start = 56.dp, end = 16.dp), color = colors.divider)
                    SheetToggleRow(
                        title = "单声道混音",
                        subtitle = "合并左右声道",
                        icon = Icons.Rounded.Headphones,
                        checked = settings.monoAudio,
                        onCheckedChange = { v -> onUpdateSettings { it.copy(monoAudio = v) } }
                    )
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.muted)
            ) {
                if (onRefreshRss != null) {
                    ShowSettingActionItem("刷新订阅源", Icons.Rounded.Refresh) {
                        onRefreshRss()
                        onDismiss()
                    }
                    HorizontalDivider(Modifier.padding(start = 52.dp, end = 16.dp), color = colors.divider)
                }
                if (show.feedUrl.isNotBlank()) {
                    ShowSettingActionItem("复制 RSS 链接", Icons.Rounded.ContentCopy) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("RSS Feed", show.feedUrl))
                        onCopiedFeedUrl()
                    }
                    HorizontalDivider(Modifier.padding(start = 52.dp, end = 16.dp), color = colors.divider)
                }
                ShowSettingActionItem("全部标为已播放", Icons.Rounded.DoneAll) {
                    onMarkAllPlayed(true)
                    onDismiss()
                }
                HorizontalDivider(Modifier.padding(start = 52.dp, end = 16.dp), color = colors.divider)
                ShowSettingActionItem("全部标为未播放", Icons.Rounded.Check) {
                    onMarkAllPlayed(false)
                    onDismiss()
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun ShowSettingActionItem(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val colors = CastflowTokens.colors
    Row(
        Modifier
            .fillMaxWidth()
            .glassTap(onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LocalizedIcon(icon, null, Modifier.size(20.dp), tint = colors.accent)
        LocalizedText(title, fontSize = 16.sp, color = colors.text)
    }
}
