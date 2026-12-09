package com.huelpocket.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.huelpocket.app.data.prefs.ColorPalette
import com.huelpocket.app.data.prefs.DarkMode
import com.huelpocket.app.data.prefs.ThemeStyle
import com.huelpocket.app.ui.nav.DockSurfaceStyle
import com.huelpocket.app.ui.nav.LocalDockSurfaceStyle
import com.huelpocket.glassui.GlassTheme
import com.huelpocket.glassui.GlassThemeMode

/** 当前全局界面风格，驱动全应用卡片（GlassCard）、悬浮 Dock 与迷你条等组件的质感呈现。 */
val LocalThemeStyle = staticCompositionLocalOf { ThemeStyle.LIQUID_GLASS }

/**
 * 柔雾氛围壁纸层的运行时规格（开关 + 浓淡）。
 *
 * 做成 [Immutable] 的 data class：`AppNav` 的背景绘制与设置页的滑杆共享同一份快照，
 * 浓淡变化时整条子树一起重组，不会出现"设置页动了但背景不动"。
 */
@Immutable
data class AmbientWallpaperSpec(
    val enabled: Boolean = true,
    val intensity: Float = 0.65f,
)

/** 向子树注入当前的氛围壁纸规格（默认开启 65%）。 */
val LocalAmbientWallpaper = staticCompositionLocalOf { AmbientWallpaperSpec() }

/** 将界面风格映射到悬浮 Dock 渲染样式（保留扩展位以便后续接入新风格）。 */
fun ThemeStyle.toDockSurfaceStyle(): DockSurfaceStyle = when (this) {
    ThemeStyle.LIQUID_GLASS -> DockSurfaceStyle.LiquidGlass
}

/**
 * 全应用主题（界面风格 × 调色盘 × 深浅色 三维解耦）。
 *
 * - [style]：界面质感抽象（当前统一为 [ThemeStyle.LIQUID_GLASS] 液态玻璃，预留后续扩展位）；
 * - [palette]：配色盘 / 取色来源（默认 [ColorPalette.NEUTRAL] 中性灰，支持 [ColorPalette.DYNAMIC] 跟随壁纸、大厂特色色与经典色系）；
 * - [darkMode]：深浅色策略（跟随系统 / 始终浅色 / 始终深色）；
 * - [ambientWallpaper] / [ambientWallpaperIntensity]：柔雾氛围壁纸层的开关与浓淡（颜色仍全部取色于当前配色）。
 */
@Composable
fun HUELPocketTheme(
    darkMode: DarkMode = DarkMode.SYSTEM,
    style: ThemeStyle = ThemeStyle.LIQUID_GLASS,
    palette: ColorPalette = ColorPalette.NEUTRAL,
    serifHeadlines: Boolean = false,
    ambientWallpaper: Boolean = true,
    ambientWallpaperIntensity: Float = 0.65f,
    content: @Composable () -> Unit,
) {
    val dark = when (darkMode) {
        DarkMode.SYSTEM -> isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }
    val colorScheme = rememberAppColorScheme(palette = palette, dark = dark)
    val typography = remember(serifHeadlines) { appTypography(serifHeadlines) }
    val glassTypography = remember(serifHeadlines) { appGlassTypography(serifHeadlines) }
    val dockStyle = remember(style) { style.toDockSurfaceStyle() }

    // 系统栏图标颜色跟着主题走：否则浅色主题下状态栏仍是白字（背景是白底 → 看不见），
    // 深色主题下又变成黑字。这里只改「图标明暗」，不改系统栏背景。
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        content = {
            // 兜底：全项目大量 Text() 依赖 LocalTextStyle 继承 HarmonyOS Sans 字体；
            // 同时向子树注入 LocalThemeStyle 与 LocalDockSurfaceStyle，实现全 App 卡片与 Dock 统一切换。
            CompositionLocalProvider(
                LocalTextStyle provides typography.bodyLarge,
                LocalThemeStyle provides style,
                LocalDockSurfaceStyle provides dockStyle,
                LocalAmbientWallpaper provides AmbientWallpaperSpec(
                    enabled = ambientWallpaper,
                    intensity = ambientWallpaperIntensity.coerceIn(0.25f, 1f),
                ),
            ) {
                GlassTheme(
                    themeMode = when (darkMode) {
                        DarkMode.SYSTEM -> GlassThemeMode.System
                        DarkMode.LIGHT -> GlassThemeMode.Light
                        DarkMode.DARK -> GlassThemeMode.Dark
                    },
                    accentColor = colorScheme.primary,
                    typography = glassTypography,
                ) {
                    content()
                }
            }
        },
    )
}

