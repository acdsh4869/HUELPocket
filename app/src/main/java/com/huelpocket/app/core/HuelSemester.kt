package com.huelpocket.app.core

import com.huelpocket.app.domain.SemesterCatalog
import com.huelpocket.app.domain.TermKey
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * HUEL 校历与学期周次的统一口径。
 *
 * 原则：每个人的课程/考试安排不同，学期起止严格以**学校统一校历**为准：
 * - 学期开始 = 校历正式开学上课日（第 1 周周一）；
 * - 学期结束 = 校历统一放假日前一天（完整包含常规上课周、结课后约 2 周复习与期末考试周）；
 * - 放假当天起才算本学期结束、过渡到下一学期（期间用户随时可手动切换查看任意学期）。
 */
object HuelSemester {

    /** 单学期校历区间：`[weekOneStart, vacationStart)` 为学期进行中（含复习/期末考试周） */
    data class TermCalendar(
        val weekOneStart: LocalDate,
        val vacationStart: LocalDate,
    ) {
        val totalWeeks: Int
            get() = ChronoUnit.WEEKS.between(weekOneStart, vacationStart).toInt().coerceIn(1, 26)
    }

    /** 兜底默认第一周周一（仅在完全无法解析学期键时使用） */
    val DEFAULT_WEEK_ONE_START: LocalDate = LocalDate.of(2026, 9, 7)

    /** 常规学期默认总周数（16–17 周常规教学 + 约 2–3 周复习与期末考试周） */
    const val DEFAULT_TOTAL_WEEKS = 19

    /**
     * 河南财经政法大学官方校历表（开学第 1 周周一 → 统一放假首日）。
     *
     * 命中此表的学期会自动带入精准开学日与总周数，不再弹窗要求用户手动校准（仍可在设置里随时微调）。
     */
    val KNOWN_CALENDARS: Map<TermKey, TermCalendar> = linkedMapOf(
        TermKey(2025, 1) to TermCalendar(
            weekOneStart = LocalDate.of(2025, 9, 8),
            vacationStart = LocalDate.of(2026, 1, 19),
        ),
        TermKey(2025, 2) to TermCalendar(
            weekOneStart = LocalDate.of(2026, 3, 2),
            vacationStart = LocalDate.of(2026, 7, 13),
        ),
        TermKey(2026, 1) to TermCalendar(
            weekOneStart = LocalDate.of(2026, 9, 7),
            vacationStart = LocalDate.of(2027, 1, 18),
        ),
        TermKey(2026, 2) to TermCalendar(
            weekOneStart = LocalDate.of(2027, 2, 22),
            vacationStart = LocalDate.of(2027, 7, 5),
        ),
    )

    fun isKnownCalendar(termKey: TermKey?): Boolean = termKey != null && termKey in KNOWN_CALENDARS

    /** 获取指定学期的校历（命中内置校历返回精准区间，否则按学期规律推算）。 */
    fun calendarFor(termKey: TermKey?): TermCalendar {
        if (termKey != null) {
            KNOWN_CALENDARS[termKey]?.let { return it }
        }
        val start = defaultWeekOneStartFor(termKey)
        val weeks = if (termKey?.termNo == 3) 8L else DEFAULT_TOTAL_WEEKS.toLong()
        return TermCalendar(
            weekOneStart = start,
            vacationStart = start.plusWeeks(weeks),
        )
    }

    /**
     * 按学期键返回第 1 周周一：优先命中内置校历，其次按常规月份推算。
     * - 第 1 学期：`startYear` 年 9 月首个周一；
     * - 第 2 学期：`startYear + 1` 年 3 月首个周一（已收录学年用精确春节后开学日）；
     * - 第 3 学期（小学期）：`startYear + 1` 年 7 月首个周一。
     */
    fun defaultWeekOneStartFor(termKey: TermKey?): LocalDate {
        if (termKey == null) return DEFAULT_WEEK_ONE_START
        KNOWN_CALENDARS[termKey]?.let { return it.weekOneStart }
        return when (termKey.termNo) {
            1 -> LocalDate.of(termKey.startYear, 9, 1)
                .with(TemporalAdjusters.firstInMonth(DayOfWeek.MONDAY))
            2 -> LocalDate.of(termKey.startYear + 1, 3, 1)
                .with(TemporalAdjusters.firstInMonth(DayOfWeek.MONDAY))
            3 -> LocalDate.of(termKey.startYear + 1, 7, 1)
                .with(TemporalAdjusters.firstInMonth(DayOfWeek.MONDAY))
            else -> DEFAULT_WEEK_ONE_START
        }
    }

