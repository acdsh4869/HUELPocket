package com.huelpocket.app.reminder

import com.huelpocket.app.domain.Period
import com.huelpocket.app.domain.Session
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「下一节课什么时候提醒」的纯逻辑单测。
 *
 * 这块最容易算错也最难在真机上复现：跨天/跨周查找、已过触发点要跳过、
 * 并列多节要合并成一条通知。全部用固定时区 + 固定日期，避免跑测试的机器时区影响结果。
 */
class ClassReminderPlannerTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    /** 2026-03-02 是周一 */
    private val monday: LocalDate = LocalDate.of(2026, 3, 2)

    /** 节次表：1=08:00 2=08:55 3=10:00 4=10:55 5=14:00 */
    private val periods: Map<Int, Period> = listOf(
        period(1, 8 * 60),
        period(2, 8 * 60 + 55),
        period(3, 10 * 60),
        period(4, 10 * 60 + 55),
        period(5, 14 * 60),
    ).associateBy { it.indexNo }

    @Test
    fun `lead minutes decide the trigger time`() {
        val date = monday
        val sessions = mapOf(date to listOf(session("高等数学", "A101", startUnit = 1)))
        // 07:00 出发，三档提前量都还没过触发点
        val now = millisAt(date, 7 * 60)

        val lead5 = plan(now, 5, sessions)
        assertNotNull("提前 5 分钟应能排到提醒", lead5)
        assertEquals(
            "提前 5 分钟 = 08:00 前 5 分钟",
            millisAt(date, 7 * 60 + 55),
            lead5!!.triggerEpochMillis,
        )

        val lead15 = plan(now, 15, sessions)
        assertNotNull("提前 15 分钟应能排到提醒", lead15)
        assertEquals(
            "提前 15 分钟 = 07:45",
            millisAt(date, 7 * 60 + 45),
            lead15!!.triggerEpochMillis,
        )

        val lead30 = plan(now, 30, sessions)
        assertNotNull("提前 30 分钟应能排到提醒", lead30)
        assertEquals(
            "提前 30 分钟 = 07:30",
            millisAt(date, 7 * 60 + 30),
            lead30!!.triggerEpochMillis,
        )
        assertEquals("批次里的提前量应原样带出", 30, lead30.leadMinutes)
    }

    @Test
    fun `already passed trigger points on the same day are skipped`() {
        val date = monday
        val sessions = mapOf(
            date to listOf(
                session("高等数学", "A101", startUnit = 1),   // 08:00，07:45 该响
                session("大学物理", "B202", startUnit = 2),   // 08:55，08:40 该响
            ),
        )
        // 07:50：第一节的触发点（07:45）已经过去，只剩第二节
        val batch = plan(millisAt(date, 7 * 60 + 50), 15, sessions)
        assertNotNull("应排到当天第二节", batch)
        assertEquals(
            "已过触发点的第一节必须跳过，落在第二节的触发时刻",
            millisAt(date, 8 * 60 + 40),
            batch!!.triggerEpochMillis,
        )
        assertEquals("只应剩一节课", 1, batch.items.size)
        assertEquals("剩下的应是大学物理", "大学物理", batch.items.first().courseName)
    }

    @Test
    fun `looks ahead across days and weeks within the window`() {
        // 周六晚上 20:00，最近的课在下周一（2 天后）
        val saturday = monday.plusDays(5)
        val nextMonday = monday.plusDays(7)
        val sessions = mapOf(nextMonday to listOf(session("线性代数", "C303", startUnit = 1)))

        val batch = plan(millisAt(saturday, 20 * 60), 15, sessions)
        assertNotNull("跨周末应能找到下周一的课", batch)
        assertEquals(
            "触发时刻应落在下周一 07:45",
            millisAt(nextMonday, 7 * 60 + 45),
            batch!!.triggerEpochMillis,
        )

        // 窗口边界：第 7 天（含）能找到，第 8 天找不到
        val atDay7 = plan(
            millisAt(monday, 0),
            15,
            mapOf(monday.plusDays(7) to listOf(session("边界课", "D1", startUnit = 1))),
        )
        assertNotNull("第 7 天的课仍在查找窗口内", atDay7)

        val atDay8 = plan(
            millisAt(monday, 0),
            15,
            mapOf(monday.plusDays(8) to listOf(session("窗外课", "D2", startUnit = 1))),
        )
        assertNull("第 8 天超出 7 天窗口，应返回 null", atDay8)
    }

    @Test
    fun `classes starting at the same time merge into one batch`() {
        val date = monday
        val sessions = mapOf(
            date to listOf(
                session("高等数学", "A101", startUnit = 3),
                session("大学物理", "B202", startUnit = 3),
            ),
        )
        val batch = plan(millisAt(date, 9 * 60), 15, sessions)
        assertNotNull("并列两节应合并成一个批次", batch)
        assertEquals("两节课都要在批次里", 2, batch!!.items.size)
        assertEquals("合并后仍是一个触发时刻", 1, batch.items.map { it.triggerEpochMillis }.distinct().size)

        val (title, body) = ClassReminderPlanner.formatClassReminderNotification(batch)
        assertEquals("多节并列时标题含开课时刻与项数", "10:00 有 2 项安排", title)
        assertTrue("正文应包含第一节的课名与地点", body.contains("高等数学（A101）"))
        assertTrue("正文应包含第二节的课名与地点", body.contains("大学物理（B202）"))
        assertTrue("正文用「；」串联各节", body.contains("；"))
    }

    @Test
    fun `single class notification writes name and room in the body`() {
        val date = monday
        val sessions = mapOf(date to listOf(session("高等数学", "A101", startUnit = 1)))
        val batch = plan(millisAt(date, 7 * 60), 15, sessions)!!

        val (title, body) = ClassReminderPlanner.formatClassReminderNotification(batch)
        assertEquals("单节标题含开课时刻与课名", "08:00 上课 · 高等数学", title)
        assertEquals("单节正文含提前量、地点与节次", "15 分钟后 · A101 · 第 1 节", body)
    }

    @Test
    fun `notification omits the separator when there is no room`() {
        val date = monday
        val sessions = mapOf(date to listOf(session("体育", "", startUnit = 1)))
        val batch = plan(millisAt(date, 7 * 60), 10, sessions)!!

        val (title, body) = ClassReminderPlanner.formatClassReminderNotification(batch)
        assertEquals("标题含时刻与课名", "08:00 上课 · 体育", title)
        assertEquals("没有地点时不该留空分隔符", "10 分钟后 · 第 1 节", body)
    }

    @Test
    fun `returns null when there is no class in the window`() {
        val batch = plan(millisAt(monday, 6 * 60), 15, emptyMap())
        assertNull("7 天内一节课都没有就该返回 null", batch)
    }

    @Test
    fun `sessions with a missing period are skipped without breaking the batch`() {
        val date = monday
        val sessions = mapOf(
            date to listOf(
                // 第 9 节不在节次表里（用户删过/没配）→ 跳过，但同一批里的其它课要正常算
                session("神秘课程", "Z999", startUnit = 9),
                session("大学物理", "B202", startUnit = 3),
            ),
        )
        val batch = plan(millisAt(date, 9 * 60), 15, sessions)
        assertNotNull("缺失节次不该让整批算崩", batch)
        assertEquals("只剩能算出时间的课", 1, batch!!.items.size)
        assertEquals("留下的应是大学物理", "大学物理", batch.items.first().courseName)
    }

    @Test
    fun `disabled switch produces no reminder at all`() {
        val date = monday
        val sessions = mapOf(date to listOf(session("高等数学", "A101", startUnit = 1)))
        val batch = ClassReminderPlanner.planNextClassReminder(
            nowMillis = millisAt(date, 7 * 60),
            leadMinutes = 15,
            enabled = false,
            zoneId = zone,
            periodsByIndex = periods,
            sessionsForDate = { sessions[it].orEmpty() },
        )
        assertNull("开关关掉时一条提醒都不该有", batch)
    }

    @Test
    fun `duplicate rows of the same class collapse into one item`() {
        val date = monday
        val sessions = mapOf(
            date to listOf(
                session("高等数学", "A101", startUnit = 1),
                // 教务同一节课给两条记录（不同 source/日期字段）：不该弹两条通知
                session("高等数学", "A101", startUnit = 1),
            ),
        )
        val batch = plan(millisAt(date, 7 * 60), 15, sessions)!!
        assertEquals("同课名 + 同地点 + 同时刻应去重", 1, batch.items.size)
    }

    @Test
    fun `lead minutes outside the legal range are clamped`() {
        val date = monday
        val sessions = mapOf(date to listOf(session("高等数学", "A101", startUnit = 3)))

        val tooSmall = plan(millisAt(date, 9 * 60), 0, sessions)!!
        assertEquals(
            "过小的提前量夹紧到 5 分钟",
            5,
            tooSmall.leadMinutes,
        )
        assertEquals(
            "夹紧后触发时刻 = 10:00 前 5 分钟",
            millisAt(date, 9 * 60 + 55),
            tooSmall.triggerEpochMillis,
        )

        val tooLarge = plan(millisAt(date, 8 * 60), 999, sessions)!!
        assertEquals("过大的提前量夹紧到 60 分钟", 60, tooLarge.leadMinutes)
    }

    // ── 周日（weekday = 7）───────────────────────────────────────────────

    @Test
    fun `周日课程能排到提醒并给出正确文案`() {
        // 2026-03-08 是周日
        val sunday = LocalDate.of(2026, 3, 8)
        assertEquals("夹具日期必须是周日", DayOfWeek.SUNDAY, sunday.dayOfWeek)
        assertEquals("ISO 周日 = 7", 7, sunday.dayOfWeek.value)

        val sessions = mapOf(
            sunday to listOf(session("周日补课", "南3 101", startUnit = 1, weekday = 7)),
        )
        // 周日 07:00 出发，提前 15 分钟 → 07:45 触发
        val batch = plan(millisAt(sunday, 7 * 60), 15, sessions)
        assertNotNull("周日有课必须能排到提醒", batch)
        assertEquals(
            "周日提醒触发时刻 = 08:00 前 15 分钟",
            millisAt(sunday, 7 * 60 + 45),
            batch!!.triggerEpochMillis,
        )
        assertEquals("周日提醒只含 1 节", 1, batch.items.size)

        val item = batch.items.first()
        assertEquals("周日课名完整命中", "周日补课", item.courseName)
        assertEquals("周日教室完整命中", "南3 101", item.room)
        assertEquals("周日上课时刻 = 08:00", millisAt(sunday, 8 * 60), item.startEpochMillis)

        val (title, body) = ClassReminderPlanner.formatClassReminderNotification(batch)
        assertEquals("单节通知标题", "08:00 上课 · 周日补课", title)
        assertEquals("单节通知正文", "15 分钟后 · 南3 101 · 第 1 节", body)
    }

    @Test
    fun `周日课程从周六晚上往后找也能命中`() {
        // 周六 22:00 出发，往后找 7 天：周日的课必须被找到（跨天查找不能漏周末）
        val saturday = LocalDate.of(2026, 3, 7)
        assertEquals("夹具日期必须是周六", DayOfWeek.SATURDAY, saturday.dayOfWeek)
        val sunday = saturday.plusDays(1)
        val sessions = mapOf(
            sunday to listOf(session("周日补课", "南3 101", startUnit = 1, weekday = 7)),
        )
        val batch = plan(millisAt(saturday, 22 * 60), 30, sessions)
        assertNotNull("跨天查找应命中周日课程", batch)
        assertEquals(
            "周日 08:00 前 30 分钟 = 周日 07:30",
            millisAt(sunday, 7 * 60 + 30),
            batch!!.triggerEpochMillis,
        )
    }

    @Test
    fun `planUpcomingClassReminders schedules multiple upcoming days in order and respects maxBatches`() {
        val tuesday = monday.plusDays(1)
        val wednesday = monday.plusDays(2)
        val sessions = mapOf(
            monday to listOf(
                session("高等数学", "A101", startUnit = 3, weekday = 1),   // 周一 10:00 → 09:40
                session("大学英语", "B201", startUnit = 5, weekday = 1),   // 周一 14:00 → 13:40
            ),
            tuesday to listOf(
                session("数据结构", "C301", startUnit = 1, weekday = 2),   // 周二 08:00 → 07:40
                session("计算机网络", "C302", startUnit = 1, weekday = 2), // 周二 08:00 并列合并
            ),
            wednesday to listOf(
                session("操作系统", "D401", startUnit = 3, weekday = 3),   // 周三 10:00 → 09:40
            ),
        )
        val batches = ClassReminderPlanner.planUpcomingClassReminders(
            nowMillis = millisAt(monday, 9 * 60),
            leadMinutes = 20,
            enabled = true,
            zoneId = zone,
            periodsByIndex = periods,
            sessionsForDate = { sessions[it].orEmpty() },
            maxBatches = 3,
        )
        assertEquals("应按上限返回 3 批提醒", 3, batches.size)
        assertEquals("第 1 批应是周一 09:40", millisAt(monday, 9 * 60 + 40), batches[0].triggerEpochMillis)
        assertEquals("第 2 批应是周一 13:40", millisAt(monday, 13 * 60 + 40), batches[1].triggerEpochMillis)
        assertEquals("第 3 批应是周二 07:40", millisAt(tuesday, 7 * 60 + 40), batches[2].triggerEpochMillis)
        assertEquals("周二并列两节应合并到同一批", 2, batches[2].items.size)

        val disabled = ClassReminderPlanner.planUpcomingClassReminders(
            nowMillis = millisAt(monday, 9 * 60),
            leadMinutes = 20,
            enabled = false,
            zoneId = zone,
            periodsByIndex = periods,
            sessionsForDate = { sessions[it].orEmpty() },
            maxBatches = 5,
        )
        assertTrue("开关关闭时应返回空列表", disabled.isEmpty())
    }

    // ── 工具 ────────────────────────────────────────────────────────────

    private fun plan(
        nowMillis: Long,
        leadMinutes: Int,
        sessionsByDate: Map<LocalDate, List<Session>>,
    ): ClassReminderBatch? = ClassReminderPlanner.planNextClassReminder(
        nowMillis = nowMillis,
        leadMinutes = leadMinutes,
        enabled = true,
        zoneId = zone,
        periodsByIndex = periods,
        sessionsForDate = { sessionsByDate[it].orEmpty() },
    )

    /** 某天某分钟（自 0 点起）对应的本地时刻 */
    private fun millisAt(date: LocalDate, minuteOfDay: Int): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli() + minuteOfDay * 60_000L

    private fun period(index: Int, startMinute: Int) = Period(
        indexNo = index,
        nameZh = "第${index}节",
        startTime = startMinute,
        endTime = startMinute + 45,
        dayPart = "MORNING",
        segmentIndex = 1,
    )

    private fun session(
        name: String,
        room: String,
        startUnit: Int,
        weekday: Int = 1,
    ) = Session(
        id = "id-$name-$startUnit-$room",
        semesterId = 1,
        source = "eas",
        courseCode = "code-$name",
        courseName = name,
        weekIndex = 1,
        weekday = weekday,
        startUnit = startUnit,
        endUnit = startUnit,
        date = null,
        startTime = null,
        endTime = null,
        teacherName = null,
        roomText = room,
        campusText = null,
        color = null,
    )
}