/**
 * 从（可能被包了多层 [ContextWrapper] 的）Context 里找到宿主 Activity。
 * Compose 的 LocalContext 在部分场景下是 ContextThemeWrapper，直接 as Activity 会崩。
 */
private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * 按调色盘 + 深浅色算出整套 M3 [ColorScheme]（供 App 主题与外观页实时预览共用）。
 */
@Composable
fun rememberAppColorScheme(
    palette: ColorPalette,
    dark: Boolean,
    variant: SchemeVariant = SchemeVariant.TONAL_SPOT,
): ColorScheme {
    val context = LocalContext.current
    return remember(palette, dark, variant) {
        resolveAppColorScheme(context = context, palette = palette, dark = dark, variant = variant)
    }
}

/**
 * App 与桌面小组件共用的配色解析入口（保证 App 内部与桌面小组件 100% 同源）。
 */
internal fun resolveAppColorScheme(
    context: Context,
    palette: ColorPalette,
    dark: Boolean,
    variant: SchemeVariant = SchemeVariant.TONAL_SPOT,
): ColorScheme = when (palette) {
    ColorPalette.DYNAMIC ->
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    else -> paletteColorScheme(palette = palette, dark = dark, variant = variant)
}

/**
 * 纯函数构建静态调色盘的 [ColorScheme]（无 Android Context 依赖，便于 JVM 单元测试覆盖）。
 *
 * 7 套精选定制调色盘（[ColorPalette.NORD_BLUE]、[ColorPalette.LINEAR_INDIGO]、[ColorPalette.CLAUDE_CLAY]、
 * [ColorPalette.BURGUNDY_RED]、[ColorPalette.LAMBORGHINI_GOLD]、[ColorPalette.MOCHA_BROWN]、
 * [ColorPalette.ROSE_PINE]）显式定义浅/深色阶梯并确保 WCAG 对比度；
 * 3 套经典色系（[ColorPalette.PURPLE]、[ColorPalette.GREEN]、[ColorPalette.TEAL]）
 * 沿用 [MaterialYouScheme.fromSeed] 生成通透的 M3 浅/深配色。
 */
internal fun paletteColorScheme(
    palette: ColorPalette,
    dark: Boolean,
    variant: SchemeVariant = SchemeVariant.TONAL_SPOT,
): ColorScheme = when (palette) {
    ColorPalette.NEUTRAL, ColorPalette.DYNAMIC -> neutralGlassColorScheme(dark)
    ColorPalette.NORD_BLUE -> nordBlueColorScheme(dark, variant)
    ColorPalette.LINEAR_INDIGO -> linearIndigoColorScheme(dark, variant)
    ColorPalette.CLAUDE_CLAY -> claudeClayColorScheme(dark, variant)
    ColorPalette.BURGUNDY_RED -> burgundyRedColorScheme(dark, variant)
    ColorPalette.LAMBORGHINI_GOLD -> lamborghiniGoldColorScheme(dark, variant)
    ColorPalette.MOCHA_BROWN -> mochaBrownColorScheme(dark, variant)
    ColorPalette.ROSE_PINE -> rosePineColorScheme(dark, variant)
    ColorPalette.SAGE_GREEN -> sageGreenColorScheme(dark, variant)
    ColorPalette.PURPLE, ColorPalette.GREEN, ColorPalette.TEAL -> {
        val seed = palette.seedArgb ?: return neutralGlassColorScheme(dark)
        MaterialYouScheme.fromSeed(seedArgb = seed, dark = dark, variant = variant)
    }
}

