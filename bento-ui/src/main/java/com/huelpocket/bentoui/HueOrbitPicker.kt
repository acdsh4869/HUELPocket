package com.huelpocket.bentoui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * OKLCH 轨道色环主题选择器（原生 Compose 1:1 复刻 UI Moments `#hue-orbit`）。
 *
 * - 12 颗 OKLCH 均匀色珠围绕圆心排布（0°–330°，每 30° 一档）；
 * - 支持直接点击任意色珠，或按住绕圆心连续旋转拖动（atan2 角度追踪 + 30° 磁吸）；
 * - 切换档位时：选中色珠弹大（1.44x）套双环边框，中心色球弹性脉动（1→1.12→1）并触发轻震动反馈。
 */
@Composable
fun HueOrbitPicker(
    hueDegrees: Float,
    onHueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 176.dp,
    enabled: Boolean = true,
) {
    val colors = BentoTheme.colors
    val haptic = LocalHapticFeedback.current
    val snapped = OklchColor.snapHue(hueDegrees)
    val hueName = OklchColor.hueLabel(snapped.toFloat())

    var dragging by remember { mutableStateOf(false) }
    val pulseScale = remember { Animatable(1f) }
    val pressScale by animateFloatAsState(
        targetValue = if (dragging) 0.94f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "huePressScale",
    )
    val initialized = remember { booleanArrayOf(false) }

    LaunchedEffect(snapped) {
        if (!initialized[0]) {
            initialized[0] = true
            return@LaunchedEffect
        }
        pulseScale.snapTo(1f)
        pulseScale.animateTo(1.12f, animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessHigh))
        pulseScale.animateTo(1f, animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium))
    }

    // 12 颗色珠各自独立弹簧缩放
    val beadScales = List(12) { idx ->
        val active = idx * 30 == snapped
        animateFloatAsState(
            targetValue = if (active) 1.44f else 1f,
            animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium),
            label = "beadScale$idx",
        ).value
    }

    val coreColor = colors.accent
    val coreTextColor = colors.onAccent
    val surfaceColor = colors.surface

    Box(
        modifier = modifier
            .size(size)
            .semantics {
                contentDescription = "主题色环，当前 ${snapped}度 $hueName"
            }
            .then(
                if (enabled) {
                    Modifier.pointerInput(Unit) {
                        var lastReported = snapped
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            dragging = true

                            fun pickFrom(pos: Offset) {
                                val cx = this@pointerInput.size.width / 2f
                                val cy = this@pointerInput.size.height / 2f
                                val rawDeg = (atan2((pos.x - cx).toDouble(), -(pos.y - cy).toDouble()) * 180.0 / PI).toFloat()
                                val next = OklchColor.snapHue(rawDeg)
                                if (next != lastReported) {
                                    lastReported = next
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onHueChange(next.toFloat())
                                }
                            }

                            pickFrom(down.position)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) {
                                    dragging = false
                                    break
                                }
                                change.consume()
                                pickFrom(change.position)
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            .graphicsLayer { alpha = if (enabled) 1f else 0.42f },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val orbitRadius = this.size.minDimension * 0.405f
            val baseBeadR = this.size.minDimension * 0.052f
            val coreRadius = this.size.minDimension * 0.235f * pulseScale.value * pressScale

            // 中心色球柔和同色环境光晕
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(coreColor.copy(alpha = 0.42f), Color.Transparent),
                    center = Offset(center.x, center.y + 4.dp.toPx()),
                    radius = coreRadius * 1.65f,
                ),
                radius = coreRadius * 1.65f,
                center = Offset(center.x, center.y + 4.dp.toPx()),
            )

            // 12 颗 OKLCH 轨道色珠（0° 位于 12 点方向，顺时针排布）
            for (idx in 0 until 12) {
                val deg = idx * 30f
                val rad = (deg - 90f) * (PI / 180.0)
                val bx = center.x + (cos(rad) * orbitRadius).toFloat()
                val by = center.y + (sin(rad) * orbitRadius).toFloat()
                val beadColor = OklchColor.toColor(l = 0.68f, c = 0.16f, hDegrees = deg)
                val r = baseBeadR * beadScales[idx]
                val isSelected = idx * 30 == snapped

                if (isSelected) {
                    drawCircle(
                        color = surfaceColor,
                        radius = r + 2.6.dp.toPx(),
                        center = Offset(bx, by),
                    )
                    drawCircle(
                        color = beadColor,
                        radius = r + 4.2.dp.toPx(),
                        center = Offset(bx, by),
                        style = Stroke(width = 1.8.dp.toPx()),
                    )
                }
                drawCircle(
                    color = beadColor,
                    radius = r,
                    center = Offset(bx, by),
                )
            }

            // 中心实体主色球
            drawCircle(
                color = coreColor,
                radius = coreRadius,
                center = center,
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                val s = pulseScale.value * pressScale
                scaleX = s
                scaleY = s
            },
        ) {
            Text(
                text = "${snapped}°",
                color = coreTextColor,
                style = BentoTheme.typography.tabularBody.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
            )
            Text(
                text = hueName,
                color = coreTextColor.copy(alpha = 0.88f),
                style = BentoTheme.typography.caption.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
            )
        }
    }
}
