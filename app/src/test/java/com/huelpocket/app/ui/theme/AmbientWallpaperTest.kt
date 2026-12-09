package com.huelpocket.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 柔雾氛围壁纸层的纯函数单测。
 *
 * 覆盖三块：浓淡夹紧、档位吸附、以及光晕不透明度（浅/深色两套系数、随浓淡单调递增、
 * 且最浓时也不超过 0.20 —— 这是"正文对比度不被糊掉"的硬约束）。
 */
class AmbientWallpaperTest {

    @Test
    fun `clampWallpaperIntensity 把任意输入夹到 0_25 到 1_0 之间`() {
        assertEquals("低于下限应夹到 0.25", 0.25f, clampWallpaperIntensity(-1f), 0.0001f)
        assertEquals("零应夹到下限 0.25", 0.25f, clampWallpaperIntensity(0f), 0.0001f)
        assertEquals("区间内应原样返回", 0.65f, clampWallpaperIntensity(0.65f), 0.0001f)
        assertEquals("上限应原样返回", 1f, clampWallpaperIntensity(1f), 0.0001f)
        assertEquals("高于上限应夹到 1.0", 1f, clampWallpaperIntensity(9f), 0.0001f)
        assertEquals("NaN 应回落到下限 0.25", 0.25f, clampWallpaperIntensity(Float.NaN), 0.0001f)
    }

    @Test
    fun `nearestWallpaperStop 吸附到最近的 5 个档位`() {
        val expectations = listOf(
            0.25f to 0.25f,
            0.26f to 0.25f,
            0.34f to 0.25f,
            0.36f to 0.45f,
            0.50f to 0.45f,
            0.60f to 0.65f,
            0.65f to 0.65f,
            0.80f to 0.85f,
            0.95f to 1.0f,
            1.00f to 1.0f,
        )
        expectations.forEach { (input, expected) ->
            assertEquals("浓淡 $input 应吸附到最近档位 $expected", expected, nearestWallpaperStop(input), 0.0001f)
        }
        assertEquals("超出下限的输入应先夹紧再吸附", 0.25f, nearestWallpaperStop(-5f), 0.0001f)
        assertEquals("超出上限的输入应先夹紧再吸附", 1f, nearestWallpaperStop(5f), 0.0001f)
    }

    @Test
    fun `nearestWallpaperStop 结果一定是合法档位之一`() {
        var probe = 0.25f
        while (probe <= 1.0001f) {
            val stop = nearestWallpaperStop(probe)
            assertTrue("吸附结果 $stop 必须是预设档位之一", stop in AMBIENT_WALLPAPER_STOPS)
            assertTrue(
                "吸附后与原始浓淡的距离不应超过相邻档位间隔的一半",
                abs(stop - probe) <= 0.1001f,
            )
            probe += 0.01f
        }
    }

    @Test
    fun `resolveAmbientGlowAlphas 浅色与深色各自使用对应系数`() {
        val light = resolveAmbientGlowAlphas(1.0f, dark = false)
        assertEquals("浅色 topWash 满浓应为 0.08", 0.08f, light.topWash, 0.0001f)
        assertEquals("浅色 primaryOrb 满浓应为 0.16", 0.16f, light.primaryOrb, 0.0001f)
        assertEquals("浅色 secondaryOrb 满浓应为 0.10", 0.10f, light.secondaryOrb, 0.0001f)

        val dark = resolveAmbientGlowAlphas(1.0f, dark = true)
        assertEquals("深色 topWash 满浓应为 0.06", 0.06f, dark.topWash, 0.0001f)
        assertEquals("深色 primaryOrb 满浓应为 0.13", 0.13f, dark.primaryOrb, 0.0001f)
        assertEquals("深色 secondaryOrb 满浓应为 0.08", 0.08f, dark.secondaryOrb, 0.0001f)
    }

    @Test
    fun `resolveAmbientGlowAlphas 随浓淡单调递增且深色始终更淡`() {
        val stops = AMBIENT_WALLPAPER_STOPS
        stops.zipWithNext().forEach { (low, high) ->
            listOf(false, true).forEach { dark ->
                val a = resolveAmbientGlowAlphas(low, dark)
                val b = resolveAmbientGlowAlphas(high, dark)
                assertTrue(
                    "深色=$dark 时浓淡 $high 的 topWash 应大于 $low",
                    b.topWash > a.topWash,
                )
                assertTrue(
                    "深色=$dark 时浓淡 $high 的 primaryOrb 应大于 $low",
                    b.primaryOrb > a.primaryOrb,
                )
                assertTrue(
                    "深色=$dark 时浓淡 $high 的 secondaryOrb 应大于 $low",
                    b.secondaryOrb > a.secondaryOrb,
                )
            }
            val lightLow = resolveAmbientGlowAlphas(low, dark = false)
            val darkLow = resolveAmbientGlowAlphas(low, dark = true)
            assertTrue(
                "同一浓淡 $low 下深色的 primaryOrb 应低于浅色",
                darkLow.primaryOrb < lightLow.primaryOrb,
            )
        }
    }

    @Test
    fun `resolveAmbientGlowAlphas 任何浓淡下都不超过 0_20 以保住正文对比度`() {
        var probe = 0f
        while (probe <= 1.5f) {
            listOf(false, true).forEach { dark ->
                val alphas = resolveAmbientGlowAlphas(probe, dark)
                assertTrue(
                    "深色=$dark 浓淡=$probe 的 topWash 必须 <= 0.20",
                    alphas.topWash <= 0.20f,
                )
                assertTrue(
                    "深色=$dark 浓淡=$probe 的 primaryOrb 必须 <= 0.20",
                    alphas.primaryOrb <= 0.20f,
                )
                assertTrue(
                    "深色=$dark 浓淡=$probe 的 secondaryOrb 必须 <= 0.20",
                    alphas.secondaryOrb <= 0.20f,
                )
                assertTrue("不透明度不应为负", alphas.topWash >= 0f)
                assertTrue("不透明度不应为负", alphas.primaryOrb >= 0f)
                assertTrue("不透明度不应为负", alphas.secondaryOrb >= 0f)
            }
            probe += 0.05f
        }
    }

    @Test
    fun `resolveAmbientGlowAlphas 对越界输入先夹紧再计算`() {
        val tooLow = resolveAmbientGlowAlphas(-3f, dark = false)
        val min = resolveAmbientGlowAlphas(0.25f, dark = false)
        assertEquals("越界下限应先夹到 0.25", min.primaryOrb, tooLow.primaryOrb, 0.0001f)

        val tooHigh = resolveAmbientGlowAlphas(7f, dark = true)
        val max = resolveAmbientGlowAlphas(1.0f, dark = true)
        assertEquals("越界上限应先夹到 1.0", max.primaryOrb, tooHigh.primaryOrb, 0.0001f)
    }

    @Test
    fun `AMBIENT_WALLPAPER_STOPS 是升序的 5 档且首尾为 0_25 与 1_0`() {
        assertEquals("档位数量应为 5", 5, AMBIENT_WALLPAPER_STOPS.size)
        assertEquals("首档应为 0.25", 0.25f, AMBIENT_WALLPAPER_STOPS.first(), 0.0001f)
        assertEquals("末档应为 1.0", 1.0f, AMBIENT_WALLPAPER_STOPS.last(), 0.0001f)
        assertEquals(
            "档位必须严格升序",
            AMBIENT_WALLPAPER_STOPS.sorted(),
            AMBIENT_WALLPAPER_STOPS,
        )
    }
}
