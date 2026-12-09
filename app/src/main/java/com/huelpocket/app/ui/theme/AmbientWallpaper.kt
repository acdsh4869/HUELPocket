package com.huelpocket.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.huelpocket.glassui.GlassTheme
import kotlin.math.abs

/**
 * 柔雾氛围壁纸层（Ambient Soft-Mist Gradient Wallpaper）。
 *
 * 设计目标：让「液态玻璃」卡片后面**有东西可折射** —— 纯色 surface 上玻璃和实心卡片没有区别。
 * 这里只在根背景上画三笔极淡的、全部取色于 `MaterialTheme.colorScheme` 的渐变：
 * 顶部竖向薄雾 + 左上主色大柔光球 + 右下第三色柔光球。
 *
 * 为什么不用模糊 / 渐变位图：
 * - 全程 `drawWithCache`：三支渐变只在尺寸/配色/浓淡变化时重建一次，
 *   滚动与重绘时只是把缓存的 Brush 再画一遍（零分配），开销接近纯色背景；
 * - 颜色全部由当前调色盘推导，换主题 / 换深浅色自动跟着变，不需要准备 13 套素材。
 */

/** 浓淡档位（滑杆刻度）：25% / 45% / 65% / 85% / 100%。 */
val AMBIENT_WALLPAPER_STOPS: List<Float> = listOf(0.25f, 0.45f, 0.65f, 0.85f, 1.0f)

/** 浓淡下限：再淡就等于没开。 */
private const val INTENSITY_MIN = 0.25f

/** 浓淡上限：再浓就会压到正文对比度。 */
private const val INTENSITY_MAX = 1.0f

/** 把任意输入夹紧到合法浓淡区间（NaN / 越界都不会画出奇怪的东西）。 */
internal fun clampWallpaperIntensity(raw: Float): Float =
    if (raw.isNaN()) INTENSITY_MIN else raw.coerceIn(INTENSITY_MIN, INTENSITY_MAX)

/** 找出离当前浓淡最近的档位（滑杆高亮 / 刻度吸附用）。 */
internal fun nearestWallpaperStop(intensity: Float): Float {
    val target = clampWallpaperIntensity(intensity)
    return AMBIENT_WALLPAPER_STOPS.minBy { abs(it - target) }
}

/**
 * 三笔渐变各自的不透明度。
 *
 * 全部由 [intensity] 线性缩放，深色另用一套更低的系数：
 * 深色 OLED 底上同样的 alpha 会显得发灰（雾感过重），所以压到浅色的 ~0.75 倍。
 */
internal data class AmbientGlowAlphas(
    val topWash: Float,
    val primaryOrb: Float,
    val secondaryOrb: Float,
)

/**
 * 按浓淡与深浅色算出三笔渐变的不透明度。
 *
 * 关键约束：最浓（100%）时主光球也只有 0.16（浅色）/ 0.13（深色），
 * 远低于会吃掉正文对比度的程度 —— 背景是「柔雾」而不是「彩色壁纸」。
 */
internal fun resolveAmbientGlowAlphas(intensity: Float, dark: Boolean): AmbientGlowAlphas {
    val t = clampWallpaperIntensity(intensity)
    return if (dark) {
        AmbientGlowAlphas(
            topWash = 0.06f * t,
            primaryOrb = 0.13f * t,
            secondaryOrb = 0.08f * t,
        )
    } else {
        AmbientGlowAlphas(
            topWash = 0.08f * t,
            primaryOrb = 0.16f * t,
            secondaryOrb = 0.10f * t,
        )
    }
}

/**
 * 把柔雾氛围壁纸铺成背景。
 *
 * 用法：套在根背景 `Box` 上（见 `AppNav`），**不要**套在卡片上。
 * 关闭时只画一层 `surface`，与以前的纯色背景逐像素一致。
 */
@Composable
fun Modifier.ambientWallpaperBackground(): Modifier {
    val spec = LocalAmbientWallpaper.current
    val colorScheme = MaterialTheme.colorScheme
    val dark = GlassTheme.isDark

    val surface = colorScheme.surface
    val primary = colorScheme.primary
    val tertiary = colorScheme.tertiary
    val alphas = resolveAmbientGlowAlphas(spec.intensity, dark)
    val enabled = spec.enabled

    return drawWithCache {
        // drawWithCache 的构建块只在 **尺寸 / 颜色 / 浓淡** 变化时重跑一次，
        // 滚动、转场、每秒重绘都只走 onDrawBehind —— 三支 Brush 不重建、
        // 渐变 Stop 列表与 Offset 也不再每帧分配（旧 drawBehind 每次重绘都会 new 一遍）。
        val brushes: List<Brush> = if (!enabled) {
            emptyList()
        } else {
            val maxDimension = size.maxDimension
            listOf(
                // 1) 顶部竖向薄雾：从顶部主色微光渐隐到 55% 高度处透明，
                //    让状态栏与页面大标题那一带先有一层"空气感"。
                Brush.verticalGradient(
                    colors = listOf(primary.copy(alpha = alphas.topWash), Color.Transparent),
                    startY = 0f,
                    endY = size.height * 0.55f,
                ),
                // 2) 左上 / 上部偏中的主色大柔光球（半径 0.72 倍最长边，几乎盖住半屏，边缘极软）
                Brush.radialGradient(
                    colors = listOf(
                        primary.copy(alpha = alphas.primaryOrb),
                        primary.copy(alpha = alphas.primaryOrb * 0.35f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.18f, size.height * 0.08f),
                    radius = maxDimension * 0.72f,
                ),
                // 3) 右侧中下部第三色柔光球：与左上主色错开色相与位置，形成斜向的柔和渐变走向
                Brush.radialGradient(
                    colors = listOf(
                        tertiary.copy(alpha = alphas.secondaryOrb),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.90f, size.height * 0.62f),
                    radius = maxDimension * 0.62f,
                ),
            )
        }

        onDrawBehind {
            // 底色：永远先铺满 surface，保证关闭 / 极淡时也是干净的纯色
            drawRect(color = surface)
            // 直接回放缓存好的 Brush：每帧零分配
            brushes.forEach { drawRect(brush = it) }
        }
    }
}
