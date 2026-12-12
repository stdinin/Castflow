package dev.podcast.nativeapp

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun EpisodeNotes(description: String, durationMs: Long, accent: Color, onSeek: (Long) -> Unit) {
    val seek = rememberUpdatedState(onSeek)
    val text = remember(description, durationMs, accent) {
        val plain = ChapterParser.plainNotes(description)
        val styles = TextLinkStyles(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold,
            textDecoration = TextDecoration.Underline))
        buildAnnotatedString {
            append(plain)
            ChapterParser.timestampRanges(plain, durationMs).forEach { (range, ms) ->
                addLink(LinkAnnotation.Clickable("seek:$ms", styles) { seek.value(ms) }, range.first, range.last + 1)
            }
        }
    }
    if (text.isBlank()) Text(stringResource(R.string.player_no_notes), fontSize = 15.sp)
    else Text(text, fontSize = 15.sp, lineHeight = 24.sp)
}

@Composable
internal fun ChaptersSheet(
    chapters: List<EpisodeChapter>,
    currentPositionMs: Long,
    episodeDurationMs: Long,
    description: String,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CastflowTokens.colors
    val activeIndex = ChapterParser.currentChapterIndex(chapters, currentPositionMs)
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val notesIndex = chapters.size.coerceAtLeast(1)
    // Locate the current chapter once on open. Do not interrupt someone reading the notes.
    LaunchedEffect(chapters) {
        if (activeIndex > 0) list.scrollToItem(activeIndex)
    }
    fun jump(ms: Long) {
        onSeek(ms)
        onDismiss()
    }
    SoftSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (chapters.isEmpty()) R.string.player_time_jump else R.string.enh_chapters),
                    modifier = Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold
                )
                if (activeIndex >= 0) {
                    SoftTextButton(onClick = { scope.launch { list.scrollToItem(activeIndex) } }) {
                        Text(stringResource(R.string.player_current_chapter), color = colors.accent, fontSize = 13.sp)
                    }
                }
                SoftTextButton(onClick = { scope.launch { list.scrollToItem(notesIndex) } }) {
                    Text(stringResource(R.string.player_notes), color = colors.accent, fontSize = 13.sp)
                }
            }
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (chapters.isEmpty()) {
                    item {
                        val points = remember(episodeDurationMs) { ChapterParser.quickSeekPoints(episodeDurationMs) }
                        LocalizedText("当前单集未包含章节信息", color = colors.secondaryText,
                            modifier = Modifier.padding(vertical = 8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(points) { ms ->
                                Text(clock(ms), color = colors.accent, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(colors.muted)
                                        .glassTap { jump(ms) }.padding(12.dp))
                            }
                        }
                    }
                }
                itemsIndexed(chapters, key = { index, _ -> index }) { index, chapter ->
                    val active = index == activeIndex
                    val duration = ChapterParser.chapterDurationMs(chapters, index, episodeDurationMs)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(if (active) colors.accentContainer else colors.muted)
                            .glassTap { jump(chapter.startMs) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(clock(chapter.startMs), color = if (active) colors.accent else colors.secondaryText,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Column(Modifier.weight(1f)) {
                            Text(chapter.title, color = if (active) colors.accent else colors.text,
                                fontSize = 15.sp, lineHeight = 21.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                            if (duration > 0) {
                                val time = if (active) {
                                    val elapsed = (currentPositionMs - chapter.startMs).coerceIn(0L, duration)
                                    "${clock(elapsed)} / ${clock(duration)}"
                                } else clock(duration)
                                Text(time, color = colors.secondaryText, fontSize = 12.sp)
                            }
                        }
                    }
                }
                item {
                    Text(stringResource(R.string.player_notes), fontWeight = FontWeight.Bold,
                        fontSize = 19.sp, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
                    EpisodeNotes(description, episodeDurationMs, colors.accent, ::jump)
                }
            }
        }
    }
}
