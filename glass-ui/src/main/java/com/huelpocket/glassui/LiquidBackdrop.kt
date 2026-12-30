package com.huelpocket.glassui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.huelpocket.glassui.internal.LiquidGlassEffects
import com.huelpocket.glassui.internal.glassAmbientShadow
import com.huelpocket.glassui.internal.glassRim

/**
 * 实时液态玻璃背景捕获状态（参考 `Kyant0/AndroidLiquidGlass` 的 `LayerBackdrop` 模型）。
 *
 * 用法约束：
 * 1. 将 [liquidBackdropSource] 挂在需要被折射的底层内容容器（例如 根底色 + 壁纸 + NavHost）上；
 * 2. 只有叠在捕获源**外部上层**的悬浮组件（如悬浮 Dock、滑块胶囊、迷你条）才应采样此状态；
 *    捕获源内部的子节点切勿反向采样自身，以免产生循环绘制。
 */
@Stable
public class LiquidBackdropState internal constructor(
    internal val graphicsLayer: GraphicsLayer,
) {
    internal var sourcePositionInWindow: Offset by mutableStateOf(Offset.Unspecified)
    internal var sourceSize: IntSize by mutableStateOf(IntSize.Zero)
    internal var isRecorded: Boolean by mutableStateOf(false)
}

/** 创建并记住一份 [LiquidBackdropState]。 */
@Composable
public fun rememberLiquidBackdropState(): LiquidBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidBackdropState(layer) }
}

/**
 * 标记当前容器为液态玻璃的实时背景捕获源。
 *
 * 将容器的完整绘制内容录进 [LiquidBackdropState.graphicsLayer]，再原样绘制到屏幕上；
 * 悬浮在其上方的 [LiquidGlassSurface] 或 [liquidGlassBackdrop] 会实时偏移采样此层并做折射。
 *
 * [enabled] = false 时**跳过离屏录制**，直接 [drawContent] 输出。
 * 全屏子页（内嵌 WebView 等）没有悬浮 Dock 需要采样，此时离屏录制会让每一帧都多走一次
 * `GraphicsLayer` 往返（含 SurfaceView/纹理合成），实测表现为进入即闪屏/黑闪；
 * 关掉录制后页面直接上屏。注意此时**不重置** [LiquidBackdropState.isRecorded]：
 * 退场中的 Dock 在 180ms 淡出期间仍能采样到「退场前最后一帧快照」，不会突然变透明。
 */
public fun Modifier.liquidBackdropSource(
    state: LiquidBackdropState,
    enabled: Boolean = true,
): Modifier = this
    .onGloballyPositioned { coords ->
        state.sourcePositionInWindow = coords.positionInWindow()
        state.sourceSize = coords.size
    }
    .drawWithContent {
        if (enabled && size.width >= 1f && size.height >= 1f) {
            state.graphicsLayer.record {
                this@drawWithContent.drawContent()
            }
            if (!state.isRecorded) {
                state.isRecorded = true
            }
            drawLayer(state.graphicsLayer)
        } else {
            drawContent()
        }
    }

/**
 * 液态玻璃材质参数。所有颜色均为可选覆写，默认自动读取当前 [GlassTheme] 的浅色/深色语义色。
 */
@Immutable
public data class LiquidGlassStyle(
    public val blurRadius: Dp = 10.dp,
    public val refractionHeight: Dp = 14.dp,
    public val refractionAmount: Dp = 20.dp,
    public val dispersion: Float = 0.14f,
    public val saturation: Float = 1.35f,
    public val tint: Color = Color.Unspecified,
    public val staticTint: Color = Color.Unspecified,
    public val rimLight: Color = Color.Unspecified,
    public val rimShadow: Color = Color.Unspecified,
    public val innerShadowAlpha: Float = 0.14f,
    public val fallbackBackdropColor: Color = Color.Unspecified,
)

/**
 * 液态玻璃容器：背景层实时折射 [backdrop] 内容，前景 [content] 保持完全锐利不被模糊或畸变。
 *
 * - API 33+ 且实时模糊开启时：启用 AGSL 圆弧透镜折射 + 边缘轻色散 + 菲涅尔高光边框 + 内阴影。
 * - API 32：平滑降级为 `RenderEffect` 实时模糊 + 方向光高光边框。
 * - API 31 / 低内存静态模式 / 无 [backdrop]：平滑降级为半透明毛玻璃 + 顶部柔光 + 方向光边框，绝不崩溃。
 */