/** 灰玻璃默认主题：无色相，只用黑 / 白 / 灰（App 与桌面小组件共用同一份定义）。 */
internal fun neutralGlassColorScheme(dark: Boolean): ColorScheme {
    val primary = if (dark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)
    val onPrimary = if (dark) Color(0xFF101013) else Color(0xFFFFFFFF)
    val container = if (dark) Color(0xFF1C1C21) else Color(0xFFF2F3F5)
    val onContainer = if (dark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)
    val background = if (dark) Color(0xFF0B0B0F) else Color(0xFFFFFFFF)
    val onBackground = if (dark) Color(0xFFE7E8ED) else Color(0xFF0D0F14)
    val surfaceVariant = if (dark) Color(0xFF15151C) else Color(0xFFF2F3F5)
    val onSurfaceVariant = if (dark) Color(0xFFA6AAB6) else Color(0xFF3A3D47)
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

/**
 * 北欧霜蓝（参考 Nord Theme）：
 * - 浅色：极浅霜白底 `#F4F6F9` + 纯白/Snow Storm 微蓝灰卡片 + 沉稳冰川蓝 `#4C6B94`（辅色 `#5E81AC` / `#81A1C1`）；
 * - 深色：极夜蓝黑底 `#1B2028` + `#242933` / `#2E3440` Polar Night 阶梯 + 冰霜亮蓝 `#88C0D0`。
 */
private fun nordBlueColorScheme(dark: Boolean, variant: SchemeVariant): ColorScheme {
    val base = MaterialYouScheme.fromSeed(ColorPalette.NORD_BLUE.seedArgb!!, dark, variant)
    return if (dark) {
        base.copy(
            primary = Color(0xFF88C0D0),
            onPrimary = Color(0xFF0F2630),
            primaryContainer = Color(0xFF254150),
            onPrimaryContainer = Color(0xFFD6EFF7),
            secondary = Color(0xFF81A1C1),
            onSecondary = Color(0xFF152436),
            secondaryContainer = Color(0xFF2C394A),
            onSecondaryContainer = Color(0xFFDCE7F2),
            tertiary = Color(0xFF8FBCBB),
            background = Color(0xFF1B2028),
            onBackground = Color(0xFFECEFF4),
            surface = Color(0xFF1B2028),
            onSurface = Color(0xFFECEFF4),
            surfaceVariant = Color(0xFF242933),
            onSurfaceVariant = Color(0xFFA5B1C2),
            outline = Color(0xFF748096),
            outlineVariant = Color(0xFF3B4252),
            surfaceContainerLowest = Color(0xFF151920),
            surfaceContainerLow = Color(0xFF202630),
            surfaceContainer = Color(0xFF242933),
            surfaceContainerHigh = Color(0xFF2E3440),
            surfaceContainerHighest = Color(0xFF3B4252),
        )
    } else {
        base.copy(
            primary = Color(0xFF4C6B94),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFDCE6F2),
            onPrimaryContainer = Color(0xFF1C314E),
            secondary = Color(0xFF5E81AC),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFE3EBF3),
            onSecondaryContainer = Color(0xFF233852),
            tertiary = Color(0xFF81A1C1),
            background = Color(0xFFF4F6F9),
            onBackground = Color(0xFF2E3440),
            surface = Color(0xFFF4F6F9),
            onSurface = Color(0xFF2E3440),
            surfaceVariant = Color(0xFFECEFF4),
            onSurfaceVariant = Color(0xFF4C566A),
            outline = Color(0xFF7B88A1),
            outlineVariant = Color(0xFFD8DEE9),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF8FAFC),
            surfaceContainer = Color(0xFFECEFF4),
            surfaceContainerHigh = Color(0xFFE5E9F0),
            surfaceContainerHighest = Color(0xFFD8DEE9),
        )
    }
}

