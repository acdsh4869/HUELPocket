package com.huelpocket.app.ui.focus

import com.huelpocket.app.data.prefs.PomodoroClockStyle
import com.huelpocket.app.data.prefs.PromptClockStyle
import com.huelpocket.app.focus.PromptHaptics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusClocksTest {

    @Test
    fun `splitFlipTime 拆分分秒与时分秒`() {
        val mmss = splitFlipTime("25:00")
        assertEquals("25", mmss.leftText)
        assertEquals("MIN", mmss.leftUnit)
        assertEquals("00", mmss.rightText)
        assertEquals("SEC", mmss.rightUnit)

        val hhmmss = splitFlipTime("1:24:18")
        assertEquals("1:24", hhmmss.leftText)
        assertEquals("HR:MIN", hhmmss.leftUnit)
        assertEquals("18", hhmmss.rightText)
        assertEquals("SEC", hhmmss.rightUnit)
    }

    @Test
    fun `表盘风格枚举解析与双向切换`() {
        assertEquals(PomodoroClockStyle.PIXEL_PETAL, PomodoroClockStyle.of(null))
        assertEquals(PomodoroClockStyle.PIXEL_PETAL, PomodoroClockStyle.of("UNKNOWN"))
        assertEquals(PomodoroClockStyle.FLIP_DECK, PomodoroClockStyle.PIXEL_PETAL.toggle())
        assertEquals(PomodoroClockStyle.PIXEL_PETAL, PomodoroClockStyle.FLIP_DECK.toggle())

        assertEquals(PromptClockStyle.ACOUSTIC_BLOOM, PromptClockStyle.of(null))
        assertEquals(PromptClockStyle.PULSE_HORIZON, PromptClockStyle.ACOUSTIC_BLOOM.toggle())
        assertEquals(PromptClockStyle.ACOUSTIC_BLOOM, PromptClockStyle.PULSE_HORIZON.toggle())
    }

    @Test
    fun `触感轻震强度归一化、振幅映射与档位文案`() {
        assertEquals(0, PromptHaptics.normalizeIntensity(-10))
        assertEquals(0, PromptHaptics.normalizeIntensity(0))
        assertEquals(30, PromptHaptics.normalizeIntensity(34))
        assertEquals(40, PromptHaptics.normalizeIntensity(35))
        assertEquals(100, PromptHaptics.normalizeIntensity(150))

        assertEquals(0, PromptHaptics.intensityToAmplitude(0))
        val amp10 = PromptHaptics.intensityToAmplitude(10)
        val amp60 = PromptHaptics.intensityToAmplitude(60)
        val amp100 = PromptHaptics.intensityToAmplitude(100)
        assertTrue("10% 振幅应大于等于 24", amp10 >= 24)
        assertTrue("振幅应随强度递增", amp10 < amp60 && amp60 < amp100)
        assertEquals(255, amp100)

        assertEquals("关闭", PromptHaptics.tierLabel(0))
        assertEquals("轻柔", PromptHaptics.tierLabel(30))
        assertEquals("适中", PromptHaptics.tierLabel(60))
        assertEquals("强劲", PromptHaptics.tierLabel(100))
    }
}
