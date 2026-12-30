package com.huelpocket.glassui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role

private val ZERO_PRESS_PROGRESS: () -> Float = { 0f }

/**
 * 玻璃卡片。
 *
 * @param onClick 非空时卡片可点击：按下时轻微缩小并提亮（无水波纹）。
 * @param shape 默认 24dp 卡片圆角；课程格子等紧凑场景用 `GlassTheme.shapes.compact`（12dp）。
 * @param tint 额外染色，需自带透明度（如课程色 25%）。
 * @param contentPadding 内边距，默认 16dp。
 * @param onLongClick 非空时卡片支持长按交互，复用同一套按压弹簧缩放与提亮。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
public fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = GlassTheme.shapes.card,
    tint: Color = Color.Unspecified,
    level: GlassLevel = GlassLevel.Regular,
    shadow: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(GlassSpacing.X2),
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interactive = onClick != null || onLongClick != null
    val cardModifier: Modifier
    val pressedProgress: () -> Float
    if (interactive) {
        val interaction = remember { MutableInteractionSource() }
        val press = rememberPressProgress(interaction, enabled = true)
        val clickModifier = if (onLongClick != null) {
            Modifier.combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick ?: {},
                onLongClick = onLongClick,
            )
        } else {
            Modifier.clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick!!,
            )
        }
        cardModifier = modifier
            .pressScale(press, PRESSED_SCALE_CARD)
            .then(clickModifier)
        pressedProgress = { press.value }
    } else {
        cardModifier = modifier
        pressedProgress = ZERO_PRESS_PROGRESS
    }
    GlassContainer(
        modifier = cardModifier,
        shape = shape,
        level = level,
        tint = tint,
        shadow = shadow,
        pressedProgress = pressedProgress,
    ) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

internal const val PRESSED_SCALE_CARD = 0.97f
internal const val PRESSED_SCALE_BUTTON = 0.95f

@Composable
internal fun rememberPressProgress(interaction: MutableInteractionSource, enabled: Boolean): State<Float> {
    val pressed by interaction.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "glassPress",
    )
}

internal fun Modifier.pressScale(progress: State<Float>, pressedScale: Float): Modifier = graphicsLayer {
    val s = 1f - (1f - pressedScale) * progress.value
    scaleX = s
    scaleY = s
}
