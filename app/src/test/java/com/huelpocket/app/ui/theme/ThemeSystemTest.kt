package com.huelpocket.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import com.huelpocket.app.data.prefs.ColorPalette
import com.huelpocket.app.data.prefs.ThemeStyle
import com.huelpocket.app.data.prefs.migrateLegacyThemePreset
import com.huelpocket.app.data.prefs.resolveThemeSelection
import com.huelpocket.app.ui.nav.DockSurfaceStyle
import com.huelpocket.app.ui.settings.colorHueDegrees
import com.huelpocket.app.ui.settings.formatPaletteBadge
import com.huelpocket.app.ui.settings.formatPaletteHue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class ThemeSystemTest {

    private fun contrastRatio(a: Color, b: Color): Float {
        val l1 = max(a.luminance(), b.luminance())
        val l2 = min(a.luminance(), b.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    @Test
    fun `migrateLegacyThemePreset covers all 9 legacy presets plus null and invalid values`() {
        val cases = listOf(
            null to (ThemeStyle.LIQUID_GLASS to ColorPalette.NEUTRAL),
            "" to (ThemeStyle.LIQUID_GLASS to ColorPalette.NEUTRAL),
            "GLASS" to (ThemeStyle.LIQUID_GLASS to ColorPalette.NEUTRAL),
            "DYNAMIC" to (ThemeStyle.LIQUID_GLASS to ColorPalette.DYNAMIC),
            "BLUE" to (ThemeStyle.LIQUID_GLASS to ColorPalette.NORD_BLUE),
            "GRAPHITE" to (ThemeStyle.LIQUID_GLASS to ColorPalette.NORD_BLUE),
            "PURPLE" to (ThemeStyle.LIQUID_GLASS to ColorPalette.PURPLE),
            "GREEN" to (ThemeStyle.LIQUID_GLASS to ColorPalette.GREEN),
            "TEAL" to (ThemeStyle.LIQUID_GLASS to ColorPalette.TEAL),
            "PINK" to (ThemeStyle.LIQUID_GLASS to ColorPalette.ROSE_PINE),
            "AMBER" to (ThemeStyle.LIQUID_GLASS to ColorPalette.CLAUDE_CLAY),
            "UNKNOWN_V99" to (ThemeStyle.LIQUID_GLASS to ColorPalette.NEUTRAL),
        )
        cases.forEach { (legacy, expected) ->
            assertEquals("旧预设 $legacy 迁移映射不符", expected, migrateLegacyThemePreset(legacy))
        }
    }

    @Test
    fun `resolveThemeSelection handles removed styles and all transition palette aliases safely`() {
        val aliasCases = listOf(
            Triple("MINIMAL_FLAT", "BLUE", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.NORD_BLUE),
            Triple("LIQUID_GLASS", "APPLE_BLUE", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.NORD_BLUE),
            Triple("LIQUID_GLASS", "GRAPHITE", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.NORD_BLUE),
            Triple("LIQUID_GLASS", "RAYCAST_RED", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.BURGUNDY_RED),
            Triple("LIQUID_GLASS", "AMBER", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.CLAUDE_CLAY),
            Triple("LIQUID_GLASS", "MISTRAL_ORANGE", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.CLAUDE_CLAY),
            Triple("LIQUID_GLASS", "NOTION_SAND", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.CLAUDE_CLAY),
            Triple("LIQUID_GLASS", "MIRO_YELLOW", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.LAMBORGHINI_GOLD),
            Triple("LIQUID_GLASS", "AIRBNB_CORAL", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.ROSE_PINE),
            Triple("LIQUID_GLASS", "PINK", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.ROSE_PINE),
            Triple("LIQUID_GLASS", "ROSE", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.ROSE_PINE),
            Triple("LIQUID_GLASS", "EMERALD", null) to (ThemeStyle.LIQUID_GLASS to ColorPalette.GREEN),
            Triple("CORRUPT_STYLE", "CORRUPT_PALETTE", "PURPLE") to (ThemeStyle.LIQUID_GLASS to ColorPalette.PURPLE),
        )
        aliasCases.forEach { (input, expected) ->
            assertEquals(
                "兼容迁移 $input 结果不符",
                expected,
                resolveThemeSelection(input.first, input.second, input.third),
            )
        }
    }

    @Test
    fun `all 13 palettes produce complete light and dark ColorSchemes and wheel exposes 12 curated palettes`() {
        assertEquals("调色盘枚举总数应为 13 套（12 精选色珠 + 独立 DYNAMIC）", 13, ColorPalette.entries.size)
        assertEquals("转盘精选色珠应为 12 颗且互不重复", 12, ColorPalette.CURATED_WHEEL_ORDER.toSet().size)
        assertTrue("跟随壁纸（DYNAMIC）不应占用 12 颗转盘色珠", ColorPalette.DYNAMIC !in ColorPalette.CURATED_WHEEL_ORDER)

        for (palette in ColorPalette.entries) {
            for (dark in listOf(false, true)) {
                val scheme = paletteColorScheme(palette = palette, dark = dark)
                assertEquals("$palette/$dark primary 不应透明", 1f, scheme.primary.alpha, 1e-4f)
                assertEquals("$palette/$dark onPrimary 不应透明", 1f, scheme.onPrimary.alpha, 1e-4f)
                assertEquals("$palette/$dark surface 不应透明", 1f, scheme.surface.alpha, 1e-4f)
                assertEquals("$palette/$dark onSurface 不应透明", 1f, scheme.onSurface.alpha, 1e-4f)
                assertEquals("$palette/$dark primaryContainer 不应透明", 1f, scheme.primaryContainer.alpha, 1e-4f)
                assertEquals("$palette/$dark onPrimaryContainer 不应透明", 1f, scheme.onPrimaryContainer.alpha, 1e-4f)

                val textRatio = contrastRatio(scheme.surface, scheme.onSurface)
                assertTrue(
                    "$palette/$dark 正文与背景 WCAG 对比度不足 ($textRatio)",
                    textRatio >= 7.0f,
                )
                val primaryBtnRatio = contrastRatio(scheme.primary, scheme.onPrimary)
                assertTrue(
                    "$palette/$dark 主色与主色文字 WCAG 对比度不足 ($primaryBtnRatio)",
                    primaryBtnRatio >= 4.5f,
                )
                val containerRatio = contrastRatio(scheme.primaryContainer, scheme.onPrimaryContainer)
                assertTrue(
                    "$palette/$dark 主容器与文字 WCAG 对比度不足 ($containerRatio)",
                    containerRatio >= 4.5f,
                )
                val surfaceDelta = abs(scheme.surface.luminance() - scheme.onSurface.luminance())
                assertTrue(
                    "$palette/$dark 正文与背景亮度差过小 ($surfaceDelta)",
                    surfaceDelta > 0.50f,
                )
                if (dark) {
                    assertTrue(
                        "$palette 深色表面应足够暗 (${scheme.surface.luminance()})",
                        scheme.surface.luminance() < 0.08f,
                    )
                } else {
                    assertTrue(
                        "$palette 浅色表面应足够亮 (${scheme.surface.luminance()})",
                        scheme.surface.luminance() > 0.82f,
                    )
                }
            }
        }
    }

    @Test
    fun `replaced Nord, Burgundy, and Rose Pine palettes plus curated palettes satisfy WCAG AA primary-on-surface contrast`() {
        val checkedPalettes = listOf(
            ColorPalette.NORD_BLUE,
            ColorPalette.CLAUDE_CLAY,
            ColorPalette.BURGUNDY_RED,
            ColorPalette.LAMBORGHINI_GOLD,
            ColorPalette.MOCHA_BROWN,
            ColorPalette.ROSE_PINE,
            ColorPalette.SAGE_GREEN,
        )
        for (palette in checkedPalettes) {
            for (dark in listOf(false, true)) {
                val scheme = paletteColorScheme(palette, dark)
                val primaryOnSurface = contrastRatio(scheme.primary, scheme.surface)
                assertTrue(
                    "$palette/$dark 主色在表面底上的 WCAG 对比度应 >= 4.5:1，实测 $primaryOnSurface",
                    primaryOnSurface >= 4.5f,
                )
            }
        }

        val nordLight = paletteColorScheme(ColorPalette.NORD_BLUE, dark = false)
        val nordDark = paletteColorScheme(ColorPalette.NORD_BLUE, dark = true)
        assertEquals("北欧霜蓝浅色底应为 #F4F6F9", Color(0xFFF4F6F9), nordLight.surface)
        assertEquals("北欧霜蓝浅色主色应为 #4C6B94", Color(0xFF4C6B94), nordLight.primary)
        assertEquals("北欧霜蓝深色底应为 #1B2028", Color(0xFF1B2028), nordDark.surface)
        assertEquals("北欧霜蓝深色主色应为 #88C0D0", Color(0xFF88C0D0), nordDark.primary)

        val burgundyLight = paletteColorScheme(ColorPalette.BURGUNDY_RED, dark = false)
        val burgundyDark = paletteColorScheme(ColorPalette.BURGUNDY_RED, dark = true)
        assertEquals("勃艮第酒红浅色底应为 #FAF7F7", Color(0xFFFAF7F7), burgundyLight.surface)
        assertEquals("勃艮第酒红浅色主色应为 #7A1F33", Color(0xFF7A1F33), burgundyLight.primary)
        assertEquals("勃艮第酒红深色底应为 #181315", Color(0xFF181315), burgundyDark.surface)
        assertEquals("勃艮第酒红深色主色应为 #D67B8E", Color(0xFFD67B8E), burgundyDark.primary)

        val roseLight = paletteColorScheme(ColorPalette.ROSE_PINE, dark = false)
        val roseDark = paletteColorScheme(ColorPalette.ROSE_PINE, dark = true)
        assertEquals("烟灰粉浅色 Dawn 底应为 #FAF4ED", Color(0xFFFAF4ED), roseLight.surface)
        assertEquals("烟灰粉浅色主色应为 #9E4B63", Color(0xFF9E4B63), roseLight.primary)
        assertEquals("烟灰粉深色 Main 底应为 #191724", Color(0xFF191724), roseDark.surface)
        assertEquals("烟灰粉深色主色应为 #EBBCBA", Color(0xFFEBBCBA), roseDark.primary)
        assertEquals("烟灰粉深色主色文字应为 #191724", Color(0xFF191724), roseDark.onPrimary)

        val neutralLight = paletteColorScheme(ColorPalette.NEUTRAL, dark = false)
        assertNotEquals("北欧霜蓝主色应区别于中性灰", neutralLight.primary, nordLight.primary)
        assertNotEquals("勃艮第酒红与烟灰粉主色应明显区分", burgundyLight.primary, roseLight.primary)

        val sageLight = paletteColorScheme(ColorPalette.SAGE_GREEN, dark = false)
        val sageDark = paletteColorScheme(ColorPalette.SAGE_GREEN, dark = true)
        assertEquals("青苔鼠尾草浅色底应为 #F6F8F3", Color(0xFFF6F8F3), sageLight.surface)
        assertEquals("青苔鼠尾草浅色主色应为 #566B3B", Color(0xFF566B3B), sageLight.primary)
        assertEquals("青苔鼠尾草深色底应为 #141812", Color(0xFF141812), sageDark.surface)
        assertEquals("青苔鼠尾草深色主色应为 #A9C58B", Color(0xFFA9C58B), sageDark.primary)
    }

    @Test
    fun `中性灰无色相且色相文案为破折号`() {
        for (dark in listOf(false, true)) {
            val scheme = paletteColorScheme(ColorPalette.NEUTRAL, dark)
            assertEquals("NEUTRAL/$dark 主色应无色相", null, colorHueDegrees(scheme.primary))
            assertEquals("—", formatPaletteHue(scheme.primary))
            assertEquals("— 中性灰", formatPaletteBadge(scheme.primary, ColorPalette.NEUTRAL))
        }
    }

    @Test
    fun `所有彩色调色盘主色都有 0 到 359 度的可测色相`() {
        val chromatic = ColorPalette.CURATED_WHEEL_ORDER.filter { it != ColorPalette.NEUTRAL }
        assertEquals("应有 11 套彩色调色盘", 11, chromatic.size)
        for (palette in chromatic) {
            for (dark in listOf(false, true)) {
                val scheme = paletteColorScheme(palette, dark)
                val hue = colorHueDegrees(scheme.primary)
                assertTrue("$palette/$dark 色相不应为 null", hue != null)
                assertTrue("$palette/$dark 色相应在 0..359，实测 $hue", hue!! in 0..359)
                assertEquals("$palette/$dark 色相文案应带度数符号", "$hue°", formatPaletteHue(scheme.primary))
            }
        }
    }

    @Test
    fun `色相与调色盘徽标文案与当前主题一致`() {
        val roseLight = paletteColorScheme(ColorPalette.ROSE_PINE, dark = false)
        assertEquals("343° 烟灰粉", formatPaletteBadge(roseLight.primary, ColorPalette.ROSE_PINE))

        val sageLight = paletteColorScheme(ColorPalette.SAGE_GREEN, dark = false)
        assertEquals("86° 青苔鼠尾草", formatPaletteBadge(sageLight.primary, ColorPalette.SAGE_GREEN))

        val goldDark = paletteColorScheme(ColorPalette.LAMBORGHINI_GOLD, dark = true)
        assertEquals("46° 流光黑金", formatPaletteBadge(goldDark.primary, ColorPalette.LAMBORGHINI_GOLD))
    }

    @Test
    fun `serifHeadlines toggles only headlineLarge and titleLarge fontFamily`() {
        val defaultTypo = appTypography(serifHeadlines = false)
        val serifTypo = appTypography(serifHeadlines = true)
        assertEquals(HarmonySans, defaultTypo.titleLarge.fontFamily)
        assertEquals(HarmonySans, defaultTypo.headlineLarge.fontFamily)
        assertEquals(FontFamily.Serif, serifTypo.titleLarge.fontFamily)
        assertEquals(FontFamily.Serif, serifTypo.headlineLarge.fontFamily)
        assertEquals(HarmonySans, serifTypo.bodyMedium.fontFamily)
    }

    @Test
    fun `ThemeStyle maps to LiquidGlass DockSurfaceStyle`() {
        assertEquals(
            "当前默认风格应映射到 LiquidGlass Dock",
            DockSurfaceStyle.LiquidGlass,
            ThemeStyle.LIQUID_GLASS.toDockSurfaceStyle(),
        )
    }
}