/** Linear 暗夜靛紫：深邃黑紫底 + 电光靛紫主色，浅色保持冷净淡靛灰。 */
private fun linearIndigoColorScheme(dark: Boolean, variant: SchemeVariant): ColorScheme {
    val base = MaterialYouScheme.fromSeed(ColorPalette.LINEAR_INDIGO.seedArgb!!, dark, variant)
    return if (dark) {
        base.copy(
            primary = Color(0xFF8390FF),
            onPrimary = Color(0xFF101540),
            primaryContainer = Color(0xFF232854),
            onPrimaryContainer = Color(0xFFE0E3FF),
            secondary = Color(0xFFA99BFF),
            onSecondary = Color(0xFF1D1346),
            secondaryContainer = Color(0xFF25213F),
            onSecondaryContainer = Color(0xFFE6E0FF),
            tertiary = Color(0xFF69B5FF),
            background = Color(0xFF0B0C12),
            onBackground = Color(0xFFECEEF8),
            surface = Color(0xFF0B0C12),
            onSurface = Color(0xFFECEEF8),
            surfaceVariant = Color(0xFF161824),
            onSurfaceVariant = Color(0xFF999EB8),
            outline = Color(0xFF6E738E),
            outlineVariant = Color(0xFF292D42),
            surfaceContainerLowest = Color(0xFF08090E),
            surfaceContainerLow = Color(0xFF11131D),
            surfaceContainer = Color(0xFF171926),
            surfaceContainerHigh = Color(0xFF1E2132),
            surfaceContainerHighest = Color(0xFF262A3E),
        )
    } else {
        base.copy(
            primary = Color(0xFF5E6AD2),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE7E9FF),
            onPrimaryContainer = Color(0xFF1E2468),
            secondary = Color(0xFF7562D8),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFEEEBFC),
            onSecondaryContainer = Color(0xFF281B63),
            tertiary = Color(0xFF3E82D6),
            background = Color(0xFFF7F8FC),
            onBackground = Color(0xFF12131C),
            surface = Color(0xFFF7F8FC),
            onSurface = Color(0xFF12131C),
            surfaceVariant = Color(0xFFECEEF7),
            onSurfaceVariant = Color(0xFF51566E),
            outline = Color(0xFF7D829C),
            outlineVariant = Color(0xFFD6DAE9),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF9FAFD),
            surfaceContainer = Color(0xFFECEEF7),
            surfaceContainerHigh = Color(0xFFE4E7F3),
            surfaceContainerHighest = Color(0xFFDADEEB),
        )
    }
}

/**
 * Claude 陶土橙（按 `getdesign.md/claude/design-md` 精校）：
 * - 浅色：原版暖纸阶梯 `#FAF9F5` → `#F5F0E8` → `#EFE9DE` → `#E8E0D2`，边框 `#E6DFD8`，主字 `#141413`，
 *   主色采用原版按压色 `#A9583E` 确保白字与浅底对比度均 ≥ 4.8:1，原版 `#CC785C` 保留为 `secondary`；
 * - 深色：原版暖炭阶梯 `#181715` → `#1F1E1B` → `#252320`，主字 `#FAF9F5`，副字 `#A09D96`，主色 `#E08667`。
 */
