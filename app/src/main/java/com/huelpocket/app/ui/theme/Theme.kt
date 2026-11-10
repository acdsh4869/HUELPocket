package com.huelpocket.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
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
import com.huelpocket.glassui.GlassTheme
import com.huelpocket.glassui.GlassThemeMode
import com.huelpocket.glassui.GlassTone

/**
 * 全应用主题。
 *
 * [ThemePreset.GLASS] 是默认的「灰玻璃」黑白主题：亮色白底、暗色黑底，
 * 强调色只保留一个中性色；[ThemePreset.WARM] 是米色底、陶土色强调的「暖米」，
 * 玻璃材质同步换成暖色；其余彩色预设仅作为「外观」里的可选项。
 *
 * 深浅色由 [darkMode] 决定（跟随系统 / 强制浅 / 强制深）。
 * [serifTitles] 打开时，8 个标题级字体角色改用思源宋体 SemiBold，字号与行高不动。
 *
 * @param darkMode 深浅色模式。
 * @param preset 配色预设。
 * @param serifTitles 标题是否使用衬线字体，默认关。
 */
@Composable
fun HUELPocketTheme(
    darkMode: DarkMode = DarkMode.SYSTEM,
    preset: ThemePreset = ThemePreset.GLASS,
    serifTitles: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (darkMode) {
        DarkMode.SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }
    val colorScheme = rememberAppColorScheme(preset = preset, dark = dark)

    MaterialTheme(
        colorScheme = colorScheme,
        typography = remember(serifTitles) { if (serifTitles) serifTitleTypography() else Typography() },
        content = {
            GlassTheme(
                themeMode = when (darkMode) {
                    DarkMode.SYSTEM -> GlassThemeMode.System
                    DarkMode.LIGHT -> GlassThemeMode.Light
                    DarkMode.DARK -> GlassThemeMode.Dark
                },
                tone = if (preset == ThemePreset.WARM) GlassTone.Warm else GlassTone.Neutral,
                accentColor = if (preset == ThemePreset.GLASS) {
                    if (dark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)
                } else {
                    Color.Unspecified
                },
            ) {
                content()
            }
        },
    )
}

/**
 * 按预设算出配色。
 *
 * 单独抽出来是给「外观」页做实时预览用的 —— 预览某套配色时，当前主题还不是它。
 */
@Composable
fun rememberAppColorScheme(
    preset: ThemePreset,
    dark: Boolean,
    variant: SchemeVariant = SchemeVariant.TONAL_SPOT,
): ColorScheme {
    val context = LocalContext.current
    return remember(preset, dark, variant) {
        when (preset) {
            ThemePreset.GLASS -> neutralGlassColorScheme(dark)
            ThemePreset.WARM -> warmColorScheme(dark)
            ThemePreset.DYNAMIC ->
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            else -> {
                val seed = preset.seedArgb
                    ?: if (dark) 0xFFEAEAEA.toInt() else 0xFF1A1A1A.toInt()
                MaterialYouScheme.fromSeed(seedArgb = seed, dark = dark, variant = variant)
            }
        }
    }
}

