package dev.podcast.nativeapp

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeDetails(
    initial: PodcastItem,
    api: Api,
    chapterRepository: ChapterRepository,
    isSaved: Boolean,
    isDownloaded: Boolean,
    isPlayed: Boolean,
    onDismiss: () -> Unit,
    onPlay: (PodcastItem) -> Unit,
    onPlayAt: (PodcastItem, Long) -> Unit,
    onPlayNext: (PodcastItem) -> Unit,
    onSave: (PodcastItem) -> Unit,
    onQueue: (PodcastItem) -> Unit,
    onDownload: (PodcastItem) -> Unit,
    onMark: (PodcastItem, Boolean) -> Unit
) {
    var item by remember(initial.id) { mutableStateOf(initial) }
    var error by remember(initial.id) { mutableStateOf<String?>(null) }
    var chapters by remember(initial.id) { mutableStateOf<List<EpisodeChapter>>(emptyList()) }

    LaunchedEffect(initial.id) {
        if (isAppleCatalogId(initial.id)) {
            try {
                val details = api.episode(initial.id)
                item = if (initial.audio.startsWith("content://")) {
                    details.copy(audio = initial.audio)
                } else {
                    mergeEpisodeMetadata(initial, details)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (initial.description.isBlank()) error = "详细介绍暂时无法加载"
            }
        }
        chapters = runCatching { chapterRepository.loadChapters(item) }.getOrDefault(emptyList())
    }

    val theme = CastflowTokens.colors
    val artworkColors = rememberArtworkColors(item.artwork)
    val colors = if (theme.isDark) ArtworkColors(theme.background, theme.text, theme.playerBackground) else artworkColors
    val context = LocalContext.current
    val timestamps = remember(item.description, item.duration) {
        ChapterParser.extractAllTimestamps(item.description, item.duration).take(12)
    }

    SoftSheet(onDismissRequest = onDismiss, containerColor = colors.background, contentColor = colors.foreground) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            AsyncImage(
                item.artwork,
                item.title,
                Modifier
                    .fillMaxWidth(.52f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .align(Alignment.CenterHorizontally)
            )
            Text(item.title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(item.author, color = colors.secondary, fontSize = 16.sp)
            val metaParts = buildList {
                formatEpisodeDate(item.pubDateMs).takeIf(String::isNotBlank)?.let(::add)
                if (item.duration > 0L) add(formatDurationShort(item.duration))
                if (item.fileSizeBytes > 0L) add(Formatter.formatShortFileSize(context, item.fileSizeBytes))
                if (isDownloaded) add(localizedString("已下载"))
                if (isPlayed) add(localizedString("已播放"))
            }
            if (metaParts.isNotEmpty()) {
                Text(metaParts.joinToString(" · "), color = colors.secondary, fontSize = 13.sp)
            }
            SoftFilledButton(
                onClick = { onPlay(item); onDismiss() },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = colors.foreground, contentColor = colors.background)
            ) {
                LocalizedText("播放单集")
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SoftTextButton(onClick = { onPlayNext(item); onDismiss() }) {
                    LocalizedText("插播下一集", color = colors.foreground)
                }
                SoftTextButton(onClick = { onQueue(item) }) {
                    LocalizedText("稍后播放", color = colors.foreground)
                }
                SoftTextButton(onClick = { onSave(item) }) {
                    LocalizedText(if (isSaved) "取消保存" else "保存", color = colors.foreground)
                }
                SoftTextButton(onClick = { onDownload(item) }) {
                    LocalizedText(if (isDownloaded) "删除下载" else "下载", color = colors.foreground)
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SoftTextButton(onClick = { onMark(item, !isPlayed) }) {
                    LocalizedText(if (isPlayed) "标为未播放" else "标为已播放", color = colors.foreground)
                }
                val shareTarget = item.url.ifBlank { item.audio }.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                SoftTextButton(
                    enabled = shareTarget != null,
                    onClick = {
                        shareTarget?.let { url ->
                            context.startActivity(
                                android.content.Intent.createChooser(
                                    android.content.Intent(android.content.Intent.ACTION_SEND)
                                        .setType("text/plain")
                                        .putExtra(android.content.Intent.EXTRA_TEXT, "${item.title}\n$url"),
                                    uiText("分享单集", context)
                                )
                            )
                        }
                    }
                ) {
                    LocalizedText("分享", color = colors.foreground)
                }
            }

            if (chapters.isNotEmpty()) {
                LocalizedText("章节", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    chapters.take(8).forEach { chapter ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.foreground.copy(alpha = .08f))
                                .glassTap { onPlayAt(item, chapter.startMs); onDismiss() }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(clock(chapter.startMs), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.secondary)
                            Text(chapter.title, fontSize = 14.sp, maxLines = 1)
                        }
                    }
                }
            } else if (timestamps.isNotEmpty()) {
                LocalizedText("快速跳转时间点", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    timestamps.forEach { (label, ms) ->
                        Text(
                            label,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.foreground.copy(alpha = .10f))
                                .glassTap { onPlayAt(item, ms); onDismiss() }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.foreground
                        )
                    }
                }
            }

            error?.let { LocalizedText(it) }
            val renderedDesc = remember(item.description) {
                android.text.Html.fromHtml(item.description, 0).toString().trim()
            }
            if (renderedDesc.isNotBlank()) {
                Text(renderedDesc, fontSize = 15.sp, lineHeight = 23.sp)
            }
        }
    }
}
