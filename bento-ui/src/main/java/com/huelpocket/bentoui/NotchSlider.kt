package com.huelpocket.bentoui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 刻度吸附滑条（复刻 `guanmo-ai/ui-moments` `#notch-slider`）。
 *
 * - 顶部刻度标签在命中时变主题色并向上浮起 `-3.dp`；
 * - 拖拽期间滑块从 `32dp` 横向拉长至 `42dp`（中心不偏移），模拟橡皮握持张力；
 * - 跨刻度时触发轻震动反馈（`CLOCK_TICK`），支持轻触直跳与横拖吸附，且纵向不抢父容器滚动。
 */
@Composable
fun NotchSlider(
    labels: List<String>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    summary: String? = null,
    showCardContainer: Boolean = true,
) {
    if (labels.size < 2) return
    val colors = BentoTheme.colors
    val view = LocalView.current
    val density = LocalDensity.current
    val maxIdx = labels.lastIndex
    val safeIndex = selectedIndex.coerceIn(0, maxIdx)

    val latestSelected by rememberUpdatedState(safeIndex)
    val latestOnChange by rememberUpdatedState(onSelectedIndexChange)

    var dragging by remember { mutableStateOf(false) }

    val animIdx by animateFloatAsState(
        targetValue = safeIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.70f, stiffness = Spring.StiffnessMediumLow),
        label = "notchIdx",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (dragging) 42.dp else 32.dp,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "notchThumbW",
    )
    val thumbScaleY by animateFloatAsState(
        targetValue = if (dragging) 0.94f else 1f,
        animationSpec = tween(160),
        label = "notchThumbSY",
    )

    val cardShape = RoundedCornerShape(16.dp)
    val containerModifier = if (showCardContainer) {
        modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.surfaceSubtle, cardShape)
            .border(1.dp, colors.borderHairline, cardShape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    } else {
        modifier.fillMaxWidth()
    }

    Column(
        modifier = containerModifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!title.isNullOrBlank() || !summary.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!title.isNullOrBlank()) {
                    Text(
                        text = title,
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!summary.isNullOrBlank()) {
                    Text(
                        text = summary,
                        color = colors.textTertiary,
                        style = BentoTheme.typography.tabularCaption.copy(fontSize = 11.sp),
                    )
                }
            }
        }

        // 顶部刻度标签：激活项上浮 -3dp + 主题色加粗
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            labels.forEachIndexed { idx, text ->
                val active = idx == safeIndex
                val ty by animateDpAsState(
                    targetValue = if (active) (-3).dp else 0.dp,
                    animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                    label = "notchLblY$idx",
                )
                val color by animateColorAsState(
                    targetValue = if (active) colors.accent else colors.textTertiary,
                    animationSpec = tween(200),
                    label = "notchLblColor$idx",
                )
                Text(
                    text = text,
                    color = color,
                    style = BentoTheme.typography.tabularCaption.copy(
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    ),
                    modifier = Modifier.offset(y = ty),
                )
            }
        }

        // 刻度轨道 + 橡皮拉长滑块
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
        ) {
            val trackW = maxWidth
            val trackShape = RoundedCornerShape(17.dp)
            val thumbShape = RoundedCornerShape(13.dp)
            val endInsetDp = 19.dp
            val usableSpanDp = (trackW - endInsetDp * 2).coerceAtLeast(1.dp)
            val endInsetPx = with(density) { endInsetDp.toPx() }
            val usableSpanPx = with(density) { usableSpanDp.toPx() }

            fun indexForX(x: Float): Int {
                val frac = ((x - endInsetPx) / usableSpanPx).coerceIn(0f, 1f)
                return (frac * maxIdx).roundToInt().coerceIn(0, maxIdx)
            }

            val frac = animIdx / maxIdx.toFloat()
            val centerDp = endInsetDp + usableSpanDp * frac
            val fillWidthDp = (centerDp + 16.dp).coerceAtMost(trackW)
            val thumbLeftDp = (centerDp - thumbWidth / 2f).coerceIn(3.dp, (trackW - thumbWidth - 3.dp).coerceAtLeast(3.dp))

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(trackShape)
                    .background(colors.rail, trackShape)
                    .pointerInput(maxIdx, endInsetPx, usableSpanPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downX = down.position.x
                            val downY = down.position.y
                            var lockedHorizontal = false
                            var lastIdx = latestSelected

                            val hit = indexForX(downX)
                            dragging = true
                            if (hit != lastIdx) {
                                lastIdx = hit
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                latestOnChange(hit)
                            }

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) {
                                    dragging = false
                                    break
                                }
                                val dx = abs(change.position.x - downX)
                                val dy = abs(change.position.y - downY)
                                if (!lockedHorizontal && (dx > 8f || dy > 8f)) {
                                    if (dy > dx * 1.3f) {
                                        // 纵向滑动交还父容器滚动
                                        dragging = false
                                        break
                                    }
                                    lockedHorizontal = true
                                }
                                if (lockedHorizontal) {
                                    change.consume()
                                    val next = indexForX(change.position.x)
                                    if (next != lastIdx) {
                                        lastIdx = next
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        latestOnChange(next)
                                    }
                                }
                            }
                        }
                    },
            ) {
                // 进度柔彩底条
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(fillWidthDp)
                        .background(colors.accentSoft, trackShape),
                )

                // 刻度圆点
                val tickColor = colors.textTertiary.copy(alpha = 0.45f)
                Canvas(Modifier.fillMaxSize()) {
                    val r = 2.dp.toPx()
                    val cy = size.height / 2f
                    for (i in 0..maxIdx) {
                        val cx = endInsetPx + usableSpanPx * (i.toFloat() / maxIdx.toFloat())
                        drawCircle(color = tickColor, radius = r, center = Offset(cx, cy))
                    }
                }

                // 橡皮张力药丸滑块
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = thumbLeftDp)
                        .width(thumbWidth)
                        .height(26.dp)
                        .graphicsLayer { scaleY = thumbScaleY }
                        .shadow(if (dragging) 5.dp else 2.dp, thumbShape)
                        .clip(thumbShape)
                        .background(colors.accent, thumbShape),
                )
            }
        }
    }
}