@Composable
public fun LiquidGlassSurface(
    backdrop: LiquidBackdropState?,
    modifier: Modifier = Modifier,
    shape: Shape = GlassTheme.shapes.capsule,
    style: LiquidGlassStyle = LiquidGlassStyle(),
    shadow: Boolean = true,
    shadowColor: Color = GlassTheme.materials.chrome.shadowColor,
    shadowRadius: Dp = GlassTheme.materials.chrome.shadowRadius,
    shadowOffsetY: Dp = GlassTheme.materials.chrome.shadowOffsetY,
    contentColor: Color = GlassTheme.colors.textPrimary,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val shadowModifier = if (shadow) {
        Modifier.glassAmbientShadow(shape, shadowColor, shadowRadius, shadowOffsetY)
    } else {
        Modifier
    }
    Box(
        modifier = modifier.then(shadowModifier),
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .liquidGlassBackdrop(
                    backdrop = backdrop,
                    shape = shape,
                    style = style,
                ),
        )
        CompositionLocalProvider(
            LocalContentColor provides contentColor,
            LocalTextStyle provides GlassTheme.typography.body,
        ) {
            content()
        }
    }
}

/**
 * 仅绘制液态玻璃背景层的修饰符（**勿直接套在包含文字/图标的容器上**，否则子内容会被一起折射模糊）。
 *
 * 支持传入自定义 [windowPositionProvider] 与 [refractionBoost]（在绘制/图层阶段读取动画值），
 * 适用于跟手滑动的液态胶囊滑块：拖动全程零重组，且实时精准折射滑块下方的背景内容。
 */
@Composable
public fun Modifier.liquidGlassBackdrop(
    backdrop: LiquidBackdropState?,
    shape: Shape = GlassTheme.shapes.capsule,
    style: LiquidGlassStyle = LiquidGlassStyle(),
    windowPositionProvider: (() -> Offset)? = null,
    refractionBoost: () -> Float = { 0f },
): Modifier {
    val colors = GlassTheme.colors
    val chromeMaterial = GlassTheme.materials.chrome
    val isDark = GlassTheme.isDark
    val blurMode = GlassTheme.blurMode
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    val liveTint = if (style.tint.isSpecified) {
        style.tint
    } else if (isDark) {
        chromeMaterial.tint.copy(alpha = 0.42f)
    } else {
        chromeMaterial.tint.copy(alpha = 0.38f)
    }
    val fallbackTint = if (style.staticTint.isSpecified) {
        style.staticTint
    } else {
        chromeMaterial.staticTint
    }
    val rimLight = if (style.rimLight.isSpecified) style.rimLight else colors.rimLight
    val rimShadow = if (style.rimShadow.isSpecified) style.rimShadow else colors.rimShadow
    val fallbackBackdrop = if (style.fallbackBackdropColor.isSpecified) {
        style.fallbackBackdropColor
    } else {
        colors.backdropBase
    }

    val liveEnabled = blurMode == GlassBlurMode.Live &&
        backdrop != null &&
        (LiquidGlassEffects.supportsRuntimeShader() || LiquidGlassEffects.supportsBlurRenderEffect())

    if (!liveEnabled) {
        // API 31 / 低内存静态模式 / 无捕获源：平滑降级为半透明毛玻璃 + 顶部柔光 + 方向光渐变边框
        return this
            .glassRim(shape, rimLight, rimShadow)
            .clip(shape)
            .drawWithCache {
                val sheenBrush = Brush.verticalGradient(
                    0f to colors.sheen,
                    0.55f to colors.sheen.copy(alpha = 0f),
                )
                val innerShadowBrush = if (style.innerShadowAlpha > 0f) {
                    Brush.verticalGradient(
                        0.65f to Color.Transparent,
                        1f to rimShadow.copy(alpha = (rimShadow.alpha * style.innerShadowAlpha).coerceIn(0f, 0.35f)),
                    )
                } else {
                    null
                }
                onDrawBehind {
                    drawRect(fallbackTint)
                    drawRect(brush = sheenBrush)
                    if (innerShadowBrush != null) {
                        drawRect(brush = innerShadowBrush)
                    }
                }
            }
    }

    val shaderHandle = remember { LiquidGlassEffects.createShaderHandle() }
    val usesAgsl = shaderHandle != null && LiquidGlassEffects.supportsRuntimeShader()
    val ownWindowPosition = remember { mutableStateOf(Offset.Unspecified) }
    val effectCache = remember { CachedEffectHolder() }

    val trackModifier = if (windowPositionProvider == null) {
        Modifier.onGloballyPositioned { coords ->
            ownWindowPosition.value = coords.positionInWindow()
        }
    } else {
        Modifier
    }

    val blurPx = with(density) { style.blurRadius.toPx() }
    val refractionHeightPx = with(density) { style.refractionHeight.toPx() }
    val refractionAmountPx = with(density) { style.refractionAmount.toPx() }

    val overlayModifier = if (usesAgsl) {
        Modifier
    } else {
        // API 32（仅 RenderEffect 模糊）：在 blur 层外侧叠玻璃底色、柔光与方向光高光边框，确保高光边不被模糊糊掉
        Modifier
            .glassRim(shape, rimLight, rimShadow)
            .clip(shape)
            .drawWithCache {
                val sheenBrush = Brush.verticalGradient(
                    0f to colors.sheen,
                    0.55f to colors.sheen.copy(alpha = 0f),
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(liveTint)
                    drawRect(brush = sheenBrush)
                }
            }
    }

    return this
        .then(trackModifier)
        .then(overlayModifier)
        .graphicsLayer {
            clip = true
            this.shape = shape
            val w = size.width
            val h = size.height
            if (w >= 2f && h >= 2f) {
                val boost = refractionBoost().coerceIn(0f, 1f)
                val cornerPx = resolveCornerRadiusPx(shape, size, layoutDirection, density)
                val effectiveBlur = (blurPx * (1f - boost * 0.45f)).coerceAtLeast(0f)
                val effectiveRefraction = refractionAmountPx * (1f + boost * 0.45f)
                val effectiveDispersion = (style.dispersion + boost * 0.14f).coerceIn(0f, 0.45f)
                renderEffect = effectCache.getOrCreate(
                    widthPx = w,
                    heightPx = h,
                    cornerRadiusPx = cornerPx,
                    blurRadiusPx = effectiveBlur,
                    refractionHeightPx = refractionHeightPx,
                    refractionAmountPx = effectiveRefraction,
                    dispersion = effectiveDispersion,
                    saturation = style.saturation,
                    tint = liveTint,
                    rimLight = rimLight,
                    rimShadow = rimShadow,
                    innerShadowAlpha = style.innerShadowAlpha,
                    isDark = isDark,
                ) {
                    LiquidGlassEffects.buildLiquidEffect(
                        shaderHandle = shaderHandle,
                        widthPx = w,
                        heightPx = h,
                        cornerRadiusPx = cornerPx,
                        blurRadiusPx = effectiveBlur,
                        refractionHeightPx = refractionHeightPx,
                        refractionAmountPx = effectiveRefraction,
                        dispersion = effectiveDispersion,
                        saturation = style.saturation,
                        tintColor = liveTint,
                        rimLightColor = rimLight,
                        rimShadowColor = rimShadow,
                        innerShadowAlpha = style.innerShadowAlpha,
                        isDark = isDark,
                    )
                }
            }
        }
        .drawBehind {
            drawRect(fallbackBackdrop)
            val srcPos = backdrop!!.sourcePositionInWindow
            val dstPos = windowPositionProvider?.invoke() ?: ownWindowPosition.value
            if (backdrop.isRecorded && srcPos.isSpecified && dstPos.isSpecified) {
                translate(left = srcPos.x - dstPos.x, top = srcPos.y - dstPos.y) {
                    drawLayer(backdrop.graphicsLayer)
                }
            }
        }
}

