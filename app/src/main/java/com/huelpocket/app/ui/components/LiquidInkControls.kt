package com.huelpocket.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.huelpocket.app.ui.theme.AMBIENT_WALLPAPER_STOPS
import com.huelpocket.app.ui.theme.clampWallpaperIntensity
import com.huelpocket.app.ui.theme.nearestWallpaperStop
import com.huelpocket.glassui.GlassTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 液态墨水开关（Liquid Ink Switch）。
 *
 * 和 Material3 的 [androidx.compose.material3.Switch] 相比只改"手感"，不改语义：
 * - 轨道颜色在两个主题色之间平滑过渡（220ms），关着时还有一圈极细的描边，白底上也看得清边界；
 * - 拇指是**胶囊**：按住、或正在滑动途中会被横向拉长（最长 30dp），松手弹回 24dp 圆；
 * - 关着时拇指中间有一枚**墨水点**（主题色 6dp），打开时墨水点缩到 0 —— 白拇指在填充轨道上
 *   变成一颗干净的白药丸，正好对上参考视频里的那一下"吸走墨水"。
 *
 * 颜色全部来自 `MaterialTheme.colorScheme`，所以 13 套调色盘 × 深浅色都自动适配。
 */
@Composable
fun LiquidInkSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colorScheme = MaterialTheme.colorScheme
    val dark = GlassTheme.isDark
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    // 拇指位移：弹簧带一点回弹（dampingRatio < 1）才有"液体"味
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "liquidInkSwitchProgress",
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) colorScheme.primary else colorScheme.surfaceVariant,
        animationSpec = tween(durationMillis = 220),
        label = "liquidInkSwitchTrack",
    )
    val inkDotScale by animateFloatAsState(
        targetValue = if (checked) 0f else 1f,
        animationSpec = spring(
            dampingRatio = 0.6f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "liquidInkSwitchInkDot",
    )

    val clampedProgress = progress.coerceIn(0f, 1f)
    // 途中（progress 在 0.5 附近）拉伸最明显，两端归零 —— 模拟液体被"甩"过去
    val flightStretch = 1f - abs(clampedProgress * 2f - 1f)
    val stretchFactor = maxOf(if (pressed) 0.85f else 0f, flightStretch).coerceIn(0f, 1f)

    val thumbWidth = 24.dp + 6.dp * stretchFactor
    val thumbHeight = 24.dp
    val trackWidth = 52.dp
    val trackHeight = 30.dp
    val inset = 3.dp

    // 深色 + 已开启时轨道是亮色，拇指改用 onPrimary（深色）才不至于白上白糊成一片
    val thumbColor = if (dark && checked) colorScheme.onPrimary else colorScheme.surfaceContainerLowest
    val contentAlpha = (if (enabled) 1f else 0.45f).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .size(trackWidth, trackHeight)
            .alpha(contentAlpha)
            .background(trackColor, CircleShape)
            .then(
                if (checked) {
                    Modifier
                } else {
                    Modifier.border(
                        width = 1.dp,
                        color = colorScheme.outlineVariant.copy(alpha = 0.55f),
                        shape = CircleShape,
                    )
                },
            )
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interaction,
                indication = null,
                onValueChange = onCheckedChange,
            ),
    ) {
        Box(
            modifier = Modifier
                .offset {
                    val startPx = inset.toPx()
                    val endPx = trackWidth.toPx() - inset.toPx() - thumbWidth.toPx()
                    val left = startPx + (endPx - startPx) * clampedProgress
                    val top = (trackHeight.toPx() - thumbHeight.toPx()) / 2f
                    IntOffset(left.roundToInt(), top.roundToInt())
                }
                .size(thumbWidth, thumbHeight)
                .clip(CircleShape)
                .background(thumbColor),
        ) {
            // 墨水点：关着 = 满尺寸，打开 = 缩到 0（白拇指变成干净药丸）
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(6.dp)
                    .graphicsLayer {
                        val s = inkDotScale.coerceIn(0f, 1f)
                        scaleX = s
                        scaleY = s
                        alpha = s
                    }
                    .clip(CircleShape)
                    .background(colorScheme.primary),
            )
        }
    }
}

