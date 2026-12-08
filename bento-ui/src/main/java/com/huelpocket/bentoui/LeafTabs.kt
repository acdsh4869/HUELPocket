package com.huelpocket.bentoui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

private val LeafFlipEasing = CubicBezierEasing(0.45f, 0.05f, 0.25f, 1f)

@Immutable
data class LeafTabOption(
    val title: String,
    val subtitle: String? = null,
)

/**
 * 3D 翻叶分段标签（复刻 `guanmo-ai/ui-moments` `#leaf-tabs`）。
 *
 * 切换时，选中白卡片沿 Y 轴翻转 ±180° 并轻微纵扩（scaleY 1.08×）落到新槽位，
 * 兼具轻盈辨识度与极低垂直占用，适合「浅色/深色/跟随系统」「今天/昨天/前天」等紧凑单选。
 */
@Composable
fun LeafTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
) {
    val options = remember(labels) { labels.map { LeafTabOption(it) } }
    LeafOptionTabs(
        options = options,
        selectedIndex = selectedIndex,
        onSelected = onSelected,
        modifier = modifier,
        height = height,
    )
}

@Composable
fun LeafOptionTabs(
    options: List<LeafTabOption>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 42.dp,
) {
    if (options.isEmpty()) return
    val colors = BentoTheme.colors
    val view = LocalView.current
    val density = LocalDensity.current
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex)

    var fromIndex by remember { mutableIntStateOf(safeIndex) }
    var toIndex by remember { mutableIntStateOf(safeIndex) }
    val flipProgress = remember { Animatable(1f) }

    LaunchedEffect(safeIndex) {
        if (safeIndex != toIndex) {
            fromIndex = toIndex
            toIndex = safeIndex
            flipProgress.snapTo(0f)
            flipProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 420, easing = LeafFlipEasing),
            )
        }
    }

    val containerShape = RoundedCornerShape(14.dp)
    val leafShape = RoundedCornerShape(10.dp)
    val pad = 4.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(containerShape)
            .background(colors.surfaceSubtle, containerShape)
            .border(1.dp, colors.borderHairline, containerShape)
            .padding(pad),
    ) {
        val slotWidthDp = maxWidth / options.size
        val slotWidthPx = with(density) { slotWidthDp.toPx() }
        val camDist = 11f * density.density

        // 1. 3D 翻叶滑块
        Box(
            modifier = Modifier
                .width(slotWidthDp)
                .fillMaxHeight()
                .graphicsLayer {
                    val p = flipProgress.value
                    val dir = if (toIndex >= fromIndex) 1f else -1f
                    val curIdx = fromIndex + (toIndex - fromIndex) * p
                    val arc = sin(p * Math.PI).toFloat()
                    cameraDistance = camDist
                    translationX = curIdx * slotWidthPx
                    rotationY = if (fromIndex == toIndex) 0f else dir * 180f * p
                    scaleY = 1f + arc * 0.08f
                    alpha = 1f - arc * 0.14f
                }
                .shadow(
                    elevation = if (colors.isDark) 4.dp else 2.dp,
                    shape = leafShape,
                    ambientColor = colors.accent.copy(alpha = 0.12f),
                    spotColor = colors.accent.copy(alpha = 0.12f),
                )
                .clip(leafShape)
                .background(colors.surfaceElevated, leafShape)
                .border(1.dp, colors.accent.copy(alpha = if (colors.isDark) 0.28f else 0.18f), leafShape),
        )

        // 2. 选项按钮层
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { idx, opt ->
                val isSelected = idx == safeIndex
                val titleColor by animateColorAsState(
                    targetValue = if (isSelected) colors.accent else colors.textSecondary,
                    animationSpec = tween(180),
                    label = "leafTitle$idx",
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(leafShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (idx != safeIndex) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onSelected(idx)
                                }
                            },
                        )
                        .semantics(mergeDescendants = true) {
                            role = Role.Tab
                            selected = isSelected
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = opt.title,
                        color = titleColor,
                        fontSize = 12.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!opt.subtitle.isNullOrBlank()) {
                        Text(
                            text = opt.subtitle,
                            color = if (isSelected) colors.accent.copy(alpha = 0.85f) else colors.textTertiary,
                            style = BentoTheme.typography.tabularCaption.copy(fontSize = 9.5.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