    /**
     * 严格按学校统一校历判定 [today] 所属的当前学期键（纯函数，可单测）。
     *
     * - 落在某已知学期 `[weekOneStart, vacationStart)` 内 → 严格锁定该学期（含结课后复习与期末考周）；
     * - 落在某已知学期放假当天起、下一学期开学前（寒暑假窗口） → 过渡到下一常规学期；
     * - 超出已知校历年份 → 回落到 [SemesterCatalog.inferAnchor]。
     */
    fun activeTermKeyAt(today: LocalDate): TermKey {
        val sorted = KNOWN_CALENDARS.entries.sortedBy { it.key }
        for ((key, cal) in sorted) {
            if (!today.isBefore(cal.weekOneStart) && today.isBefore(cal.vacationStart)) {
                return key
            }
        }
        for (idx in sorted.indices) {
            val (key, cal) = sorted[idx]
            val next = sorted.getOrNull(idx + 1)
            if (!today.isBefore(cal.vacationStart)) {
                if (next != null && today.isBefore(next.value.weekOneStart)) {
                    return next.key
                }
                if (next == null) {
                    val nextKey = SemesterCatalog.nextRegularTerm(key)
                    val nextCal = calendarFor(nextKey)
                    if (today.isBefore(nextCal.vacationStart)) {
                        return nextKey
                    }
                }
            }
        }
        return SemesterCatalog.inferAnchor(today)
    }

    enum class Phase { BEFORE_START, IN_TERM, VACATION, UNKNOWN }

    data class Status(
        val phase: Phase,
        /** 学期内显示第几周；开学前显示第 1 周，假期为 null */
        val displayWeek: Int?,
        /** 原始周次：开学前可能 ≤ 0 */
        val rawWeek: Int?,
        val daysUntilStart: Long?,
        val weekOneStart: LocalDate?,
        val totalWeeks: Int,
        /** 开学日期来自未收录推算且用户还没确认时为 true */
        val needsConfirmation: Boolean,
    ) {
        /** 完整描述文案（适合副标题行、微信息条与设置页展示） */
        val label: String
            get() = when (phase) {
                Phase.BEFORE_START -> "距开学 ${daysUntilStart ?: 0} 天"
                Phase.IN_TERM -> "第 ${displayWeek ?: 1} 周"
                Phase.VACATION -> "假期中"
                Phase.UNKNOWN -> "未设置开学日期"
            }

        /** 顶栏右侧胶囊专用极短文案（永不挤压左侧日期） */
        val pillLabel: String
            get() = when (phase) {
                Phase.BEFORE_START -> "未开学"
                Phase.IN_TERM -> "第 ${displayWeek ?: 1} 周"
                Phase.VACATION -> "假期中"
                Phase.UNKNOWN -> "未设置"
            }
    }

    fun status(
        weekOneStart: LocalDate?,
        totalWeeks: Int?,
        today: LocalDate,
        needsConfirmation: Boolean,
    ): Status {
        if (weekOneStart == null) {
            return Status(
                phase = Phase.UNKNOWN,
                displayWeek = 1,
                rawWeek = null,
                daysUntilStart = null,
                weekOneStart = null,
                totalWeeks = totalWeeks ?: DEFAULT_TOTAL_WEEKS,
                needsConfirmation = true,
            )
        }

        val raw = WeekMath.weekIndexAt(weekOneStart, today)
        val effectiveTotal = (totalWeeks ?: DEFAULT_TOTAL_WEEKS).coerceIn(1, 26)
        return when {
            raw <= 0 -> Status(
                phase = Phase.BEFORE_START,
                displayWeek = 1,
                rawWeek = raw,
                daysUntilStart = ChronoUnit.DAYS.between(today, weekOneStart).coerceAtLeast(0),
                weekOneStart = weekOneStart,
                totalWeeks = effectiveTotal,
                needsConfirmation = needsConfirmation,
            )
            raw > effectiveTotal -> Status(
                phase = Phase.VACATION,
                displayWeek = null,
                rawWeek = raw,
                daysUntilStart = null,
                weekOneStart = weekOneStart,
                totalWeeks = effectiveTotal,
                needsConfirmation = needsConfirmation,
            )
            else -> Status(
                phase = Phase.IN_TERM,
                displayWeek = raw,
                rawWeek = raw,
                daysUntilStart = null,
                weekOneStart = weekOneStart,
                totalWeeks = effectiveTotal,
                needsConfirmation = needsConfirmation,
            )
        }
    }
}