/**
 * 墨水浓淡滑杆（Ink-Drop Intensity Slider）。
 *
 * 外观是一块"凹陷的小面板"：标题 + 百分比、5 个可点的档位标签、以及底部一条自绘的墨滴轨道。
 * 轨道同时支持横向拖动与直接点按，越过档位刻度时给一次轻震动反馈。
 *
 * 拇指（墨滴药丸）在拖动 / 移动途中会横向拉长（34dp → 44dp），外面再叠一圈半透明墨晕，
 * 所以即使不看数字也能看出"正在调"。
 */
@Composable
fun InkDropIntensitySlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    stops: List<Float> = AMBIENT_WALLPAPER_STOPS,
) {
    val colorScheme = MaterialTheme.colorScheme
    val dark = GlassTheme.isDark
    val haptic = LocalHapticFeedback.current

    val clampedValue = clampWallpaperIntensity(value)
    val minStop = stops.minOrNull() ?: 0.25f
    val maxStop = stops.maxOrNull() ?: 1f
    val span = (maxStop - minStop).takeIf { it > 0.0001f } ?: 1f

    // 拖动期间用本地值即时跟手；松手后交还给弹簧动画落位
    var dragValue by remember { mutableStateOf<Float?>(null) }
    val settled by animateFloatAsState(
        targetValue = clampedValue,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "inkDropSliderSettle",
    )
    val dragging = dragValue != null
    val activeValue = dragValue ?: settled
    val dragGlow by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "inkDropSliderGlow",
    )

    // 上一次触发震动的档位：只在跨档那一刻震，不是每一帧都震
    var lastHapticStop by remember { mutableStateOf(nearestWallpaperStop(clampedValue)) }

    val trackBg = colorScheme.surfaceContainerHighest.copy(alpha = if (dark) 0.72f else 0.90f)
    val tickColor = colorScheme.onSurfaceVariant.copy(alpha = 0.32f)
    val nearest = nearestWallpaperStop(clampedValue)

    // 手势循环只在 key 变化时重建，所以回调必须走 rememberUpdatedState 取最新的一份：
    // 否则拖动途中父层重组会继续用旧 lambda（旧草稿值）。
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)

    /** 把 x 坐标换算成浓淡：两端各留半个拇指的余量，拖到头正好是 25% / 100%。 */
    fun valueForX(x: Float, widthPx: Float, thumbPx: Float): Float {
        val usable = (widthPx - thumbPx).coerceAtLeast(1f)
        val fraction = ((x - thumbPx / 2f) / usable).coerceIn(0f, 1f)
        return (minStop + span * fraction).coerceIn(minStop, maxStop)
    }

    fun pushValue(v: Float) {
        dragValue = v
        currentOnValueChange(v)
        val stop = nearestWallpaperStop(v)
        if (stop != lastHapticStop) {
            lastHapticStop = stop
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = colorScheme.surfaceVariant.copy(alpha = if (dark) 0.42f else 0.55f),
                shape = RoundedCornerShape(18.dp),
            )
            .border(
                width = 1.dp,
                color = colorScheme.outlineVariant.copy(alpha = 0.35f),
                shape = RoundedCornerShape(18.dp),
            )
            .padding(14.dp)
            .alpha((if (enabled) 1f else 0.5f).coerceIn(0f, 1f)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "壁纸浓淡",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Text(
                text = "${(clampedValue * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = colorScheme.onSurfaceVariant,
            )
        }

        // 档位标签：点一下直接跳到该档（比拖动更容易精确命中）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            stops.forEach { stop ->
                val selected = stop == nearest
                Text(
                    text = "${(stop * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = enabled) {
                            if (!enabled) return@clickable
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            lastHapticStop = stop
                            dragValue = null
                            currentOnValueChange(stop)
                            currentOnFinished()
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(CircleShape)
                .background(trackBg)
                .pointerInput(enabled, stops, minStop, span) {
                    if (!enabled) return@pointerInput
                    val thumbPx = 34.dp.toPx()
                    // 拖动与点按用同一段手势循环实现（而不是叠两个 pointerInput）：
                    // 两套 detector 各自会消费 down 事件，叠在一起容易出现「点按吞掉拖动」。
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        lastHapticStop = nearestWallpaperStop(
                            valueForX(down.position.x, size.width.toFloat(), thumbPx),
                        )
                        pushValue(valueForX(down.position.x, size.width.toFloat(), thumbPx))
                        var lastX = down.position.x
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            if (change.position.x != lastX) {
                                lastX = change.position.x
                                change.consume()
                                pushValue(valueForX(change.position.x, size.width.toFloat(), thumbPx))
                            }
                        }
                        dragValue = null
                        currentOnFinished()
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val centerY = size.height / 2f
                val baseThumbWidth = 34.dp.toPx()
                val maxThumbWidth = 44.dp.toPx()
                val thumbHeight = 24.dp.toPx()
                val glow = dragGlow.coerceIn(0f, 1f)
                val thumbWidth = baseThumbWidth + (maxThumbWidth - baseThumbWidth) * glow
                val fraction = ((activeValue - minStop) / span).coerceIn(0f, 1f)
                // 水平留白：与 (34dp 轨道高 - 24dp 拇指高) / 2 = 5dp 的上下留白一致，
                // 圆角胶囊的圆弧在 5dp 处刚好内收，墨滴不会贴边被裁。
                val edgeInset = 5.dp.toPx()
                // 中心线可行区间：两端各留 edgeInset + **当前（可能已拉长）** 拇指的一半，
                // 所以拖到 25% / 100% 时即使被拉长到 44dp，药丸仍 100% 落在 CircleShape 内。
                val minCenter = edgeInset + thumbWidth / 2f
                val maxCenter = (size.width - edgeInset - thumbWidth / 2f)
                    .coerceAtLeast(minCenter)
                val thumbCenterX = minCenter + (maxCenter - minCenter) * fraction
                // 刻度沿「静止态拇指中心」的轨道区间分布：静止时药丸正好压在刻度上
                val restMinCenter = edgeInset + baseThumbWidth / 2f
                val restMaxCenter = (size.width - edgeInset - baseThumbWidth / 2f)
                    .coerceAtLeast(restMinCenter)

                // 1) 档位刻度：沿中线的小墨点，告诉用户"有 5 档可以吸"
                stops.forEach { stop ->
                    val f = ((stop - minStop) / span).coerceIn(0f, 1f)
                    val cx = restMinCenter + (restMaxCenter - restMinCenter) * f
                    drawCircle(
                        color = tickColor,
                        radius = 2.dp.toPx(),
                        center = Offset(cx, centerY),
                    )
                }

                // 2) 拖动时的墨晕（半透明主色，越拖越大）
                if (glow > 0.01f) {
                    val auraPad = 6.dp.toPx()
                    drawRoundRect(
                        color = colorScheme.primary.copy(alpha = 0.20f * glow),
                        topLeft = Offset(
                            thumbCenterX - thumbWidth / 2f - auraPad,
                            centerY - thumbHeight / 2f - auraPad,
                        ),
                        size = Size(thumbWidth + auraPad * 2f, thumbHeight + auraPad * 2f),
                        cornerRadius = CornerRadius(thumbHeight / 2f + auraPad),
                    )
                }

                // 3) 墨滴药丸本体（拇指中心已按最长态夹紧，拉伸时也不会被边缘裁掉）
                drawRoundRect(
                    color = colorScheme.primary,
                    topLeft = Offset(thumbCenterX - thumbWidth / 2f, centerY - thumbHeight / 2f),
                    size = Size(thumbWidth, thumbHeight),
                    cornerRadius = CornerRadius(thumbHeight / 2f),
                )

                // 4) 顶部内高光：让药丸看起来是"液体"而不是纯色块
                val sheenInset = 3.dp.toPx()
                drawRoundRect(
                    color = colorScheme.onPrimary.copy(alpha = 0.18f),
                    topLeft = Offset(
                        thumbCenterX - thumbWidth / 2f + sheenInset,
                        centerY - thumbHeight / 2f + sheenInset,
                    ),
                    size = Size(
                        (thumbWidth - sheenInset * 2f).coerceAtLeast(1f),
                        thumbHeight * 0.30f,
                    ),
                    cornerRadius = CornerRadius(thumbHeight * 0.15f),
                )
            }
        }
    }
}
