package com.huelpocket.app.ui.schedule

import com.huelpocket.app.core.HuelSemester
import com.huelpocket.app.data.prefs.ExamItem
import com.huelpocket.app.data.prefs.examWeekIndex
import com.huelpocket.app.data.prefs.mapExamToUnitRange
import com.huelpocket.app.data.prefs.mergeSyncedEasExams
import com.huelpocket.app.data.prefs.parseZhengFangExamTime
import com.huelpocket.app.data.repo.resolveProtectedActiveSemesterId
import com.huelpocket.app.domain.Period
import com.huelpocket.app.domain.Semester
import com.huelpocket.app.domain.TermKey
import com.huelpocket.app.reminder.ExamReminderPlanner
import com.huelpocket.app.reminder.LiveActivityNotifications
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleExamAndReminderTest {

    private fun sem(id: Int, year: Int, termNo: Int): Semester {
        val termCode = if (termNo == 1) "3" else "12"
        return Semester(
            id = id,
            nameZh = "$year-${year + 1} 第${termNo}学期",
            schoolYear = "$year-${year + 1}",
            startDate = null,
            endDate = null,
            weekStartOnSunday = false,
            weekIndices = (1..20).toList(),
            isCurrent = false,
            code = "$year-$termCode",
        )
    }

    @Test
    fun resolveProtectedActiveSemesterId_blocksEmptyNextTermHijackOnDec31() {
        val term1 = sem(id = 101, year = 2026, termNo = 1)
        val term2 = sem(id = 102, year = 2026, termNo = 2)
        val dec31 = LocalDate.of(2026, 12, 31)

        // 场景 A：用户已锁定第1学期，教务提前切第2学期，绝不被劫持
        assertEquals(
            "Saved active semester must remain locked when EAS opens empty term 2",
            term1.id,
            resolveProtectedActiveSemesterId(
                available = listOf(term2, term1),
                savedActiveId = term1.id,
                previousCurrentId = term1.id,
                easRecommendedId = term2.id,
                semesterIdsWithData = setOf(term1.id),
                today = dec31,
            ),
        )

        // 场景 B：老版本已被劫持到第2学期（即使第2学期已选课缓存过数据），校历自愈必须自动拉回在读第1学期
        assertEquals(
            "Legacy hijacked term 2 (even with cached data) must self-heal back to school-calendar term 1",
            term1.id,
            resolveProtectedActiveSemesterId(
                available = listOf(term2, term1),
                savedActiveId = null,
                previousCurrentId = term2.id,
                easRecommendedId = term2.id,
                semesterIdsWithData = setOf(term1.id, term2.id),
                today = dec31,
            ),
        )
    }

    @Test
    fun officialSchoolCalendar_governsActiveTermAndShortPillLabels() {
        val term1Start = HuelSemester.defaultWeekOneStartFor(TermKey(2026, 1))
        val term2Start = HuelSemester.defaultWeekOneStartFor(TermKey(2026, 2))
        assertEquals("2026-2027 term 1 starts on 2026-09-07", LocalDate.of(2026, 9, 7), term1Start)
        assertEquals("2026-2027 term 2 starts on 2027-02-22", LocalDate.of(2027, 2, 22), term2Start)
        assertEquals("2026-2027 term 1 spans 19 weeks until Jan 18 break", 19, HuelSemester.calendarFor(TermKey(2026, 1)).totalWeeks)

        // 校历边界：12月31日（第17周）、1月17日（第19周最后一天）均为第1学期；1月18日放寒假起才过渡到第2学期
        assertEquals("Dec 31 belongs to 2026-2027 term 1", TermKey(2026, 1), HuelSemester.activeTermKeyAt(LocalDate.of(2026, 12, 31)))
        assertEquals("Jan 17 (last exam week day) still belongs to term 1", TermKey(2026, 1), HuelSemester.activeTermKeyAt(LocalDate.of(2027, 1, 17)))
        assertEquals("Jan 18 (winter break start) transitions to term 2", TermKey(2026, 2), HuelSemester.activeTermKeyAt(LocalDate.of(2027, 1, 18)))

        // 12月31日查看第2学期：BEFORE_START，短胶囊为「未开学」不挤日期，完整文案为「距开学 53 天」
        val term2Status = HuelSemester.status(
            weekOneStart = term2Start,
            totalWeeks = 19,
            today = LocalDate.of(2026, 12, 31),
            needsConfirmation = false,
        )
        assertEquals("Term 2 on Dec 31 must be BEFORE_START", HuelSemester.Phase.BEFORE_START, term2Status.phase)
        assertEquals("Term 2 on Dec 31 should show 53 days until start", 53L, term2Status.daysUntilStart)
        assertEquals("Top bar pill must stay ultra-short", "未开学", term2Status.pillLabel)
        assertEquals("Subtitle label shows days until start", "距开学 53 天", term2Status.label)

        // 第 19 周（1月17日，放假前一天）仍是学期中；1月18日放寒假当天进入 VACATION
        val lastExamDay = HuelSemester.status(
            weekOneStart = term1Start,
            totalWeeks = 19,
            today = LocalDate.of(2027, 1, 17),
            needsConfirmation = false,
        )
        assertEquals("Jan 17 is still IN_TERM (week 19)", HuelSemester.Phase.IN_TERM, lastExamDay.phase)
        assertEquals("Jan 17 is week 19", 19, lastExamDay.displayWeek)

        val winterBreakStart = HuelSemester.status(
            weekOneStart = term1Start,
            totalWeeks = 19,
            today = LocalDate.of(2027, 1, 18),
            needsConfirmation = false,
        )
        assertEquals("Jan 18 enters VACATION", HuelSemester.Phase.VACATION, winterBreakStart.phase)

        // 衬线大标题回归原版 FontWeight.Medium（避免单字重 HarmonySans 的 SemiBold 误加粗衬线体）
        val serifTypo = com.huelpocket.app.ui.theme.appTypography(serifHeadlines = true)
        assertEquals(
            "Serif titleLarge must preserve original Medium weight",
            androidx.compose.ui.text.font.FontWeight.Medium,
            serifTypo.titleLarge.fontWeight,
        )
        assertEquals(
            "Serif headlineLarge must preserve original Medium weight",
            androidx.compose.ui.text.font.FontWeight.Medium,
            serifTypo.headlineLarge.fontWeight,
        )
    }

    @Test
    fun examParsingMergingUnitMappingAndReminders_workEndToEnd() {
        val parsed = parseZhengFangExamTime("2027-01-02(09:00-11:00)")
        assertNotNull("Standard ZhengFang exam time must parse", parsed)
        assertEquals("2027-01-02", parsed!!.examDate)
        assertEquals("09:00", parsed.startTime)
        assertEquals("11:00", parsed.endTime)

        val easExam = ExamItem(
            id = "eas_1",
            semesterId = 101,
            courseName = "高等数学",
            examDate = "2027-01-02",
            startTime = "09:00",
            endTime = "11:00",
            location = "博学楼 302",
            seatNo = "18",
            source = ExamItem.SOURCE_EAS,
            remindEnabled = true,
            remindLeadMinutes = 60,
        )
        val manualExam = ExamItem(
            id = "manual_1",
            semesterId = 101,
            courseName = "英语四级",
            examDate = "2027-01-03",
            startTime = "09:00",
            endTime = "11:20",
            location = "慎思楼 101",
            seatNo = "05",
            source = ExamItem.SOURCE_MANUAL,
        )

        // 防清空保护：教务返回空表时，本地已同步与手动考试全部保留
        val protected = mergeSyncedEasExams(listOf(easExam, manualExam), 101, emptyList())
        assertEquals("Empty EAS response must never wipe local exams", 2, protected.size)

        // 周次与节次映射
        assertEquals("2027-01-02 falls in week 17", 17, examWeekIndex(easExam, LocalDate.of(2026, 9, 7)))
        val periods = listOf(
            Period(1, "第1节", 8 * 60, 8 * 60 + 45, "上午", 1),
            Period(2, "第2节", 8 * 60 + 55, 9 * 60 + 40, "上午", 1),
            Period(3, "第3节", 10 * 60 + 10, 10 * 60 + 55, "上午", 1),
            Period(4, "第4节", 11 * 60 + 5, 11 * 60 + 50, "上午", 1),
        )
        assertEquals("09:00-11:00 overlaps periods 2..3", 2 to 3, mapExamToUnitRange(easExam, periods))

        // 考前提醒排程 + 关键信息文案 + 实况胶囊短字
        val zone = ZoneId.of("Asia/Shanghai")
        val nowMs = LocalDate.of(2027, 1, 1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val plans = ExamReminderPlanner.planUpcomingExamReminders(listOf(easExam), nowMs, zone)
        assertEquals("Should schedule 1 upcoming exam reminder", 1, plans.size)
        val (title, body, chip) = ExamReminderPlanner.formatExamReminderNotification(plans.first())
        assertEquals("09:00 考试 · 高等数学", title)
        assertTrue("Body must include lead, room, and seat", body.contains("60 分钟后开考") && body.contains("博学楼 302") && body.contains("18座"))
        assertTrue("Live chip text must stay concise <= 16 chars", chip.length <= 16 && chip.contains("09:00"))
        assertTrue("Chip formatter trims long text safely", LiveActivityNotifications.formatShortChipText("考", "09:00", "博学楼A座302教室").length <= 16)

        // ICS 导出包含考试事件
        val ics = CourseIcsExporter.build(
            semester = sem(101, 2026, 1),
            sessions = emptyList(),
            periods = periods,
            weekOneStart = LocalDate.of(2026, 9, 7),
            exams = listOf(easExam),
        )
        assertTrue("ICS export must contain [考试] event", ics.text.contains("[考试] 高等数学") && ics.text.contains("18座"))
    }

    @Test
    fun pastCourseAndExamDimming_matchesTimeAndPhaseBoundaries() {
        // 第 17 周周四 13:45（825 分钟）
        val nowMin = 13 * 60 + 45
        assertTrue(
            "Past week course must be dimmed",
            isCourseSessionPast(10, 5, 17 * 60, realWeek = 17, todayWeekday = 4, nowMin = nowMin, weekPhase = HuelSemester.Phase.IN_TERM),
        )
        assertTrue(
            "Earlier weekday in current week must be dimmed",
            isCourseSessionPast(17, 3, 21 * 60, realWeek = 17, todayWeekday = 4, nowMin = nowMin, weekPhase = HuelSemester.Phase.IN_TERM),
        )
        assertTrue(
            "Today morning finished course must be dimmed",
            isCourseSessionPast(17, 4, 9 * 60 + 40, realWeek = 17, todayWeekday = 4, nowMin = nowMin, weekPhase = HuelSemester.Phase.IN_TERM),
        )
        assertTrue(
            "Today afternoon upcoming course must stay bright",
            !isCourseSessionPast(17, 4, 15 * 60 + 40, realWeek = 17, todayWeekday = 4, nowMin = nowMin, weekPhase = HuelSemester.Phase.IN_TERM),
        )
        assertTrue(
            "Future term BEFORE_START courses must never be dimmed",
            !isCourseSessionPast(1, 1, 9 * 60 + 40, realWeek = 1, todayWeekday = 4, nowMin = nowMin, weekPhase = HuelSemester.Phase.BEFORE_START),
        )
        assertTrue(
            "VACATION semester courses are all finished and dimmed",
            isCourseSessionPast(19, 5, 17 * 60, realWeek = null, todayWeekday = 4, nowMin = nowMin, weekPhase = HuelSemester.Phase.VACATION),
        )
        val endedExam = ExamItem(
            id = "e_past",
            semesterId = 101,
            courseName = "高等数学",
            examDate = "2026-12-31",
            startTime = "09:00",
            endTime = "11:00",
        )
        val futureExam = endedExam.copy(id = "e_next", startTime = "14:00", endTime = "16:00")
        assertTrue("Ended exam today must be dimmed", isExamPast(endedExam, LocalDate.of(2026, 12, 31), nowMin))
        assertTrue("Upcoming exam today must stay bright", !isExamPast(futureExam, LocalDate.of(2026, 12, 31), nowMin))
    }
}
