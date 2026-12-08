package com.huelpocket.bentoui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.max

/**
 * 柔雾氛围壁纸层（与 Hue Orbit 主题色相实时联动）。
 *
 * 纯 Canvas 径向柔光绘制，无需昂贵实时 RenderEffect，在所有 Android 12+ 机型上稳定 120Hz，
 * 与透光 BentoCard 叠加呈现温润的书桌/纸感氛围。
 */
@Composable
fun AmbientWallpaperLayer(
    modifier: Modifier = Modifier,
    hueDegrees: Float = BentoTheme.colors.accentHue,
    opacity: Float = 0.92f,
) {
    val colors = BentoTheme.colors
    val isDark = colors.isDark
    val alphaScale = opacity.coerceIn(0f, 1f)

    val orb1 = OklchColor.toColor(
        l = if (isDark) 0.42f else 0.78f,
        c = if (isDark) 0.12f else 0.12f,
        hDegrees = hueDegrees,
        alpha = (if (isDark) 0.24f else 0.36f) * alphaScale,
    )
    val orb2 = OklchColor.toColor(
        l = if (isDark) 0.44f else 0.85f,
        c = if (isDark) 0.10f else 0.10f,
        hDegrees = (hueDegrees + 55f) % 360f,
        alpha = (if (isDark) 0.20f else 0.32f) * alphaScale,
    )
    val orb3 = OklchColor.toColor(
        l = if (isDark) 0.40f else 0.87f,
        c = if (isDark) 0.08f else 0.08f,
        hDegrees = (hueDegrees - 45f + 360f) % 360f,
        alpha = (if (isDark) 0.16f else 0.28f) * alphaScale,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val baseR = max(w, h)

            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(orb1, Color.Transparent),
                    center = Offset(w * 0.14f, h * 0.08f),
                    radius = baseR * 0.72f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(orb2, Color.Transparent),
                    center = Offset(w * 0.88f, h * 0.24f),
                    radius = baseR * 0.65f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(orb3, Color.Transparent),
                    center = Offset(w * 0.46f, h * 0.94f),
                    radius = baseR * 0.70f,
                ),
            )
        }
    }
}
