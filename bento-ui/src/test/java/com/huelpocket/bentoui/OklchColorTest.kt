package com.huelpocket.bentoui

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OklchColorTest {

    @Test
    fun `snapHue normalizes negative and overflow angles into 30 degree steps`() {
        assertEquals(0, OklchColor.snapHue(0f))
        assertEquals(240, OklchColor.snapHue(241f))
        assertEquals(330, OklchColor.snapHue(-30f))
        assertEquals(0, OklchColor.snapHue(359f))
        assertEquals(30, OklchColor.snapHue(390f))
    }

    @Test
    fun `all 12 hue steps produce valid sRGB channels and readable light-dark contrast`() {
        for (step in 0 until 12) {
            val hue = step * 30f
            val light = bentoColors(dark = false, accentHue = hue)
            val dark = bentoColors(dark = true, accentHue = hue)

            assertTrue("light red in [0,1]", light.accent.red in 0f..1f)
            assertTrue("light green in [0,1]", light.accent.green in 0f..1f)
            assertTrue("light blue in [0,1]", light.accent.blue in 0f..1f)

            val lightRatio = contrastRatio(light.accent.luminance(), light.onAccent.luminance())
            val darkRatio = contrastRatio(dark.accent.luminance(), dark.onAccent.luminance())
            assertTrue("hue=$hue light contrast=$lightRatio >= 3.2", lightRatio >= 3.2f)
            assertTrue("hue=$hue dark contrast=$darkRatio >= 4.0", darkRatio >= 4.0f)
        }
    }

    private fun contrastRatio(l1: Float, l2: Float): Float {
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05f) / (lo + 0.05f)
    }
}
