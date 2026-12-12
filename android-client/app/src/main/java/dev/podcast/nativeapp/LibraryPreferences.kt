package dev.podcast.nativeapp

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.ImportExport
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class LibraryPreferences(context: Context) {
    val prefs = context.getSharedPreferences("library-layout", Context.MODE_PRIVATE)
    private val defaults = listOf("节目", "已保存", "最新单集", "最近播放", "下载")
    fun categories(): List<String> = runCatching {
        JSONArray(prefs.getString("categories", null)).let { a ->
            (0 until a.length()).map { a.getString(it) }.filter { it in defaults }
        }
    }.getOrDefault(defaults)

    fun categories(values: List<String>) {
        prefs.edit { putString("categories", JSONArray(values).toString()) }
    }

    fun pins(): List<PodcastItem> = runCatching {
        JSONArray(prefs.getString("pins", "[]")).items().map { a ->
            PodcastItem(
                id = a.getString("id"),
                type = "podcasts",
                title = a.getString("title"),
                author = a.getString("author"),
                artwork = a.getString("artwork"),
                audio = "",
                description = a.optString("description"),
                duration = 0,
                url = a.optString("url"),
                showId = a.optString("showId", a.getString("id")),
                feedUrl = a.optString("feedUrl")
            )
        }
    }.getOrDefault(emptyList())

    fun pins(values: List<PodcastItem>) {
        prefs.edit {
            putString(
                "pins",
                JSONArray().apply {
                    values.forEach {
                        put(
                            JSONObject()
                                .put("id", it.id)
                                .put("title", it.title)
                                .put("author", it.author)
                                .put("artwork", it.artwork)
                                .put("description", it.description)
                                .put("url", it.url)
                                .put("showId", it.showId)
                                .put("feedUrl", it.feedUrl)
                        )
                    }
                }.toString()
            )
        }
    }

    fun togglePin(item: PodcastItem) {
        val current = pins()
        pins(if (current.any { it.id == item.id }) current.filterNot { it.id == item.id } else current + item)
    }
}

@Composable
fun LibraryHubHeader(
    preferences: LibraryPreferences,
    revision: Int,
    rssCount: Int,
    refreshingRss: Boolean,
    onCategory: (String) -> Unit,
    onShow: (PodcastItem) -> Unit,
    onSubscribeRss: () -> Unit,
    onManageOpml: () -> Unit,
    onRefreshRss: () -> Unit
) {
    val colors = CastflowTokens.colors
    val pins = remember(revision) { preferences.pins() }
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LibraryQuickActionPill("订阅 RSS", Icons.Rounded.RssFeed, onSubscribeRss)
            LibraryQuickActionPill("导入/导出 OPML", Icons.Rounded.ImportExport, onManageOpml)
            if (rssCount > 0) {
                LibraryQuickActionPill(
                    if (refreshingRss) "正在刷新" else "刷新订阅",
                    Icons.Rounded.Refresh,
                    onRefreshRss
                )
            }
        }
        pins.chunked(3).forEach { group ->
            Row(
                Modifier.padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                group.forEach { item ->
                    Column(Modifier.weight(1f).glassTap { onShow(item) }) {
                        AsyncImage(
                            item.artwork,
                            item.title,
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.placeholder)
                        )
                        Text(item.title, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                    }
                }
                repeat(3 - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        remember(revision) { preferences.categories() }.forEach { name ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .glassTap { onCategory(name) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LocalizedIcon(
                    when (name) {
                        "已保存" -> Icons.Rounded.BookmarkBorder
                        "下载" -> Icons.Rounded.Download
                        "最近播放" -> Icons.Rounded.History
                        "最新单集" -> Icons.Rounded.NewReleases
                        else -> Icons.Rounded.LibraryMusic
                    },
                    null,
                    Modifier.size(28.dp),
                    tint = colors.accent
                )
                LocalizedText(name, Modifier.weight(1f).padding(start = 16.dp), fontSize = 22.sp)
                LocalizedIcon(Icons.Rounded.ChevronRight, null, tint = colors.secondaryText)
            }
            HorizontalDivider(Modifier.padding(start = 44.dp), color = colors.dividerStrong)
        }
        LocalizedText("最近添加", Modifier.padding(top = 20.dp), fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LibraryQuickActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val colors = CastflowTokens.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.muted)
            .glassTap(onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        LocalizedIcon(icon, null, Modifier.size(17.dp), tint = colors.accent)
        LocalizedText(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.text)
    }
}

@Composable
fun LibraryGridRow(
    group: List<PodcastItem>,
    tagsByShowId: Map<String, List<String>> = emptyMap(),
    unplayedCountByShowId: Map<String, Int> = emptyMap(),
    onShow: (PodcastItem) -> Unit
) {
    val colors = CastflowTokens.colors
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        group.forEach { item ->
            val unplayed = unplayedCountByShowId[item.id] ?: 0
            val primaryTag = tagsByShowId[item.id]?.firstOrNull()
            Column(Modifier.weight(1f).glassTap { onShow(item) }) {
                Box {
                    AsyncImage(
                        item.artwork,
                        item.title,
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.placeholder)
                    )
                    if (unplayed > 0) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.accent)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                unplayed.coerceAtMost(99).toString(),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else if (item.id.startsWith("rss_")) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.background.copy(alpha = .78f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text("RSS", color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Text(item.title, Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                val subtitle = listOfNotNull(
                    item.author.takeIf(String::isNotBlank),
                    primaryTag
                ).joinToString(" · ")
                Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = colors.secondaryText)
            }
        }
        if (group.size == 1) Spacer(Modifier.weight(1f))
    }
}

@Composable
fun LibraryEditor(preferences: LibraryPreferences, pins: Boolean, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(preferences.categories()) }
    var pinned by remember { mutableStateOf(preferences.pins()) }
    SoftDialog(
        onDismissRequest = onDismiss,
        title = { LocalizedText(if (pins) "编辑置顶项" else "编辑类别") },
        showCancel = true,
        onConfirm = {
            scope.launch {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (pins) preferences.pins(pinned) else preferences.categories(selected)
                }
                onSaved()
            }
        }
    ) {
        Column {
            if (pins && pinned.isEmpty()) LocalizedText("在节目详情中点“置顶”，即可加入此处。")
            val labels = if (pins) {
                pinned.map { it.title }
            } else {
                selected + listOf("节目", "已保存", "最新单集", "最近播放", "下载").filterNot { it in selected }
            }
            labels.forEachIndexed { index, label ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LocalizedText(label, Modifier.weight(1f), maxLines = 1)
                    if (pins) {
                        SoftIconButton(
                            onClick = { if (index > 0) pinned = pinned.toMutableList().apply { add(index - 1, removeAt(index)) } },
                            enabled = index > 0
                        ) { LocalizedIcon(Icons.Rounded.ArrowUpward, "上移") }
                        SoftIconButton(onClick = { pinned = pinned.filterIndexed { i, _ -> i != index } }) {
                            LocalizedIcon(Icons.Rounded.Close, "取消置顶")
                        }
                    } else {
                        SoftIconButton(
                            onClick = { selected = selected.toMutableList().apply { add(index - 1, removeAt(index)) } },
                            enabled = index > 0 && label in selected
                        ) { LocalizedIcon(Icons.Rounded.ArrowUpward, "上移类别") }
                        Checkbox(label in selected, { checked -> selected = if (checked) selected + label else selected - label })
                    }
                }
            }
        }
    }
}
