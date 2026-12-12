package dev.podcast.nativeapp

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ImportExport
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch
import kotlin.math.max

data class GlassMenuAction(
    val title: String,
    val icon: ImageVector,
    val dividerAfter: Boolean = false,
    val action: () -> Unit
)

fun primaryMenuActions(
    onEditPins: () -> Unit,
    onEditCategories: () -> Unit,
    onSettings: () -> Unit,
    onAccount: () -> Unit,
    onSubscribeRss: (() -> Unit)? = null,
    onManageOpml: (() -> Unit)? = null
): List<GlassMenuAction> = buildList {
    if (onSubscribeRss != null) {
        add(GlassMenuAction("订阅 RSS", Icons.Rounded.RssFeed) { onSubscribeRss() })
    }
    if (onManageOpml != null) {
        add(GlassMenuAction("导入/导出 OPML", Icons.Rounded.ImportExport, dividerAfter = true) { onManageOpml() })
    }
    add(GlassMenuAction("编辑置顶项", Icons.Rounded.PushPin) { onEditPins() })
    add(GlassMenuAction("编辑类别", Icons.Rounded.Tune, dividerAfter = true) { onEditCategories() })
    add(GlassMenuAction("设置", Icons.Rounded.Settings) { onSettings() })
    add(GlassMenuAction("账户", Icons.Rounded.Person) { onAccount() })
}

internal fun glassMenuPosition(
    anchor: IntRect,
    popupSize: IntSize,
    windowSize: IntSize,
    margin: Int,
    gap: Int
): IntOffset {
    val maxX = max(margin, windowSize.width - popupSize.width - margin)
    val maxY = max(margin, windowSize.height - popupSize.height - margin)
    val x = (anchor.right - popupSize.width).coerceIn(margin, maxX)
    val y = (anchor.bottom + gap).coerceIn(margin, maxY)
    return IntOffset(x, y)
}

private class AnchoredMenuPositionProvider(
    private val anchor: IntRect,
    private val marginPx: Int,
    private val gapPx: Int
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset = glassMenuPosition(anchor, popupContentSize, windowSize, marginPx, gapPx)
}

@Composable
fun GlassMenu(
    anchorBounds: Rect,
    actions: List<GlassMenuAction>,
    onDismiss: () -> Unit,
    inline: Boolean = false
) {
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val menuWidth = with(density) {
        (window.width.toDp() * .56f).coerceIn(204.dp, 238.dp)
    }
    val menuHeight = 10.dp + 52.dp * actions.size + 7.dp * actions.count { it.dividerAfter }
    val marginPx = with(density) { 12.dp.roundToPx() }
    val gapPx = with(density) { 8.dp.roundToPx() }
    val anchor = IntRect(
        left = anchorBounds.left.toInt(),
        top = anchorBounds.top.toInt(),
        right = anchorBounds.right.toInt(),
        bottom = anchorBounds.bottom.toInt()
    )
    val provider = remember(anchorBounds, marginPx, gapPx) {
        AnchoredMenuPositionProvider(
            anchor,
            marginPx,
            gapPx
        )
    }
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(-1) }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(190, easing = MotionTokens.enter)) }

    fun close(action: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        scope.launch {
            progress.animateTo(0f, tween(130, easing = MotionTokens.exit))
            dismiss()
            action?.invoke()
        }
    }

    val surfaceModifier = Modifier
        .width(menuWidth)
        .height(menuHeight)
        .graphicsLayer {
            transformOrigin = TransformOrigin(1f, 0f)
            alpha = progress.value
            scaleX = .96f + .04f * progress.value
            scaleY = scaleX
            translationY = (1f - progress.value) * -6.dp.toPx()
        }
    val onSelect: (Int) -> Unit = { index ->
        if (!closing) {
            selected = index
            close(actions[index].action)
        }
    }

    if (inline) {
        BackHandler(onBack = { close() })
        val position = remember(anchor, window, menuWidth, menuHeight) {
            glassMenuPosition(
                anchor = anchor,
                popupSize = IntSize(
                    with(density) { menuWidth.roundToPx() },
                    with(density) { menuHeight.roundToPx() }
                ),
                windowSize = window,
                margin = marginPx,
                gap = gapPx
            )
        }
        Box(Modifier.fillMaxSize().zIndex(10f)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { close() }
                    )
            )
            GlassMenuSurface(
                actions = actions,
                selected = selected,
                onSelect = onSelect,
                modifier = Modifier.offset { position }.then(surfaceModifier)
            )
        }
    } else {
        Popup(
            popupPositionProvider = provider,
            onDismissRequest = { close() },
            properties = PopupProperties(focusable = true)
        ) {
            GlassMenuSurface(
                actions = actions,
                selected = selected,
                onSelect = onSelect,
                modifier = surfaceModifier
            )
        }
    }
}

@Composable
private fun GlassMenuSurface(
    actions: List<GlassMenuAction>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier
) {
    val colors = CastflowTokens.colors
    Glass(
        modifier,
        shape = RoundedCornerShape(28.dp),
        variant = GlassVariant.Standard
    ) {
        Column(Modifier.padding(5.dp)) {
            actions.forEachIndexed { index, item ->
                val rowAlpha by animateFloatAsState(
                    if (selected == -1 || selected == index) 1f else .55f,
                    tween(120),
                    label = "menuRow"
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .graphicsLayer { alpha = rowAlpha }
                        .background(
                            if (selected == index) colors.selection else Color.Transparent,
                            RoundedCornerShape(18.dp)
                        )
                        .glassTap { onSelect(index) }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    LocalizedIcon(item.icon, null, Modifier.size(22.dp), tint = colors.text)
                    LocalizedText(item.title, fontSize = 16.sp, color = colors.text)
                }
                if (item.dividerAfter) {
                    HorizontalDivider(
                        Modifier.padding(horizontal = 14.dp, vertical = 3.dp),
                        color = colors.dividerStrong
                    )
                }
            }
        }
    }
}