private fun claudeClayColorScheme(dark: Boolean, variant: SchemeVariant): ColorScheme {
    val base = MaterialYouScheme.fromSeed(ColorPalette.CLAUDE_CLAY.seedArgb!!, dark, variant)
    return if (dark) {
        base.copy(
            primary = Color(0xFFE08667),
            onPrimary = Color(0xFF2D1107),
            primaryContainer = Color(0xFF4A281C),
            onPrimaryContainer = Color(0xFFFADBD0),
            secondary = Color(0xFFCC785C),
            onSecondary = Color(0xFF2A140C),
            secondaryContainer = Color(0xFF342B26),
            onSecondaryContainer = Color(0xFFEFE3DB),
            tertiary = Color(0xFF5DB8A6),
            background = Color(0xFF181715),
            onBackground = Color(0xFFFAF9F5),
            surface = Color(0xFF181715),
            onSurface = Color(0xFFFAF9F5),
            surfaceVariant = Color(0xFF252320),
            onSurfaceVariant = Color(0xFFA09D96),
            outline = Color(0xFF75726B),
            outlineVariant = Color(0xFF36332E),
            surfaceContainerLowest = Color(0xFF12110F),
            surfaceContainerLow = Color(0xFF1F1E1B),
            surfaceContainer = Color(0xFF252320),
            surfaceContainerHigh = Color(0xFF2E2B27),
            surfaceContainerHighest = Color(0xFF38342F),
        )
    } else {
        base.copy(
            primary = Color(0xFFA9583E),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFF4DFD5),
            onPrimaryContainer = Color(0xFF4A1C0E),
            secondary = Color(0xFFCC785C),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFF0E6DC),
            onSecondaryContainer = Color(0xFF3D251C),
            tertiary = Color(0xFF5DB8A6),
            background = Color(0xFFFAF9F5),
            onBackground = Color(0xFF141413),
            surface = Color(0xFFFAF9F5),
            onSurface = Color(0xFF141413),
            surfaceVariant = Color(0xFFEFE9DE),
            onSurfaceVariant = Color(0xFF6C6A64),
            outline = Color(0xFF8E8B82),
            outlineVariant = Color(0xFFE6DFD8),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF5F0E8),
            surfaceContainer = Color(0xFFEFE9DE),
            surfaceContainerHigh = Color(0xFFE8E0D2),
            surfaceContainerHighest = Color(0xFFDFD5C4),
        )
    }
}

/**
 * 勃艮第酒红（低饱和沉稳复古酒红）：
 * - 浅色：温润浅暖白底 `#FAF7F7` + 醇厚勃艮第酒红主色 `#7A1F33` + 淡酒红容器 `#F2E1E5`；
 * - 深色：深酒炭黑底 `#181315` + `#241C1F` 卡片 + 柔和复古玫瑰红 `#D67B8E`。
 */
private fun burgundyRedColorScheme(dark: Boolean, variant: SchemeVariant): ColorScheme {
    val base = MaterialYouScheme.fromSeed(ColorPalette.BURGUNDY_RED.seedArgb!!, dark, variant)
    return if (dark) {
        base.copy(
            primary = Color(0xFFD67B8E),
            onPrimary = Color(0xFF330913),
            primaryContainer = Color(0xFF4D1E2A),
            onPrimaryContainer = Color(0xFFFADBE1),
            secondary = Color(0xFFB8939B),
            onSecondary = Color(0xFF2C181D),
            secondaryContainer = Color(0xFF332529),
            onSecondaryContainer = Color(0xFFEFE0E3),
            tertiary = Color(0xFFC4A899),
            background = Color(0xFF181315),
            onBackground = Color(0xFFF4ECEE),
            surface = Color(0xFF181315),
            onSurface = Color(0xFFF4ECEE),
            surfaceVariant = Color(0xFF241C1F),
            onSurfaceVariant = Color(0xFFB3A2A6),
            outline = Color(0xFF847277),
            outlineVariant = Color(0xFF3A2E32),
            surfaceContainerLowest = Color(0xFF110D0F),
            surfaceContainerLow = Color(0xFF1E181A),
            surfaceContainer = Color(0xFF241C1F),
            surfaceContainerHigh = Color(0xFF2E2428),
            surfaceContainerHighest = Color(0xFF382C31),
        )
    } else {
        base.copy(
            primary = Color(0xFF7A1F33),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFF2E1E5),
            onPrimaryContainer = Color(0xFF450D1A),
            secondary = Color(0xFF9E4A5C),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFF0E4E7),
            onSecondaryContainer = Color(0xFF471D27),
            tertiary = Color(0xFF7A6356),
            background = Color(0xFFFAF7F7),
            onBackground = Color(0xFF23181A),
            surface = Color(0xFFFAF7F7),
            onSurface = Color(0xFF23181A),
            surfaceVariant = Color(0xFFF3EDED),
            onSurfaceVariant = Color(0xFF635155),
            outline = Color(0xFF8D787D),
            outlineVariant = Color(0xFFE0D3D6),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFCF9F9),
            surfaceContainer = Color(0xFFF3EDED),
            surfaceContainerHigh = Color(0xFFECE3E5),
            surfaceContainerHighest = Color(0xFFE3D8DA),
        )
    }
}

