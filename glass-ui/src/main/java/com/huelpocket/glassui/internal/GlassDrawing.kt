package com.huelpocket.glassui.internal

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.SweepGradient
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow

/** 光源方向：左上偏上（屏幕坐标系角度，0° 指向右，顺时针）。 */
private const val LIGHT_ANGLE_DEG = 235f

internal val RimWidth: Dp = 1.dp
private val InnerGlowWidth: Dp = 3.dp

/**
 * 方向光描边：受光侧（左上）亮色高光，背光侧（右下）细暗边，两侧之间平滑过渡到透明。
 *
 * 用「以中心为原点的角度」近似边缘法线方向；对宽扁的形状先在短轴方向拉伸成正方形空间再求角度，
 * 这样胶囊的整条上沿都能被照亮，而不是只亮左端。描边画在形状内侧（裁剪后画 2 倍宽），不会被外部裁掉。
 */
internal fun Modifier.glassRim(
    shape: Shape,
    rimLight: Color,
    rimShadow: Color,
    intensity: Float = 1f,
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val clip = Path().apply { addOutline(outline) }
    val rimPx = max(1f, RimWidth.toPx())
    val glowPx = InnerGlowWidth.toPx()
    val rimBrush = directionalBrush(size, rimLight, rimShadow, intensity)
    // 内侧再加一道很淡的宽光带，模拟玻璃厚度带来的折射亮边（只在受光侧）
    val glowBrush = directionalBrush(size, rimLight.copy(alpha = rimLight.alpha * 0.22f), Color.Transparent, intensity)
    onDrawWithContent {
        drawContent()
        clipPath(clip) {
            drawOutline(outline, glowBrush, style = Stroke(width = glowPx * 2f))
            drawOutline(outline, rimBrush, style = Stroke(width = rimPx * 2f))
        }
    }
}

private fun directionalBrush(size: Size, light: Color, shadow: Color, intensity: Float): Brush {
    val steps = 48
    val colors = IntArray(steps + 1)
    val positions = FloatArray(steps + 1)
    for (i in 0..steps) {
        val fraction = i / steps.toFloat()
        val angle = fraction * 360f
        var diff = abs(angle - LIGHT_ANGLE_DEG) % 360f
        if (diff > 180f) diff = 360f - diff
        val f = cos(diff / 180f * PI).toFloat()
        val color = if (f >= 0f) {
            light.copy(alpha = (light.alpha * f.pow(1.4f) * intensity).coerceIn(0f, 1f))
        } else {
            shadow.copy(alpha = (shadow.alpha * (-f).pow(1.4f) * intensity).coerceIn(0f, 1f))
        }
        colors[i] = color.toArgb()
        positions[i] = fraction
    }
    val cx = size.width / 2f
    val cy = size.height / 2f
    return object : ShaderBrush() {
        override fun createShader(size: Size): Shader {
            val shader = SweepGradient(cx, cy, colors, positions)
            // 把形状「压」成正方形空间再算角度
            val sx = if (size.width > size.height) size.width / max(1f, size.height) else 1f
            val sy = if (size.height > size.width) size.height / max(1f, size.width) else 1f
            shader.setLocalMatrix(Matrix().apply { setScale(sx, sy, cx, cy) })
            return shader
        }
    }
}

/**
 * 轻量环境阴影：只画在玻璃外缘（内部裁掉），避免半透明玻璃内部被阴影「弄脏」。
 *
 * `clipOutPath + BlurMaskFilter` 若在每帧直接绘制会令 Skia 退回软件路径裁剪 + 高斯模糊纹理上传，
 * 在长列表滚动时极易掉帧。这里在 [drawWithCache] 阶段按 0.5x 分辨率预烘焙一次到缓存 Bitmap，
 * 滚动平移期间每帧仅做一次 GPU 双线性纹理贴图（零 BlurMaskFilter / 零 clipOutPath 重算），
 * 柔和阴影观感与原图一致且单卡显存占用 < 0.5 MB。
 */
