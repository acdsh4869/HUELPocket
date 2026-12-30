package com.huelpocket.glassui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.isSpecified
import com.huelpocket.glassui.internal.glassAmbientShadow
import com.huelpocket.glassui.internal.glassRim

/**
 * 通用玻璃面：所有 Glass* 组件的底层积木，主 App 自定义玻璃块时直接用它。
 *
 * 绘制层次（自下而上）：环境阴影（仅外缘）→ 半透明层级底色 → [tint] 染色 → 顶部柔光 →
 * 内容 → 方向光描边（左上高光 / 右下暗边）。
 *
 * 需要实时折射下方滚动内容的悬浮胶囊/浮层，请使用 [LiquidGlassSurface] 并挂接 [liquidBackdropSource]。
 *
 * @param shape 形状，默认卡片圆角（24dp）。建议取 [GlassTheme.shapes] 中的档位。
 * @param level 玻璃层级，决定底色透明度与阴影规格。
 * @param tint 额外染色（如课程颜色），需自带透明度，例如 `Color(0xFF34C759).copy(alpha = 0.25f)`。
 * @param shadow 是否绘制轻量环境阴影。
 * @param contentColor 内部 Text / Icon 的默认颜色。
 */
@Composable
public fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = GlassTheme.shapes.card,
    level: GlassLevel = GlassLevel.Regular,
    tint: Color = Color.Unspecified,
    shadow: Boolean = true,
    contentColor: Color = GlassTheme.colors.textPrimary,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    GlassContainer(
        modifier = modifier,
        shape = shape,
        level = level,
        tint = tint,
        shadow = shadow,
        contentColor = contentColor,
        contentAlignment = contentAlignment,
        content = content,
    )
}

@Composable
internal fun GlassContainer(
    modifier: Modifier,
    shape: Shape,
    level: GlassLevel,
    tint: Color = Color.Unspecified,
    shadow: Boolean = true,
    pressedProgress: () -> Float = { 0f },
    contentColor: Color = GlassTheme.colors.textPrimary,
    contentAlignment: Alignment = Alignment.TopStart,
    propagateMinConstraints: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = GlassTheme.colors
    val material = GlassTheme.materials[level]
    val shadowModifier = if (shadow) {
        Modifier.glassAmbientShadow(shape, material.shadowColor, material.shadowRadius, material.shadowOffsetY)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .then(shadowModifier)
            .glassRim(shape, colors.rimLight, colors.rimShadow)
            .clip(shape),
        contentAlignment = contentAlignment,
        propagateMinConstraints = propagateMinConstraints,
    ) {
        Box(
            Modifier
                .matchParentSize()
                .drawWithCache {
                    val sheenBrush = Brush.verticalGradient(
                        0f to colors.sheen,
                        0.55f to colors.sheen.copy(alpha = 0f),
                    )
                    onDrawBehind {
                        drawRect(material.staticTint)
                        if (tint.isSpecified) drawRect(tint)
                        drawRect(brush = sheenBrush)
                        val pressed = pressedProgress()
                        if (pressed > 0f) {
                            drawRect(colors.pressedOverlay.copy(alpha = colors.pressedOverlay.alpha * pressed))
                        }
                    }
                },
        )
        CompositionLocalProvider(
            LocalContentColor provides contentColor,
            LocalTextStyle provides GlassTheme.typography.body,
        ) {
            content()
        }
    }
}