/**
 * 流光黑金（参考 `getdesign.md/lamborghini/design-md`）：
 * - 浅色：温润浅灰白底 `#F7F6F2` + 沉稳琥珀棕金主色 `#8A6D1B`（对比度 ≥ 4.5:1）+ 香槟金容器 `#F3E8C8`；
 * - 深色：曜石黑底 `#0D0D0F` + `#18181C` / `#202026` 超跑暗灰阶梯 + 标志流光金 `#D4AF37`。
 */
private fun lamborghiniGoldColorScheme(dark: Boolean, variant: SchemeVariant): ColorScheme {
    val base = MaterialYouScheme.fromSeed(ColorPalette.LAMBORGHINI_GOLD.seedArgb!!, dark, variant)
    return if (dark) {
        base.copy(
            primary = Color(0xFFD4AF37),
            onPrimary = Color(0xFF241B00),
            primaryContainer = Color(0xFF3B3010),
            onPrimaryContainer = Color(0xFFF7E4A6),
            secondary = Color(0xFFB8A574),
            onSecondary = Color(0xFF221B0A),
            secondaryContainer = Color(0xFF28241B),
            onSecondaryContainer = Color(0xFFEAE0C8),
            tertiary = Color(0xFF29ABE2),
            background = Color(0xFF0D0D0F),
            onBackground = Color(0xFFF5F5F5),
            surface = Color(0xFF0D0D0F),
            onSurface = Color(0xFFF5F5F5),
            surfaceVariant = Color(0xFF18181C),
            onSurfaceVariant = Color(0xFFA0A0A8),
            outline = Color(0xFF74747D),
            outlineVariant = Color(0xFF2C2C33),
            surfaceContainerLowest = Color(0xFF000000),
            surfaceContainerLow = Color(0xFF141417),
            surfaceContainer = Color(0xFF18181C),
            surfaceContainerHigh = Color(0xFF202026),
            surfaceContainerHighest = Color(0xFF2B2B32),
        )
    } else {
        base.copy(
            primary = Color(0xFF8A6D1B),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFF3E8C8),
            onPrimaryContainer = Color(0xFF362800),
            secondary = Color(0xFFC9A227),
            onSecondary = Color(0xFF261C00),
            secondaryContainer = Color(0xFFEFE8D4),
            onSecondaryContainer = Color(0xFF3A2E0E),
            tertiary = Color(0xFF29ABE2),
            background = Color(0xFFF7F6F2),
            onBackground = Color(0xFF18181A),
            surface = Color(0xFFF7F6F2),
            onSurface = Color(0xFF18181A),
            surfaceVariant = Color(0xFFEFECE3),
            onSurfaceVariant = Color(0xFF5C584F),
            outline = Color(0xFF878275),
            outlineVariant = Color(0xFFDDD8CB),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFBFBF8),
            surfaceContainer = Color(0xFFEFECE3),
            surfaceContainerHigh = Color(0xFFE7E3D7),
            surfaceContainerHighest = Color(0xFFDDD8CA),
        )
    }
}

/**
 * 拿铁棕：
 * - 浅色：燕麦奶白底 `#F7F4F0` + 醇厚摩卡棕主色 `#6D4C41` + 浅拿铁容器 `#EFE6DD`；
 * - 深色：深焙咖啡黑底 `#191513` + `#241E1B` 卡片 + 温润焦糖拿铁主色 `#C7A28B`。
 */