/** 灰玻璃默认主题：无色相，只用黑 / 白 / 灰。 */
private fun neutralGlassColorScheme(dark: Boolean): ColorScheme {
    val primary = if (dark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)
    val onPrimary = if (dark) Color(0xFF101013) else Color(0xFFFFFFFF)
    val container = if (dark) Color(0xFF1C1C21) else Color(0xFFF2F3F5)
    val onContainer = if (dark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)
    val background = if (dark) Color(0xFF000000) else Color(0xFFFFFFFF)
    val onBackground = if (dark) Color(0xFFF5F6FA) else Color(0xFF0D0F14)
    val surfaceVariant = if (dark) Color(0xFF15151C) else Color(0xFFF2F3F5)
    val onSurfaceVariant = if (dark) Color(0xFFBCC0CC) else Color(0xFF3A3D47)
    val outline = if (dark) Color(0xFF8C909E) else Color(0xFF646875)
    val outlineVariant = if (dark) Color(0xFF2A2A31) else Color(0xFFE2E3E7)
    val containerLow = if (dark) Color(0xFF0F0F14) else Color(0xFFFBFCFD)
    val containerMid = if (dark) Color(0xFF15151C) else Color(0xFFF7F8FA)
    val containerHigh = if (dark) Color(0xFF1C1C21) else Color(0xFFF1F2F4)

    return if (dark) {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = Color(0xFFBCC0CC),
            onSecondary = Color(0xFF101013),
            secondaryContainer = container,
            onSecondaryContainer = onContainer,
            tertiary = Color(0xFF8C909E),
            onTertiary = Color(0xFF101013),
            tertiaryContainer = container,
            onTertiaryContainer = onContainer,
            background = background,
            onBackground = onBackground,
            surface = background,
            onSurface = onBackground,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            outline = outline,
            outlineVariant = outlineVariant,
            surfaceContainerLowest = Color(0xFF0A0A0F),
            surfaceContainerLow = containerLow,
            surfaceContainer = containerMid,
            surfaceContainerHigh = containerHigh,
            surfaceContainerHighest = Color(0xFF24242B),
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = Color(0xFF3A3D47),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = container,
            onSecondaryContainer = onContainer,
            tertiary = Color(0xFF646875),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = container,
            onTertiaryContainer = onContainer,
            background = background,
            onBackground = onBackground,
            surface = background,
            onSurface = onBackground,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            outline = outline,
            outlineVariant = outlineVariant,
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = containerLow,
            surfaceContainer = containerMid,
            surfaceContainerHigh = containerHigh,
            surfaceContainerHighest = Color(0xFFEAECEF),
        )
    }
}

/** 暖米配色：米色底、陶土色强调。浅色强调色用 #A9583E，保证白字达到 WCAG AA。 */
internal fun warmColorScheme(dark: Boolean): ColorScheme = if (dark) {
    darkColorScheme(
        primary = Color(0xFFCC785C),
        onPrimary = Color(0xFF181715),
        primaryContainer = Color(0xFF4A2A1E),
        onPrimaryContainer = Color(0xFFF3DED4),
        secondary = Color(0xFFC9C5BC),
        onSecondary = Color(0xFF181715),
        secondaryContainer = Color(0xFF252320),
        onSecondaryContainer = Color(0xFFFAF9F5),
        tertiary = Color(0xFFA09D96),
        onTertiary = Color(0xFF181715),
        tertiaryContainer = Color(0xFF252320),
        onTertiaryContainer = Color(0xFFFAF9F5),
        background = Color(0xFF181715),
        onBackground = Color(0xFFFAF9F5),
        surface = Color(0xFF181715),
        onSurface = Color(0xFFFAF9F5),
        surfaceVariant = Color(0xFF1F1E1B),
        onSurfaceVariant = Color(0xFFC9C5BC),
        outline = Color(0xFF8E8B82),
        outlineVariant = Color(0xFF34322E),
        surfaceContainerLowest = Color(0xFF121110),
        surfaceContainerLow = Color(0xFF1C1B18),
        surfaceContainer = Color(0xFF1F1E1B),
        surfaceContainerHigh = Color(0xFF252320),
        surfaceContainerHighest = Color(0xFF2E2C28),
        error = Color(0xFFE5675A),
    )
} else {
    lightColorScheme(
        primary = Color(0xFFA9583E),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFF3DED4),
        onPrimaryContainer = Color(0xFF4A2416),
        secondary = Color(0xFF6C6A64),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFEFE9DE),
        onSecondaryContainer = Color(0xFF252523),
        tertiary = Color(0xFF8E8B82),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE8E0D2),
        onTertiaryContainer = Color(0xFF252523),
        background = Color(0xFFFAF9F5),
        onBackground = Color(0xFF141413),
        surface = Color(0xFFFAF9F5),
        onSurface = Color(0xFF141413),
        surfaceVariant = Color(0xFFF5F0E8),
        onSurfaceVariant = Color(0xFF3D3D3A),
        outline = Color(0xFF6C6A64),
        outlineVariant = Color(0xFFE6DFD8),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF7F4EE),
        surfaceContainer = Color(0xFFF5F0E8),
        surfaceContainerHigh = Color(0xFFEFE9DE),
        surfaceContainerHighest = Color(0xFFE8E0D2),
        error = Color(0xFFC64545),
    )
}

private val NotoSerifSc = FontFamily(Font(R.font.noto_serif_sc_semibold, FontWeight.SemiBold))

/**
 * 衬线标题字体：只换 8 个标题级角色的字体与字重，字号、行高、字间距保持 M3 默认。
 * 正文、说明、标签与 titleSmall 不动。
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
