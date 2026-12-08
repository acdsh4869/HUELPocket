package com.huelpocket.bentoui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 墨水漫染二级开关（原生 Compose 1:1 复刻 UI Moments `#ink-switch`）。
 *
 * - 打开时：轨道左侧圆心喷涌圆形墨水铺满轨道，滑块弹性右移伴随挤压拉伸（1.30x / 0.84y），
 *   中心水滴墨芯瞬间缩回，并向右侧扇形飞溅 3 颗微墨珠。
 * - 关闭时：墨水向右侧圆心回收，滑块回弹复位，中心水滴墨芯柔和浮现。
 */
@Composable
fun InkSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val colors = BentoTheme.colors
    val haptic = LocalHapticFeedback.current

    val knobProgress = remember { Animatable(if (checked) 1f else 0f) }
    val fillRadiusRatio = remember { Animatable(if (checked) 1f else 0f) }
    val dropletScale = remember { Animatable(if (checked) 0f else 1f) }
    val squashX = remember { Animatable(1f) }
    val squashY = remember { Animatable(1f) }
    val splashProgress = remember { Animatable(0f) }
    val initialized = remember { booleanArrayOf(false) }

    LaunchedEffect(checked) {
        if (!initialized[0]) {
            initialized[0] = true
            knobProgress.snapTo(if (checked) 1f else 0f)
            fillRadiusRatio.snapTo(if (checked) 1f else 0f)
            dropletScale.snapTo(if (checked) 0f else 1f)
            return@LaunchedEffect
        }

        // 1. 滑块弹簧位移
        launch {
            knobProgress.animateTo(
                targetValue = if (checked) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
            )
        }
        // 2. 挤压拉伸形变（Squash & Stretch）
        launch {
            squashX.animateTo(
                targetValue = 1f,
                animationSpec = keyframes {
                    durationMillis = 480
                    1.30f at 150
                    0.94f at 325
                    1.00f at 480
                },
            )
        }
        launch {
            squashY.animateTo(
                targetValue = 1f,
                animationSpec = keyframes {
                    durationMillis = 480
                    0.84f at 150
                    1.06f at 325
                    1.00f at 480
                },
            )
        }
        // 3. 圆形墨水漫染 / 回收
        launch {
            if (checked) {
                fillRadiusRatio.snapTo(0f)
                fillRadiusRatio.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(580, easing = CubicBezierEasing(0.20f, 0.75f, 0.25f, 1f)),
                )
            } else {
                fillRadiusRatio.snapTo(1f)
                fillRadiusRatio.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(420, easing = CubicBezierEasing(0.50f, 0f, 0.30f, 1f)),
                )
            }
        }
        // 4. 滑块中心水滴墨芯缩放
        launch {
            if (checked) {
                dropletScale.animateTo(0f, animationSpec = tween(190))
            } else {
                delay(200)
                dropletScale.animateTo(
                    1f,
                    animationSpec = spring(dampingRatio = 0.60f, stiffness = Spring.StiffnessMedium),
                )
            }
        }
        // 5. 3 颗微墨珠扇形飞溅（仅打开时）
        if (checked) {
            launch {
                splashProgress.snapTo(0f)
                delay(35)
                splashProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(430, easing = CubicBezierEasing(0.20f, 0.80f, 0.30f, 1f)),
                )
            }
        } else {
            splashProgress.snapTo(0f)
        }
    }

    val trackColor = colors.rail
    val accentColor = colors.accent
    val knobColor = if (colors.isDark) Color(0xFFF4F6FA) else Color.White
    val knobShadow = Color.Black.copy(alpha = if (colors.isDark) 0.42f else 0.16f)

    Canvas(
        modifier = modifier
            .size(width = 56.dp, height = 32.dp)
            .semantics {
                toggleableState = ToggleableState(checked)
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(!checked)
                },
            ),
    ) {
        val w = size.width
        val h = size.height
        val radius = h / 2f
        val pad = 3.5.dp.toPx()
        val knobR = (h - pad * 2f) / 2f
        val leftCenterX = pad + knobR
        val rightCenterX = w - pad - knobR
        val centerY = h / 2f

        val capsulePath = Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(0f, 0f, w, h),
                    cornerRadius = CornerRadius(radius, radius),
                ),
            )
        }

        clipPath(capsulePath) {
            // 轨道底色
            drawRect(color = trackColor.copy(alpha = if (enabled) 1f else 0.5f))

            // 圆形墨水漫染层（打开从左圆心扩散，关闭向右侧收缩）
            val fillRatio = fillRadiusRatio.value
            if (fillRatio > 0.001f) {
                val originX = if (checked) leftCenterX else rightCenterX
                val maxR = w * 1.05f
                drawCircle(
                    color = accentColor.copy(alpha = if (enabled) 1f else 0.5f),
                    radius = maxR * fillRatio,
                    center = Offset(originX, centerY),
                )
            }

            // 3 颗微墨珠扇形飞溅
            val sp = splashProgress.value
            if (sp in 0.01f..0.99f) {
                val dotAlpha = if (sp < 0.55f) 1f else (1f - (sp - 0.55f) / 0.45f)
                val dotScale = if (sp < 0.55f) 1f - sp * 0.18f else (1f - (sp - 0.55f) / 0.45f) * 0.9f
                val baseDotR = 2.1.dp.toPx() * dotScale.coerceAtLeast(0f)
                for (idx in 0 until 3) {
                    val deg = -60.0 + idx * 60.0
                    val rad = deg * PI / 180.0
                    val distX = (16f + idx * 3f).dp.toPx() * sp
                    val distY = 10.dp.toPx() * sp
                    drawCircle(
                        color = accentColor.copy(alpha = dotAlpha.coerceIn(0f, 1f)),
                        radius = baseDotR,
                        center = Offset(
                            x = leftCenterX + (cos(rad) * distX).toFloat(),
                            y = centerY + (sin(rad) * distY).toFloat(),
                        ),
                    )
                }
            }

            // 滑块（带轻微立体投影与挤压拉伸）
            val cx = leftCenterX + (rightCenterX - leftCenterX) * knobProgress.value
            val knobCenter = Offset(cx, centerY)
            scale(scaleX = squashX.value, scaleY = squashY.value, pivot = knobCenter) {
                drawCircle(
                    color = knobShadow,
                    radius = knobR + 0.8.dp.toPx(),
                    center = Offset(cx, centerY + 1.2.dp.toPx()),
                )
                drawCircle(
                    color = knobColor,
                    radius = knobR,
                    center = knobCenter,
                )
                // 滑块中心水滴墨芯
                val ds = dropletScale.value
                if (ds > 0.02f) {
                    val dropR = knobR * 0.34f * ds
                    drawCircle(
                        color = accentColor,
                        radius = dropR,
                        center = knobCenter,
                    )
                }
            }
        }
    }
}
