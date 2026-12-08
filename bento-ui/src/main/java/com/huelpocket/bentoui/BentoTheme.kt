package com.huelpocket.bentoui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class BentoColors(
    val isDark: Boolean,
    val accentHue: Float,
    val wallpaperActive: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceTranslucent: Color,
    val surfaceSubtle: Color,
    val surfacePressed: Color,
    val rail: Color,
    val borderHairline: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val accentSoftStrong: Color,
    val ok: Color,
    val okSoft: Color,
    val warn: Color,
    val warnSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val dockSurface: Color,
    val dockBorder: Color,
) {
    /** 卡片实际背景：柔雾/自定义壁纸开启时自动切清透白/深石墨，保证背景透出与正文可读 */
    val cardSurface: Color
        get() = if (wallpaperActive) surfaceTranslucent else surface
}

@Immutable
data class BentoShapes(
    val card: RoundedCornerShape = RoundedCornerShape(22.dp),
    val tile: RoundedCornerShape = RoundedCornerShape(15.dp),
    val small: RoundedCornerShape = RoundedCornerShape(11.dp),
    val pill: RoundedCornerShape = CircleShape,
)

@Immutable
data class BentoTypography(
    val pageTitle: TextStyle,
    val sectionTitle: TextStyle,
    val cardTitle: TextStyle,
    val heroMetric: TextStyle,
    val body: TextStyle,
    val bodyMedium: TextStyle,
    val caption: TextStyle,
    val label: TextStyle,
    val tabularBody: TextStyle,
    val tabularCaption: TextStyle,
)

fun bentoColors(
    dark: Boolean,
    accentHue: Float = OklchColor.DEFAULT_HUE,
    wallpaperActive: Boolean = true,
    customAccent: Color = Color.Unspecified,
): BentoColors {
    val accent = if (customAccent != Color.Unspecified) {
        customAccent
    } else if (dark) {
        OklchColor.toColor(l = 0.73f, c = 0.145f, hDegrees = accentHue)
    } else {
        OklchColor.toColor(l = 0.50f, c = 0.165f, hDegrees = accentHue)
    }

    // 数学上白字与深墨字的 WCAG 等对比度交点为 L ≈ 0.18，确保任意 0°–330° 色相均达到 AA 级可读性
    val onAccent = if (accent.luminance() > 0.22f) Color(0xFF0D1017) else Color.White
    val accentSoft = accent.copy(alpha = if (dark) 0.17f else 0.10f)
    val accentSoftStrong = accent.copy(alpha = if (dark) 0.25f else 0.17f)

    return if (dark) {
        BentoColors(
            isDark = true,
            accentHue = accentHue,
            wallpaperActive = wallpaperActive,
            background = Color(0xFF0D0F14),
            surface = Color(0xFF161922),
            surfaceElevated = Color(0xFF1D212D),
            surfaceTranslucent = Color(0xFF161922).copy(alpha = 0.80f),
            surfaceSubtle = Color(0xFF202532),
            surfacePressed = Color(0xFF282E3E),
            rail = Color(0xFF252B3A),
            borderHairline = Color.White.copy(alpha = 0.08f),
            borderStrong = Color.White.copy(alpha = 0.14f),
            textPrimary = Color(0xFFF2F5FA),
            textSecondary = Color(0xFF9AA5B8),
            textTertiary = Color(0xFF667085),
            accent = accent,
            onAccent = onAccent,
            accentSoft = accentSoft,
            accentSoftStrong = accentSoftStrong,
            ok = Color(0xFF34D399),
            okSoft = Color(0xFF34D399).copy(alpha = 0.16f),
            warn = Color(0xFFFBBF24),
            warnSoft = Color(0xFFFBBF24).copy(alpha = 0.16f),
            danger = Color(0xFFF87171),
            dangerSoft = Color(0xFFF87171).copy(alpha = 0.16f),
            dockSurface = Color(0xFF161A24).copy(alpha = 0.86f),
            dockBorder = Color.White.copy(alpha = 0.14f),
        )
    } else {
        BentoColors(
            isDark = false,
            accentHue = accentHue,
            wallpaperActive = wallpaperActive,
            background = Color(0xFFF3F5F8),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFFFFFFF),
            surfaceTranslucent = Color.White.copy(alpha = 0.82f),
            surfaceSubtle = Color(0xFFE9EEF4),
            surfacePressed = Color(0xFFDFE6EF),
            rail = Color(0xFFDCE2EC),
            borderHairline = Color(0xFF0F172A).copy(alpha = 0.065f),
            borderStrong = Color(0xFF0F172A).copy(alpha = 0.115f),
            textPrimary = Color(0xFF0F172A),
            textSecondary = Color(0xFF4B5565),
            textTertiary = Color(0xFF8490A3),
            accent = accent,
            onAccent = onAccent,
            accentSoft = accentSoft,
            accentSoftStrong = accentSoftStrong,
            ok = Color(0xFF0F9D6E),
            okSoft = Color(0xFF0F9D6E).copy(alpha = 0.11f),
            warn = Color(0xFFD97706),
            warnSoft = Color(0xFFD97706).copy(alpha = 0.11f),
            danger = Color(0xFFDC2626),
            dangerSoft = Color(0xFFDC2626).copy(alpha = 0.10f),
            dockSurface = Color.White.copy(alpha = 0.84f),
            dockBorder = Color.White.copy(alpha = 0.88f),
        )
    }
}

