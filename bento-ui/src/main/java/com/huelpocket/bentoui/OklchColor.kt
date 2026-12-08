package com.huelpocket.bentoui

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 轻量化 OKLCH → sRGB 色彩引擎（Björn Ottosson 标准矩阵）。
 *
 * 用于 Hue Orbit 色环驱动全站主题色：在同一感知明度 L 与色度 C 下，
 * 旋转 0°–330° 任意色相均能维持稳定易读的视觉权重与对比度。
 */
object OklchColor {

    /** 12 档 30° 轨道色相的中文名称 */
    val HUE_NAMES: Map<Int, String> = mapOf(
        0 to "绯红",
        30 to "赤陶",
        60 to "琥珀",
        90 to "青柠",
        120 to "苔绿",
        150 to "翡翠",
        180 to "碧青",
        210 to "晴蓝",
        240 to "钴蓝",
        270 to "靛紫",
        300 to "暮紫",
        330 to "莓粉",
    )

    const val DEFAULT_HUE: Float = 240f

    /** 将任意色相角归一化到 [0, 360) 并吸附到最近的 30° 档位 */
    fun snapHue(degrees: Float): Int {
        val normalized = ((degrees % 360f) + 360f) % 360f
        return ((normalized / 30f).roundToInt() * 30) % 360
    }

    fun hueLabel(degrees: Float): String {
        val snapped = snapHue(degrees)
        return HUE_NAMES[snapped] ?: "${snapped}°"
    }

    /**
     * OKLCH(l, c, hDegrees) 转 Compose [Color]。
     *
     * @param l 感知明度 [0, 1]
     * @param c 色度 [0, ~0.37]
     * @param hDegrees 色相角（度）
     * @param alpha 不透明度 [0, 1]
     */
    fun toColor(l: Float, c: Float, hDegrees: Float, alpha: Float = 1f): Color {
        val hRad = hDegrees * (PI / 180.0)
        val a = c * cos(hRad)
        val b = c * sin(hRad)

        val l_ = l + 0.3963377774 * a + 0.2158037573 * b
        val m_ = l - 0.1055613458 * a - 0.0638541728 * b
        val s_ = l - 0.0894841775 * a - 1.2914855480 * b

        val l3 = l_ * l_ * l_
        val m3 = m_ * m_ * m_
        val s3 = s_ * s_ * s_

        val rLin = +4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3
        val gLin = -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3
        val bLin = -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3

        return Color(
            red = linearToSrgb(rLin),
            green = linearToSrgb(gLin),
            blue = linearToSrgb(bLin),
            alpha = alpha.coerceIn(0f, 1f),
        )
    }

    private fun linearToSrgb(channel: Double): Float {
        val clamped = channel.coerceIn(0.0, 1.0)
        val encoded = if (clamped <= 0.0031308) {
            12.92 * clamped
        } else {
            1.055 * clamped.pow(1.0 / 2.4) - 0.055
        }
        return encoded.toFloat().coerceIn(0f, 1f)
    }
}