private fun mochaBrownColorScheme(dark: Boolean, variant: SchemeVariant): ColorScheme {
    val base = MaterialYouScheme.fromSeed(ColorPalette.MOCHA_BROWN.seedArgb!!, dark, variant)
    return if (dark) {
        base.copy(
            primary = Color(0xFFC7A28B),
            onPrimary = Color(0xFF2A1910),
            primaryContainer = Color(0xFF423026),
            onPrimaryContainer = Color(0xFFF5E5DA),
            secondary = Color(0xFFB29A8B),
            onSecondary = Color(0xFF251B15),
            secondaryContainer = Color(0xFF312822),
            onSecondaryContainer = Color(0xFFEDE1D8),
            tertiary = Color(0xFF8FB09C),
            background = Color(0xFF191513),
            onBackground = Color(0xFFF2ECE7),
            surface = Color(0xFF191513),
            onSurface = Color(0xFFF2ECE7),
            surfaceVariant = Color(0xFF241E1B),
            onSurfaceVariant = Color(0xFFB0A39A),
            outline = Color(0xFF81746C),
            outlineVariant = Color(0xFF39312C),
            surfaceContainerLowest = Color(0xFF120F0D),
            surfaceContainerLow = Color(0xFF1F1A17),
            surfaceContainer = Color(0xFF241E1B),
            surfaceContainerHigh = Color(0xFF2E2723),
            surfaceContainerHighest = Color(0xFF39302B),
        )
    } else {
        base.copy(
            primary = Color(0xFF6D4C41),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFEFE6DD),
            onPrimaryContainer = Color(0xFF321E17),
            secondary = Color(0xFFA18072),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFECE3DA),
            onSecondaryContainer = Color(0xFF3B2922),
            tertiary = Color(0xFF5F7A6A),
            background = Color(0xFFF7F4F0),
            onBackground = Color(0xFF221B18),
            surface = Color(0xFFF7F4F0),
            onSurface = Color(0xFF221B18),
            surfaceVariant = Color(0xFFEFEAE3),
            onSurfaceVariant = Color(0xFF61534B),
            outline = Color(0xFF8B7B72),
            outlineVariant = Color(0xFFDDD3C8),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFBF9F6),
            surfaceContainer = Color(0xFFEFEAE3),
            surfaceContainerHigh = Color(0xFFE8E1D8),
            surfaceContainerHighest = Color(0xFFDFD6CA),
        )
    }
}

/**
 * 烟灰粉（参考 Rosé Pine Dawn / Main 莫兰迪干枯玫瑰粉灰）：
 * - 浅色（Dawn）：温润微灰米白底 `#FAF4ED` + `#FFFDFB` 卡片 + 克制干枯玫瑰主色 `#9E4B63`（辅色 `#B4637A`）；
 * - 深色（Main）：柔和暗紫灰底 `#191724` + `#211F2E` 卡片 + 柔和烟灰粉 `#EBBCBA` 主色（配 `#191724` 深字）。
 */
