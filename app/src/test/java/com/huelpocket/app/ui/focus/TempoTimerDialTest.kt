package com.huelpocket.app.ui.focus

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TempoTimerDialTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun `dot matrix font defines valid 5x7 grids for all digits and colon`() {
        val expectedChars = "0123456789:".toList()
        expectedChars.forEach { ch ->
            val glyph = DOT_MATRIX_FONT_5X7[ch]
            assertTrue("字符 '$ch' 必须存在点阵字模", glyph != null)
            assertEquals("字符 '$ch' 必须为 7 行", 7, glyph!!.size)
            glyph.forEachIndexed { rowIdx, row ->
                assertEquals("字符 '$ch' 第 $rowIdx 行必须为 5 列", 5, row.length)
                assertTrue(
                    "字符 '$ch' 第 $rowIdx 行只能包含 '0' 或 '1'",
                    row.all { it == '0' || it == '1' },
                )
            }
        }
    }

    @Test
    fun `formatEstimatedEndTime formats running, paused, and cross-midnight cleanly`() {
        val base = LocalDate.of(2026, 12, 25)
            .atTime(18, 10)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

        assertEquals(
            "运行中 25 分钟后应为预计 18:35 结束",
            "预计 18:35 结束",
            formatEstimatedEndTime(base, remainingSeconds = 25 * 60, paused = false, zoneId = zone),
        )
        assertEquals(
            "暂停态应标注暂停中并给出原定时刻",
            "暂停中 · 原定 18:35",
            formatEstimatedEndTime(base, remainingSeconds = 25 * 60, paused = true, zoneId = zone),
        )

        val lateNight = LocalDate.of(2026, 12, 25)
            .atTime(23, 50)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        assertEquals(
            "跨午夜 25 分钟后应正确显示 00:15",
            "预计 00:15 结束",
            formatEstimatedEndTime(lateNight, remainingSeconds = 25 * 60, paused = false, zoneId = zone),
        )
        assertEquals(
            "负数剩余秒数应夹紧到 0 而不是倒推时间",
            "预计 23:50 结束",
            formatEstimatedEndTime(lateNight, remainingSeconds = -300, paused = false, zoneId = zone),
        )
    }
}
