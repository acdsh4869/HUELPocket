package com.huelpocket.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.huelpocket.app.R
import com.huelpocket.app.data.prefs.DarkMode
import com.huelpocket.app.data.prefs.ThemePreset
import com.huelpocket.bentoui.BentoColors
import com.huelpocket.bentoui.BentoTheme
import com.huelpocket.bentoui.OklchColor
import com.huelpocket.bentoui.bentoColors

internal val NotoSerifSc = FontFamily(Font(R.font.noto_serif_sc_semibold, FontWeight.SemiBold))

/**
 * 全应用主题（Bento 设计系统 + Material3 桥接）。
 *
 * 主视觉由 [BentoTheme] + OKLCH 色相 [accentHue] 驱动；
 * 当 [useDynamicColor] 开启时，自动提取 Android 12+ 系统动态主色覆写 Bento 强调色。
 * 同步桥接 [MaterialTheme.colorScheme] 与（过渡期的）[GlassTheme]，保证所有页面与系统弹窗色彩一致。
 */
@Composable
fun HUELPocketTheme(
    darkMode: DarkMode = DarkMode.SYSTEM,
    preset: ThemePreset = ThemePreset.GLASS,
    serifTitles: Boolean = true,
    accentHue: Float = OklchColor.DEFAULT_HUE,
    useDynamicColor: Boolean = false,
    wallpaperActive: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val dark = when (darkMode) {
        DarkMode.SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }

    val dynamicPrimary = remember(useDynamicColor, dark) {
        if (!useDynamicColor) {
            Color.Unspecified
        } else {
            val dyn = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dyn.primary
        }
    }

    val resolvedBento = remember(dark, accentHue, wallpaperActive, dynamicPrimary) {
        bentoColors(
            dark = dark,
            accentHue = accentHue,
            wallpaperActive = wallpaperActive,
            customAccent = dynamicPrimary,
        )
    }

    val m3Scheme = remember(resolvedBento) { bentoToMaterialColorScheme(resolvedBento) }

    BentoTheme(
        darkTheme = dark,
        accentHue = accentHue,
        wallpaperActive = wallpaperActive,
        customAccent = dynamicPrimary,
        serifDisplayFamily = if (serifTitles) NotoSerifSc else null,
    ) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = remember(serifTitles) { if (serifTitles) serifTitleTypography() else Typography() },
            content = content,
        )
    }
}

private fun bentoToMaterialColorScheme(b: BentoColors): ColorScheme = if (b.isDark) {
    darkColorScheme(
        primary = b.accent,
        onPrimary = b.onAccent,
        primaryContainer = b.accentSoftStrong,
        onPrimaryContainer = b.textPrimary,
        secondary = b.textSecondary,
        onSecondary = b.background,
        secondaryContainer = b.surfaceSubtle,
        onSecondaryContainer = b.textPrimary,
        tertiary = b.ok,
        onTertiary = b.background,
        background = b.background,
        onBackground = b.textPrimary,
        surface = b.background,
        onSurface = b.textPrimary,
        surfaceVariant = b.surfaceSubtle,
        onSurfaceVariant = b.textSecondary,
        outline = b.borderStrong,
        outlineVariant = b.borderHairline,
        surfaceContainerLowest = Color(0xFF090B0E),
        surfaceContainerLow = b.surface,
        surfaceContainer = b.surface,
        surfaceContainerHigh = b.surfaceElevated,
        surfaceContainerHighest = b.surfacePressed,
        error = b.danger,
        onError = Color(0xFF1A0707),
    )
} else {
    lightColorScheme(
        primary = b.accent,
        onPrimary = b.onAccent,
        primaryContainer = b.accentSoftStrong,
        onPrimaryContainer = b.textPrimary,
        secondary = b.textSecondary,
        onSecondary = Color.White,
        secondaryContainer = b.surfaceSubtle,
        onSecondaryContainer = b.textPrimary,
        tertiary = b.ok,
        onTertiary = Color.White,
        background = b.background,
        onBackground = b.textPrimary,
        surface = b.background,
        onSurface = b.textPrimary,
        surfaceVariant = b.surfaceSubtle,
        onSurfaceVariant = b.textSecondary,
        outline = b.borderStrong,
        outlineVariant = b.borderHairline,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF8FAFC),
        surfaceContainer = b.surface,
        surfaceContainerHigh = b.surfaceSubtle,
        surfaceContainerHighest = b.surfacePressed,
        error = b.danger,
        onError = Color.White,
    )
}

/** 兼容保留：供现有引用或单元测试使用 */
@Composable
fun rememberAppColorScheme(
    preset: ThemePreset,
    dark: Boolean,
    variant: SchemeVariant = SchemeVariant.TONAL_SPOT,
): ColorScheme {
    val context = LocalContext.current
    return remember(preset, dark, variant) {
        when (preset) {
            ThemePreset.DYNAMIC ->
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            ThemePreset.WARM -> warmColorScheme(dark)
            else -> bentoToMaterialColorScheme(bentoColors(dark = dark))
        }
    }
}

/** 兼容保留暖米配色定义 */
internal fun warmColorScheme(dark: Boolean): ColorScheme =
    bentoToMaterialColorScheme(bentoColors(dark = dark, accentHue = 30f))

/**
 * 衬线标题字体：8 个标题级角色改用思源宋体 SemiBold，正文与数字保持无衬线。
 */
private fun serifTitleTypography(): Typography {
    val base = Typography()
    return base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = NotoSerifSc, fontWeight = FontWeight.SemiBold),
        displayMedium = base.displayMedium.copy(fontFamily = NotoSerifSc, fontWeight = FontWeight.SemiBold),
        displaySmall = base.displaySmall.copy(fontFamily = NotoSerifSc, fontWeight = FontWeight.SemiBold),
        headlineLarge = base.headlineLarge.copy(fontFamily = NotoSerifSc, fontWeight = FontWeight.SemiBold),
        headlineMedium = base.headlineMedium.copy(fontFamily = NotoSerifSc, fontWeight = FontWeight.SemiBold),
        headlineSmall = base.headlineSmall.copy(fontFamily = NotoSerifSc, fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontFamily = NotoSerifSc, fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontFamily = NotoSerifSc, fontWeight = FontWeight.SemiBold),
    )
}