private fun resolveCornerRadiusPx(
    shape: Shape,
    size: androidx.compose.ui.geometry.Size,
    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
    density: androidx.compose.ui.unit.Density,
): Float = when (val outline = shape.createOutline(size, layoutDirection, density)) {
    is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
    is Outline.Rectangle -> 0f
    is Outline.Generic -> minOf(size.width, size.height) * 0.5f
}

private class CachedEffectHolder {
    private var lastKey: EffectKey? = null
    private var lastEffect: RenderEffect? = null

    fun getOrCreate(
        widthPx: Float,
        heightPx: Float,
        cornerRadiusPx: Float,
        blurRadiusPx: Float,
        refractionHeightPx: Float,
        refractionAmountPx: Float,
        dispersion: Float,
        saturation: Float,
        tint: Color,
        rimLight: Color,
        rimShadow: Color,
        innerShadowAlpha: Float,
        isDark: Boolean,
        factory: () -> RenderEffect?,
    ): RenderEffect? {
        // 将高频动画浮点按 0.02 量化缓存，既保持丝滑过渡又避免静止期每帧重分配 RenderEffect
        val key = EffectKey(
            w = widthPx.toInt(),
            h = heightPx.toInt(),
            r = (cornerRadiusPx * 2f).toInt(),
            blur = (blurRadiusPx * 4f).toInt(),
            rh = (refractionHeightPx * 2f).toInt(),
            ra = (refractionAmountPx * 4f).toInt(),
            disp = (dispersion * 100f).toInt(),
            sat = (saturation * 100f).toInt(),
            tint = tint,
            rimLight = rimLight,
            rimShadow = rimShadow,
            innerShadow = (innerShadowAlpha * 100f).toInt(),
            isDark = isDark,
        )
        if (key == lastKey) return lastEffect
        val created = factory()
        lastKey = key
        lastEffect = created
        return created
    }

    private data class EffectKey(
        val w: Int,
        val h: Int,
        val r: Int,
        val blur: Int,
        val rh: Int,
        val ra: Int,
        val disp: Int,
        val sat: Int,
        val tint: Color,
        val rimLight: Color,
        val rimShadow: Color,
        val innerShadow: Int,
        val isDark: Boolean,
    )
}
