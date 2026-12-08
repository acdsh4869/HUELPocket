package com.huelpocket.bentoui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val PaperFoldEasing = CubicBezierEasing(0.58f, 0.03f, 0.24f, 0.99f)

/**
 * 纸张对角折叠加载动效（原生 Compose 1:1 复刻 UI Moments `#paper-fold`）。
 *
 * 三层纸片沿左下角折痕（0.08, 0.88）以错峰延迟依次掀翻（rotateZ -38°→-52°, rotateY 0°→-68°），
 * 再带微过冲（rotateY +8°）落回原位；前层纸片带有双细横线，颜色自动跟随当前主题色。
 */
@Composable
fun PaperFoldLoader(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    color: Color = BentoTheme.colors.accent,
    periodMillis: Int = 2200,
) {
    val transition = rememberInfiniteTransition(label = "paperFold")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = periodMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "paperFoldPhase",
    )

    val density = LocalDensity.current.density
    val leafW = size * 0.55f
    val leafH = size * 0.65f
    val leafShape = RoundedCornerShape(
        topStartPercent = 8,
        topEndPercent = 18,
        bottomEndPercent = 16,
        bottomStartPercent = 9,
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        PaperLeaf(
            phase = (phase + 0.015f) % 1f,
            shiftRatio = 0.14f,
            inkAlpha = 0.18f,
            color = color,
            width = leafW,
            height = leafH,
            shape = leafShape,
            cameraDistancePx = 10f * density,
            isFront = false,
        )
        PaperLeaf(
            phase = (phase + 0.065f) % 1f,
            shiftRatio = 0.00f,
            inkAlpha = 0.35f,
            color = color,
            width = leafW,
            height = leafH,
            shape = leafShape,
            cameraDistancePx = 10f * density,
            isFront = false,
        )
        PaperLeaf(
            phase = (phase + 0.130f) % 1f,
            shiftRatio = -0.14f,
            inkAlpha = 0.62f,
            color = color,
            width = leafW,
            height = leafH,
            shape = leafShape,
            cameraDistancePx = 10f * density,
            isFront = true,
        )
    }
}

@Composable
private fun PaperLeaf(
    phase: Float,
    shiftRatio: Float,
    inkAlpha: Float,
    color: Color,
    width: Dp,
    height: Dp,
    shape: RoundedCornerShape,
    cameraDistancePx: Float,
    isFront: Boolean,
) {
    val pose = remember(phase, shiftRatio) { evaluateLeafPose(phase, shiftRatio) }

    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .graphicsLayer {
                cameraDistance = cameraDistancePx
                transformOrigin = TransformOrigin(0.08f, 0.88f)
                translationX = size.width * pose.txRatio
                translationY = size.height * pose.tyRatio
                rotationZ = pose.rotZ
                rotationY = pose.rotY
            }
            .clip(shape)
            .background(color.copy(alpha = inkAlpha))
            .border(1.2.dp, color, shape),
    ) {
        if (isFront) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 1.dp.toPx()
                val left = size.width * 0.20f
                val right = size.width * 0.80f
                val topY = size.height * 0.18f
                val bottomY = size.height * 0.34f
                val lineColor = color.copy(alpha = 0.65f)
                drawLine(lineColor, Offset(left, topY), Offset(right, topY), strokeWidth = stroke)
                drawLine(lineColor, Offset(left, bottomY), Offset(right, bottomY), strokeWidth = stroke)
            }
        }
    }
}

private data class LeafPose(
    val txRatio: Float,
    val tyRatio: Float,
    val rotZ: Float,
    val rotY: Float,
)

private fun evaluateLeafPose(t: Float, shift: Float): LeafPose {
    // 对齐原版关键帧：0..0.15 静止，0.15..0.49 掀翻，0.49..0.72 过冲落回，0.72..0.90 归位，0.90..1.0 静止
    return when {
        t <= 0.15f || t >= 0.90f -> LeafPose(0.18f, shift, -38f, 0f)
        t < 0.49f -> {
            val p = PaperFoldEasing.transform((t - 0.15f) / 0.34f)
            LeafPose(
                txRatio = lerp(0.18f, 0.22f, p),
                tyRatio = lerp(shift, shift * 1.55f - 0.12f, p),
                rotZ = lerp(-38f, -52f, p),
                rotY = lerp(0f, -68f, p),
            )
        }
        t < 0.72f -> {
            val p = PaperFoldEasing.transform((t - 0.49f) / 0.23f)
            LeafPose(
                txRatio = lerp(0.22f, 0.18f, p),
                tyRatio = lerp(shift * 1.55f - 0.12f, shift, p),
                rotZ = lerp(-52f, -34f, p),
                rotY = lerp(-68f, 8f, p),
            )
        }
        else -> {
            val p = PaperFoldEasing.transform((t - 0.72f) / 0.18f)
            LeafPose(
                txRatio = 0.18f,
                tyRatio = shift,
                rotZ = lerp(-34f, -38f, p),
                rotY = lerp(8f, 0f, p),
            )
        }
    }
}

private fun lerp(a: Float, b: Float, f: Float): Float = a + (b - a) * f

/**
 * 全屏/局部加载浮层（Paper Fold 卡片居中展示），用于教务/一卡通/课表异步加载态。
 */
@Composable
fun PaperFoldVeil(
    visible: Boolean,
    label: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = BentoTheme.colors
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(180)),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background.copy(alpha = 0.72f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 196.dp, max = 260.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderStrong, RoundedCornerShape(26.dp))
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PaperFoldLoader(size = 64.dp)
                Text(
                    text = label,
                    color = colors.textPrimary,
                    style = BentoTheme.typography.bodyMedium,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = colors.textTertiary,
                        style = BentoTheme.typography.caption,
                    )
                }
            }
        }
    }
}
