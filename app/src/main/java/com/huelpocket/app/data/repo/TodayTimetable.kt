package com.huelpocket.app.data.repo

import com.huelpocket.app.core.HuelSemester
import com.huelpocket.app.core.WeekMath
import com.huelpocket.app.core.WeekSettings
import com.huelpocket.app.core.WeekSource
import com.huelpocket.app.core.WeekStartDay
import com.huelpocket.app.data.prefs.ExamScheduleStore
import com.huelpocket.app.data.prefs.UiPrefsStore
import com.huelpocket.app.domain.Semester
import com.huelpocket.app.domain.SemesterCatalog
import com.huelpocket.app.domain.Session
import com.huelpocket.app.domain.TermKey
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/**
 * 「某一天有哪些课」的**唯一口径**。
 *
 * HUEL 版本：只有本科课表（正方教务系统）。
 * 周次基准按学期保存在 [UiPrefsStore]；内置 HUEL 官方校历自动生效，用户也可手动校准。
 */
object TodayTimetable {

    /**
     * 某天的全部课程，按节次排序。
     */
    suspend fun sessionsOn(
        repo: ScheduleRepository,
        prefs: UiPrefsStore,
        date: LocalDate,
    ): List<Session> {
        val out = ArrayList<Session>()

        try {
            val semester = repo.currentSemester()
            if (semester != null) {
                val status = weekStatus(repo, prefs, date, semesterOverride = semester)
                // 开学前（BEFORE_START）/ 未知（UNKNOWN）阶段 displayWeek=1 仅供周课表默认浏览，
                // 当日课表与小组件仅在学期进行中（IN_TERM）按教学周匹配，其余阶段仅匹配带具体日期的补课记录。
                val week = status.takeIf { it.phase == HuelSemester.Phase.IN_TERM }?.displayWeek
                out += repo.sessionsOn(semester.id, date, week)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // 读取失败按空列表兜底，不崩界面
        }

        return out.distinctBy { it.id }.sortedBy { it.startUnit }
    }

    /**
     * 当前教学周状态。
     *
     * 这是课表页、今天页和小组件共用的口径；严格以学校统一校历起止（用户可手动校准）为准，
     * 不因个人课程或个人考试提前结束学期。
     */
    suspend fun weekStatus(
        repo: ScheduleRepository,
        prefs: UiPrefsStore,
        date: LocalDate,
        semesterOverride: Semester? = null,
        @Suppress("UNUSED_PARAMETER") examStore: ExamScheduleStore? = null,
    ): HuelSemester.Status {
        val semester = semesterOverride
            ?: catchCancellableNull { repo.currentSemester() }
            ?: return HuelSemester.status(
                weekOneStart = null,
                totalWeeks = null,
                today = date,
                needsConfirmation = true,
            )

        val termKey = SemesterCatalog.parseTermKey(semester.code, semester.schoolYear, semester.nameZh)
        val settings = ensureWeekSettings(prefs, semester.id, semester.startDate, termKey)

        val status = HuelSemester.status(
            weekOneStart = settings.weekOneStart,
            totalWeeks = settings.totalWeeks,
            today = date,
            needsConfirmation = !settings.confirmed,
        )
        // 默认推算开学日期未确认且算出假期时继续挂「待确认」
        if (settings.source == WeekSource.INFERRED && status.phase == HuelSemester.Phase.VACATION) {
            return status.copy(needsConfirmation = true)
        }
        return status
    }

    /**
     * 读取某学期周次设置；优先采用用户手动校准，其次采用 HUEL 内置官方校历，最后按学期号推算。
     *
     * 命中 [HuelSemester.KNOWN_CALENDARS] 的已知学期：只要用户未手动改过（[WeekSource.USER]），
     * 自动同步为精准官方校历的开学周一与总周数并标记已确认，同时彻底修复旧版本落盘的错误日期。
     */
    suspend fun ensureWeekSettings(
        prefs: UiPrefsStore,
        semesterId: Int,
        calendarStart: LocalDate? = null,
        termKey: TermKey? = null,
    ): WeekSettings {
        val saved = catchCancellableNull { prefs.weekSettings(semesterId) }
            ?: WeekSettings()
        val savedMonday = saved.weekOneStart?.let { WeekMath.startOfWeek(it, WeekStartDay.MONDAY) }

        // 1. 用户亲手校准过：始终尊重用户设置
        if (saved.source == WeekSource.USER && savedMonday != null) {
            return if (savedMonday != saved.weekOneStart) {
                val normalized = saved.copy(weekOneStart = savedMonday)
                catchCancellableNull { prefs.saveWeekSettings(semesterId, normalized) }
                normalized
            } else {
                saved
            }
        }

        // 2. 命中内置 HUEL 官方校历：自动填充精准开学日与总周数（含复习/期末考试周），无需再弹窗催确认
        if (HuelSemester.isKnownCalendar(termKey)) {
            val official = HuelSemester.calendarFor(termKey)
            val officialMonday = WeekMath.startOfWeek(official.weekOneStart, WeekStartDay.MONDAY)
            val target = WeekSettings(
                weekOneStart = officialMonday,
                startDay = saved.startDay,
                totalWeeks = official.totalWeeks,
                confirmed = true,
                source = WeekSource.CALENDAR,
            )
            if (saved != target) {
                catchCancellableNull { prefs.saveWeekSettings(semesterId, target) }
            }
            return target
        }

        val fallbackCal = HuelSemester.calendarFor(termKey)
        val expectedDefaultMonday = WeekMath.startOfWeek(fallbackCal.weekOneStart, WeekStartDay.MONDAY)

        if (savedMonday != null) {
            // 历史缺陷自愈：之前把 2026-09-07 当作未确认默认值写入了其他学期，这里自动按学期纠正
            if (!saved.confirmed &&
                saved.source == WeekSource.INFERRED &&
                termKey != null &&
                savedMonday != expectedDefaultMonday
            ) {
                val repaired = saved.copy(
                    weekOneStart = expectedDefaultMonday,
                    totalWeeks = fallbackCal.totalWeeks,
                )
                catchCancellableNull { prefs.saveWeekSettings(semesterId, repaired) }
                return repaired
            }
            return if (savedMonday != saved.weekOneStart) {
                val normalized = saved.copy(weekOneStart = savedMonday)
                catchCancellableNull { prefs.saveWeekSettings(semesterId, normalized) }
                normalized
            } else {
                saved
            }
        }

        // 教务校历给的开学日期可信：对齐到周一后直接采纳并标记已确认
        if (calendarStart != null) {
            val calendarMonday = WeekMath.startOfWeek(calendarStart, WeekStartDay.MONDAY)
            val fromCalendar = saved.copy(
                weekOneStart = calendarMonday,
                totalWeeks = saved.totalWeeks ?: fallbackCal.totalWeeks,
                confirmed = true,
                source = WeekSource.CALENDAR,
            )
            catchCancellableNull { prefs.saveWeekSettings(semesterId, fromCalendar) }
            return fromCalendar
        }

        val filled = saved.copy(
            weekOneStart = expectedDefaultMonday,
            totalWeeks = saved.totalWeeks ?: fallbackCal.totalWeeks,
            confirmed = false,
            source = WeekSource.INFERRED,
        )
        catchCancellableNull { prefs.saveWeekSettings(semesterId, filled) }
        return filled
    }

    /**
     * [date] 属于第几教学周；开学前返回 1（课表先按第 1 周浏览），
     * 超过学期周数 / 没有学期数据返回 null。
     */
    suspend fun currentWeekAt(
        repo: ScheduleRepository,
        prefs: UiPrefsStore,
        date: LocalDate,
    ): Int? = weekStatus(repo, prefs, date).displayWeek

    /**
     * 有没有"任何"课表数据。
     *
     * 组件用它区分「还没同步过」和「今天没课」——这两种情况显示不同文案，不能混。
     */
    suspend fun hasAnySchedule(repo: ScheduleRepository, prefs: UiPrefsStore): Boolean {
        return catchCancellableNull { repo.currentSemester()?.let { repo.hasCourseData(it.id) } } == true
    }

    private inline fun <T> catchCancellableNull(block: () -> T): T? = try {
        block()
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }
}
