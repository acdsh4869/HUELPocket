package com.huelpocket.app.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 教学周换算的回归测试。
 *
 * 背景（2026-10-20）：研究生课表把「第 7 周」显示成「第 8 周」，原因是周次靠数据反推
 * 且推断结果被固化。现在周次参数是显式设置，换算全部走这里，所以这一层必须钉死：
 * 尤其「9/7 是第 1 周周一」这个基准（用户与教务一致确认过）。
 */
class WeekMathTest {

    private val weekOne = LocalDate.of(2026, 9, 7)   // 第 1 周周一

    @Test
    fun `周一起算_周次按日期推进`() {
        assertEquals(1, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 9, 7)))
        assertEquals(1, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 9, 13)))  // 周日仍属第 1 周
        assertEquals(2, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 9, 14)))
        assertEquals(7, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 10, 19)))
        assertEquals(7, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 10, 25)))  // 第 7 周周日
        assertEquals(8, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 10, 26)))
    }

    @Test
    fun `开学前返回小于 1 的周次_调用方自行钳制`() {
        assertEquals(0, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 9, 6)))
        // 8/31 正好比第 1 周周一早 7 天，落在"第 0 周"
        assertEquals(0, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 8, 31)))
        assertEquals(-1, WeekMath.weekIndexAt(weekOne, LocalDate.of(2026, 8, 24)))
    }

    @Test
    fun `改当前周次等价于反推开学日期`() {
        val today = LocalDate.of(2026, 10, 19)
        for (week in 1..19) {
            val start = WeekMath.weekOneStart(today, week, WeekStartDay.MONDAY)
            assertEquals(week, WeekMath.weekIndexAt(start, today))
        }
        // 第 7 周 = 9/7，正是教务校历的基准
        assertEquals(weekOne, WeekMath.weekOneStart(today, 7, WeekStartDay.MONDAY))
    }

    @Test
    fun `某周某天的日期_周一起算`() {
        // 第 7 周：10/19(一) … 10/25(日)
        assertEquals(LocalDate.of(2026, 10, 19), WeekMath.dateOf(weekOne, 7, 1, WeekStartDay.MONDAY))
        assertEquals(LocalDate.of(2026, 10, 25), WeekMath.dateOf(weekOne, 7, 7, WeekStartDay.MONDAY))
        // 第 1 周：9/7(一) … 9/13(日)
        assertEquals(LocalDate.of(2026, 9, 7), WeekMath.dateOf(weekOne, 1, 1, WeekStartDay.MONDAY))
        assertEquals(LocalDate.of(2026, 9, 13), WeekMath.dateOf(weekOne, 1, 7, WeekStartDay.MONDAY))
    }

    @Test
    fun `周日当天算当前周次不跨周`() {
        // 基准 2026-09-07（周一）；2026-12-06 是周日，属于第 13 周
        val sunday = LocalDate.of(2026, 12, 6)
        assertEquals("2026-12-06 是周日", java.time.DayOfWeek.SUNDAY, sunday.dayOfWeek)
        val week = WeekMath.weekIndexAt(weekOne, sunday)
        assertEquals("12-06 应算第 13 周", 13, week)
        // 同一 ISO 周的周一到周日必须同属第 13 周（周日绝不跳 N+1）
        val monday = LocalDate.of(2026, 11, 30)
        assertEquals("11-30 是周一", java.time.DayOfWeek.MONDAY, monday.dayOfWeek)
        (0L..6L).forEach { offset ->
            val day = monday.plusDays(offset)
            assertEquals("第 13 周内 $day 必须算第 13 周", 13, WeekMath.weekIndexAt(weekOne, day))
        }
        assertEquals("下周一才进入第 14 周", 14, WeekMath.weekIndexAt(weekOne, monday.plusDays(7)))
    }

    @Test
    fun `第 1 周周一到周日同属第 1 周`() {
        (0L..6L).forEach { offset ->
            val day = weekOne.plusDays(offset)
            assertEquals("第 1 周内 $day 必须算第 1 周", 1, WeekMath.weekIndexAt(weekOne, day))
        }
        assertEquals("第 2 周周一", 2, WeekMath.weekIndexAt(weekOne, weekOne.plusDays(7)))
    }

    @Test
    fun `非周一开学日也要对齐到周一再算周次`() {
        // 周日传入（2026-09-06）：ISO 周（周一~周日）以该周周一 08-31 为第 1 周周一；
        // 08-31..09-06 同属第 1 周，09-07..09-13 同属第 2 周（与 WeekAlignment 口径一致）。
        val sundayStart = LocalDate.of(2026, 9, 6)
        assertEquals("08-31 周一属第 1 周", 1, WeekMath.weekIndexAt(sundayStart, LocalDate.of(2026, 8, 31)))
        assertEquals("09-06 周日仍属第 1 周", 1, WeekMath.weekIndexAt(sundayStart, sundayStart))
        assertEquals("09-07 次日周一进入第 2 周", 2, WeekMath.weekIndexAt(sundayStart, LocalDate.of(2026, 9, 7)))
        assertEquals("09-13 周日仍属第 2 周（绝不跨周到第 3 周）", 2, WeekMath.weekIndexAt(sundayStart, LocalDate.of(2026, 9, 13)))
        assertEquals("09-14 下周一进入第 3 周", 3, WeekMath.weekIndexAt(sundayStart, LocalDate.of(2026, 9, 14)))

        // 周二开学（2026-09-01）：对齐后基准是 08-31 周一，08-31..09-06 同属第 1 周
        val tuesdayStart = LocalDate.of(2026, 9, 1)
        assertEquals("周二开学日属第 1 周", 1, WeekMath.weekIndexAt(tuesdayStart, tuesdayStart))
        (0L..6L).forEach { offset ->
            val day = LocalDate.of(2026, 8, 31).plusDays(offset)
            assertEquals("周二基准下 $day 仍算第 1 周", 1, WeekMath.weekIndexAt(tuesdayStart, day))
        }
        assertEquals("周二基准下周日不跳周", 1, WeekMath.weekIndexAt(tuesdayStart, LocalDate.of(2026, 9, 6)))
        assertEquals("下周一进入第 2 周", 2, WeekMath.weekIndexAt(tuesdayStart, LocalDate.of(2026, 9, 7)))
    }

    @Test
    fun `非周一开学日的 dateOf 也对齐到周一`() {
        // 周日传入（09-06）：对齐到所在 ISO 周周一 08-31，第 1 周 = 08-31..09-06，第 2 周 = 09-07..09-13
        val sundayStart = LocalDate.of(2026, 9, 6)
        assertEquals(LocalDate.of(2026, 8, 31), WeekMath.dateOf(sundayStart, 1, 1, WeekStartDay.MONDAY))
        assertEquals(LocalDate.of(2026, 9, 6), WeekMath.dateOf(sundayStart, 1, 7, WeekStartDay.MONDAY))
        assertEquals(LocalDate.of(2026, 9, 13), WeekMath.dateOf(sundayStart, 2, 7, WeekStartDay.MONDAY))
        // 周二开学日（09-01）：同样对齐到 08-31 周一，第 2 周周日是 09-13
        val tuesdayStart = LocalDate.of(2026, 9, 1)
        assertEquals(LocalDate.of(2026, 9, 13), WeekMath.dateOf(tuesdayStart, 2, 7, WeekStartDay.MONDAY))
    }

    @Test
    fun `HuelSemester_status 在周日边界一致`() {
        // 2026-12-06 周日：仍是第 13 周（IN_TERM），不能变成假期/下一周
        val sunday = LocalDate.of(2026, 12, 6)
        val sundayStatus = HuelSemester.status(
            weekOneStart = weekOne,
            totalWeeks = 20,
            today = sunday,
            needsConfirmation = false,
        )
        assertEquals("周日仍是学期中", HuelSemester.Phase.IN_TERM, sundayStatus.phase)
        assertEquals("周日显示周次不跳周", 13, sundayStatus.displayWeek)
        assertEquals("周日原始周次不跳周", 13, sundayStatus.rawWeek)

        // 周三开学日（09-09）：同周周日（09-13）仍属第 1 周，不因周中开学而在周日多跳一周
        val wednesdayStartStatus = HuelSemester.status(
            weekOneStart = LocalDate.of(2026, 9, 9),
            totalWeeks = 20,
            today = LocalDate.of(2026, 9, 13),
            needsConfirmation = false,
        )
        assertEquals("周三开学基准下同周周日 09-13 仍是第 1 周", 1, wednesdayStartStatus.displayWeek)
        assertEquals("且仍是学期中", HuelSemester.Phase.IN_TERM, wednesdayStartStatus.phase)
    }

    @Test
    fun `周一起算的偏移量`() {
        assertEquals(0, WeekMath.offsetOf(1, WeekStartDay.MONDAY))
        assertEquals(6, WeekMath.offsetOf(7, WeekStartDay.MONDAY))
        // 越界的 weekday 不越界
        assertEquals(0, WeekMath.offsetOf(0, WeekStartDay.MONDAY))
        assertEquals(6, WeekMath.offsetOf(9, WeekStartDay.MONDAY))
    }
}