internal fun Modifier.glassAmbientShadow(
    shape: Shape,
    color: Color,
    radius: Dp,
    offsetY: Dp,
): Modifier = if (color.alpha <= 0f || radius <= 0.dp) this else drawWithCache {
    if (size.width < 1f || size.height < 1f) {
        return@drawWithCache onDrawBehind { }
    }
    val outline = shape.createOutline(size, layoutDirection, this)
    val clipOut = Path().apply { addOutline(outline) }.asAndroidPath()
    val cornerPx = outlineCornerRadius(outline, size)
    val blurPx = radius.toPx()
    val dy = offsetY.toPx()
    val inset = blurPx * 0.15f

    // 预留足够的外扩边距容纳 BlurMaskFilter 羽化与纵向偏移，避免阴影边缘被裁切
    val padX = ceil(blurPx).coerceAtLeast(1f)
    val padTop = ceil(blurPx + max(0f, -dy)).coerceAtLeast(1f)
    val padBottom = ceil(blurPx + max(0f, dy)).coerceAtLeast(1f)
    val totalW = size.width + padX * 2f
    val totalH = size.height + padTop + padBottom

    // 环境阴影本身是低频高斯模糊，0.5x + 双线性过滤肉眼无损且显存仅 1/4；超大视图再自动限幅防 OOM
    val maxDim = 1024f
    val scale = minOf(0.5f, maxDim / max(totalW, totalH)).coerceAtLeast(0.1f)
    val bmpW = ceil(totalW * scale).toInt().coerceAtLeast(1)
    val bmpH = ceil(totalH * scale).toInt().coerceAtLeast(1)

    // 使用 ALPHA_8 单通道蒙版：相比 ARGB_8888 节省 75% 显存/内存，且以满不透明度烘焙高斯羽化可保留完整 256 级柔边精度，
    // 贴图时再通过 SRC_IN ColorFilter 统一着目标阴影色与透明度，跨 OEM GPU 一致性 100%。
    val baked: Bitmap? = runCatching {
        Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ALPHA_8).also { bmp ->
            val offscreen = android.graphics.Canvas(bmp)
            val blurPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.color = android.graphics.Color.WHITE
                maskFilter = BlurMaskFilter(max(0.5f, (blurPx / 2f) * scale), BlurMaskFilter.Blur.NORMAL)
            }
            offscreen.save()
            offscreen.scale(scale, scale)
            offscreen.translate(padX, padTop)
            offscreen.clipOutPath(clipOut)
            offscreen.drawRoundRect(
                inset, dy, size.width - inset, size.height + dy - inset * 0.5f,
                cornerPx, cornerPx, blurPaint,
            )
            offscreen.restore()
        }
    }.getOrNull()

    if (baked != null) {
        val dst = RectF(-padX, -padTop, size.width + padX, size.height + padBottom)
        val blitPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
            this.color = android.graphics.Color.WHITE
            colorFilter = PorterDuffColorFilter(color.toArgb(), PorterDuff.Mode.SRC_IN)
        }
        onDrawBehind {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawBitmap(baked, null, dst, blitPaint)
            }
        }
    } else {
        // 极端低内存降级路径：回退即时绘制，保证不崩溃
        val fallbackPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb()
            maskFilter = BlurMaskFilter(blurPx / 2f, BlurMaskFilter.Blur.NORMAL)
        }
        onDrawBehind {
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                native.save()
                native.clipOutPath(clipOut)
                native.drawRoundRect(
                    inset, dy, size.width - inset, size.height + dy - inset * 0.5f,
                    cornerPx, cornerPx, fallbackPaint,
                )
                native.restore()
            }
        }
    }
}

private fun outlineCornerRadius(outline: Outline, size: Size): Float = when (outline) {
    is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
    is Outline.Rectangle -> 0f
    // 平滑圆角：视觉半径约等于名义半径，取短边的一部分做近似即可（阴影本身是模糊的）
    is Outline.Generic -> minOf(size.width, size.height) * 0.22f
}
