package com.huelpocket.app.ui.schedule

import com.huelpocket.app.domain.Plan
import com.huelpocket.app.domain.WeekMode
import org.junit.Assert.assertEquals
import org.junit.Test

class PlanWeekModeTest {

    private fun planWithWeeks(weeks: List<Int>) = Plan(
        code = "P1",
        semesterId = 1,
        name = "实验课",
        weekday = 3,
        startUnit = 1,
        endUnit = 2,
        weeks = weeks,
        roomText = null,
        colorKey = null,
    )

    @Test
    fun `非全学期单周区间应准确识别为单周`() {
        val available = (1..20).toList()
        val plan = planWithWeeks(listOf(1, 3, 5, 7, 9, 11, 13, 15))
        assertEquals("1-15 单周在 20 周学期里不应退化成每周", WeekMode.ODD, inferWeekMode(plan, available))
    }

    @Test
    fun `中段双周区间应准确识别为双周`() {
        val available = (1..20).toList()
        val plan = planWithWeeks(listOf(4, 6, 8, 10))
        assertEquals("4-10 双周应识别为双周", WeekMode.EVEN, inferWeekMode(plan, available))
    }

    @Test
    fun `单一周次默认按每周处理`() {
        val available = (1..20).toList()
        assertEquals(WeekMode.ALL, inferWeekMode(planWithWeeks(listOf(5)), available))
        assertEquals(WeekMode.ALL, inferWeekMode(planWithWeeks(listOf(6)), available))
    }

    @Test
    fun `连续周次识别为每周`() {
        val available = (1..20).toList()
        assertEquals(WeekMode.ALL, inferWeekMode(planWithWeeks((3..10).toList()), available))
    }
}
