package com.huelpocket.app.ui.focus

import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 专注页「今日专注」融合卡片纯逻辑回归测试：
 * 节律条 04:00→次日04 投影、长休息周期圆环计算与紧凑时长格式化。
 */
class FocusTodayCardTest {

    @Test
    fun rhythmSegments_projectsFocusAndPromptSessionsAndIgnoresBreaks() {
        val dayStart = 1_000_000L
        val daySpan = 24L * 3600_000L
        val dayEnd = dayStart + daySpan

        val records = listOf(
            // 休息段不进入节律条
            FocusRecord(
                id = 1, tagId = null, tagName = "", phase = Phase.SHORT_BREAK,
                startedAt = dayStart + 6L * 3600_000L,
                endedAt = dayStart + 6L * 3600_000L + 300_000L,
                actualSeconds = 300, completed = true,
            ),
            // 独立随机提示音（completed = false）应计入节律条且排在按时间升序的位置
            FocusRecord(
                id = 2, tagId = null, tagName = "综合学习", phase = Phase.FOCUS,
                startedAt = dayStart + 12L * 3600_000L,
                endedAt = dayStart + 13L * 3600_000L,
                actualSeconds = 3600, completed = false,
            ),
            // 完整番茄钟（completed = true）
            FocusRecord(
                id = 3, tagId = null, tagName = "自习", phase = Phase.FOCUS,
                startedAt = dayStart + 6L * 3600_000L,
                endedAt = dayStart + 6L * 3600_000L + 1500_000L,
                actualSeconds = 1500, completed = true,
            ),
        )

        val segs = buildTodayRhythmSegments(records, dayStart, dayEnd)
        assertEquals("应仅保留 2 条有效 FOCUS 段（过滤休息段）", 2, segs.size)
        assertTrue("第一段应为按开始时间排序后的完整番茄", segs[0].completed)
        assertEquals("04:00 + 6h 起点应落在 0.25 位置", 0.25f, segs[0].startFraction, 0.001f)
        assertFalse("第二段应保留随机提示音/中断标记", segs[1].completed)
        assertEquals("04:00 + 12h 起点应落在 0.50 位置", 0.50f, segs[1].startFraction, 0.001f)
    }

    @Test
    fun cycleProgress_wrapsCleanlyAcrossMultipleCycles() {
        val zero = todayCycleProgress(sessions = 0, cycleSize = 4)
        assertEquals("0 个番茄时圆环内计数应为 0", 0, zero.inCycle)
        assertEquals("0 个番茄时进度应为 0f", 0f, zero.fraction, 0.0001f)

        val three = todayCycleProgress(sessions = 3, cycleSize = 4)
        assertEquals("3/4 番茄时环内计数应为 3", 3, three.inCycle)
        assertEquals("3/4 番茄时进度应为 0.75f", 0.75f, three.fraction, 0.0001f)

        val four = todayCycleProgress(sessions = 4, cycleSize = 4)
        assertEquals("满 4 个番茄时圆环应保持满环 4", 4, four.inCycle)
        assertEquals("满 4 个番茄时已完成轮数应为 1", 1, four.completedCycles)
        assertEquals("满 4 个番茄时进度应为 1f", 1f, four.fraction, 0.0001f)

        val five = todayCycleProgress(sessions = 5, cycleSize = 4)
        assertEquals("第 5 个番茄进入第 2 轮，环内计数应为 1", 1, five.inCycle)
        assertEquals("第 5 个番茄已完成 1 轮", 1, five.completedCycles)
    }

    @Test
    fun compactDuration_formatsEdgeAndNormalValues() {
        assertEquals("0 秒应显示短横线", "—", compactFocusDuration(0))
        assertEquals("不足 1 分钟应显示不到1分", "不到1分", compactFocusDuration(45))
        assertEquals("整分钟应显示 X分钟", "25分钟", compactFocusDuration(25 * 60))
        assertEquals("整小时应显示 X小时", "2小时", compactFocusDuration(2 * 3600))
        assertEquals("小时+分钟应紧凑无空格", "1小时45分", compactFocusDuration(105 * 60))
    }
}