fun bentoTypography(serifDisplayFamily: FontFamily? = null): BentoTypography {
    val displayFamily = serifDisplayFamily ?: FontFamily.Default
    val displayWeight = if (serifDisplayFamily != null) FontWeight.SemiBold else FontWeight.Bold
    val displayTracking = if (serifDisplayFamily != null) (-0.2).sp else (-0.5).sp

    return BentoTypography(
        pageTitle = TextStyle(
            fontFamily = displayFamily,
            fontWeight = displayWeight,
            fontSize = 26.sp,
            lineHeight = 31.sp,
            letterSpacing = displayTracking,
        ),
        sectionTitle = TextStyle(
            fontFamily = displayFamily,
            fontWeight = displayWeight,
            fontSize = 19.sp,
            lineHeight = 24.sp,
            letterSpacing = displayTracking,
        ),
        cardTitle = TextStyle(
            fontFamily = displayFamily,
            fontWeight = displayWeight,
            fontSize = 17.sp,
            lineHeight = 22.sp,
        ),
        heroMetric = TextStyle(
            fontFamily = FontFamily.Default,
            fontWeight = FontWeight.Bold,
            fontSize = 32.sp,
            lineHeight = 36.sp,
            letterSpacing = (-0.8).sp,
            fontFeatureSettings = "tnum",
        ),
        body = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        bodyMedium = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
        caption = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ),
        label = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            letterSpacing = 0.2.sp,
        ),
        tabularBody = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontFeatureSettings = "tnum",
        ),
        tabularCaption = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            fontFeatureSettings = "tnum",
        ),
    )
}

val LocalBentoColors = staticCompositionLocalOf { bentoColors(dark = false) }
val LocalBentoShapes = staticCompositionLocalOf { BentoShapes() }
val LocalBentoTypography = staticCompositionLocalOf { bentoTypography() }

object BentoTheme {
    val colors: BentoColors
        @Composable
        @ReadOnlyComposable
        get() = LocalBentoColors.current

    val shapes: BentoShapes
        @Composable
        @ReadOnlyComposable
        get() = LocalBentoShapes.current

    val typography: BentoTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalBentoTypography.current
}

@Composable
fun BentoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accentHue: Float = OklchColor.DEFAULT_HUE,
    wallpaperActive: Boolean = true,
    customAccent: Color = Color.Unspecified,
    serifDisplayFamily: FontFamily? = null,
    content: @Composable () -> Unit,
) {
    val colors = remember(darkTheme, accentHue, wallpaperActive, customAccent) {
        bentoColors(
            dark = darkTheme,
            accentHue = accentHue,
            wallpaperActive = wallpaperActive,
            customAccent = customAccent,
        )
    }
    val typography = remember(serifDisplayFamily) {
        bentoTypography(serifDisplayFamily = serifDisplayFamily)
    }
    val shapes = remember { BentoShapes() }

    CompositionLocalProvider(
        LocalBentoColors provides colors,
        LocalBentoShapes provides shapes,
        LocalBentoTypography provides typography,
        content = content,
    )
}