private fun rosePineColorScheme(dark: Boolean, variant: SchemeVariant): ColorScheme {
    val base = MaterialYouScheme.fromSeed(ColorPalette.ROSE_PINE.seedArgb!!, dark, variant)
    return if (dark) {
        base.copy(
            primary = Color(0xFFEBBCBA),
            onPrimary = Color(0xFF191724),
            primaryContainer = Color(0xFF45313E),
            onPrimaryContainer = Color(0xFFF8DFDE),
            secondary = Color(0xFFC4A7E7),
            onSecondary = Color(0xFF1E1730),
            secondaryContainer = Color(0xFF2F2845),
            onSecondaryContainer = Color(0xFFEAE1F8),
            tertiary = Color(0xFF9CCFD8),
            background = Color(0xFF191724),
            onBackground = Color(0xFFE0DEF4),
            surface = Color(0xFF191724),
            onSurface = Color(0xFFE0DEF4),
            surfaceVariant = Color(0xFF211F2E),
            onSurfaceVariant = Color(0xFF908CAA),
            outline = Color(0xFF6E6A86),
            outlineVariant = Color(0xFF34304B),
            surfaceContainerLowest = Color(0xFF13111C),
            surfaceContainerLow = Color(0xFF1F1D2E),
            surfaceContainer = Color(0xFF211F2E),
            surfaceContainerHigh = Color(0xFF26233A),
            surfaceContainerHighest = Color(0xFF312E48),
        )
    } else {
        base.copy(
            primary = Color(0xFF9E4B63),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFF5E2E7),
            onPrimaryContainer = Color(0xFF4A1928),
            secondary = Color(0xFFB4637A),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFEFE4E6),
            onSecondaryContainer = Color(0xFF45202B),
            tertiary = Color(0xFF56949F),
            background = Color(0xFFFAF4ED),
            onBackground = Color(0xFF36324E),
            surface = Color(0xFFFAF4ED),
            onSurface = Color(0xFF36324E),
            surfaceVariant = Color(0xFFF2E9E1),
            onSurfaceVariant = Color(0xFF6E6887),
            outline = Color(0xFF9893A5),
            outlineVariant = Color(0xFFDFDAD9),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFFFDFB),
            surfaceContainer = Color(0xFFF2E9E1),
            surfaceContainerHigh = Color(0xFFEAE0D7),
            surfaceContainerHighest = Color(0xFFDFD4CA),
        )
    }
}

/**
 * 青苔鼠尾草（SAGE_GREEN，~88° 低饱和暖黄绿调）：
 * 填补流光黑金 (~44°) 与松柏绿 (~123°) 之间的色相空档，平衡转盘暖/冷色分布。
 */
private fun sageGreenColorScheme(dark: Boolean, variant: SchemeVariant): ColorScheme {
    val base = MaterialYouScheme.fromSeed(ColorPalette.SAGE_GREEN.seedArgb!!, dark, variant)
    return if (dark) {
        base.copy(
            primary = Color(0xFFA9C58B),
            onPrimary = Color(0xFF19260B),
            primaryContainer = Color(0xFF2D3D1E),
            onPrimaryContainer = Color(0xFFDCEFC7),
            secondary = Color(0xFFB5C79F),
            onSecondary = Color(0xFF1E2912),
            secondaryContainer = Color(0xFF27341B),
            onSecondaryContainer = Color(0xFFE1EED2),
            tertiary = Color(0xFF9AC7BC),
            background = Color(0xFF141812),
            onBackground = Color(0xFFEAEFE5),
            surface = Color(0xFF141812),
            onSurface = Color(0xFFEAEFE5),
            surfaceVariant = Color(0xFF1F251C),
            onSurfaceVariant = Color(0xFFA2AE99),
            outline = Color(0xFF6C7864),
            outlineVariant = Color(0xFF333C2E),
            surfaceContainerLowest = Color(0xFF0E120C),
            surfaceContainerLow = Color(0xFF1A1F17),
            surfaceContainer = Color(0xFF1F251C),
            surfaceContainerHigh = Color(0xFF272E23),
            surfaceContainerHighest = Color(0xFF31392C),
        )
    } else {
        base.copy(
            primary = Color(0xFF566B3B),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE3ECD8),
            onPrimaryContainer = Color(0xFF1C290D),
            secondary = Color(0xFF6B7F4E),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFEAF0E2),
            onSecondaryContainer = Color(0xFF233015),
            tertiary = Color(0xFF4F7A6E),
            background = Color(0xFFF6F8F3),
            onBackground = Color(0xFF1B2117),
            surface = Color(0xFFF6F8F3),
            onSurface = Color(0xFF1B2117),
            surfaceVariant = Color(0xFFEBF0E5),
            onSurfaceVariant = Color(0xFF56624D),
            outline = Color(0xFF839177),
            outlineVariant = Color(0xFFD3DCC9),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFAFBF8),
            surfaceContainer = Color(0xFFEBF0E5),
            surfaceContainerHigh = Color(0xFFE2E8DA),
            surfaceContainerHighest = Color(0xFFD7DFCE),
        )
    }
}
