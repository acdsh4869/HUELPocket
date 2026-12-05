package com.huelpocket.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.huelpocket.app.data.prefs.ColorPalette
import com.huelpocket.app.data.prefs.ThemeStyle
import com.huelpocket.app.data.prefs.migrateLegacyThemePreset
import com.huelpocket.app.data.prefs.resolveThemeSelection
import com.huelpocket.app.ui.nav.DockSurfaceStyle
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
    fun `all 12 palettes produce complete light and dark ColorSchemes with WCAG AA contrast`() {
        assertEquals("调色盘数量应为 12 套（4x3 网格）", 12, ColorPalette.entries.size)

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
