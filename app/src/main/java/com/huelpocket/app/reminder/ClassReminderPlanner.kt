package com.huelpocket.app.reminder

import com.huelpocket.app.domain.Period
import com.huelpocket.app.domain.Session
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 「上课前提醒」的提前分钟数快捷选项（设置页的 5 个 Pill 就取这个顺序）。
 *
 * 合法区间是 5..60（见 [planNextClassReminder]），快捷项只是常用档位，
 * 用户从旧版本/异常输入拿到的值一律夹紧后使用。
 */
val CLASS_REMINDER_LEAD_OPTIONS: List<Int> = listOf(5, 10, 15, 20, 30)

/** 提前分钟数的合法下限（分钟） */
const val CLASS_REMINDER_MIN_LEAD = 5

/** 提前分钟数的合法上限（分钟） */
const val CLASS_REMINDER_MAX_LEAD = 60

/** 一次提醒里的单节课 */
data class ClassReminderItem(
    val courseName: String,
    val room: String,
    val startEpochMillis: Long,
    val triggerEpochMillis: Long,
    val leadMinutes: Int,
)

/** 同一触发时刻的一批课（并列多节时合并成一条通知，不要连弹好几条） */
data class ClassReminderBatch(
    val triggerEpochMillis: Long,
    val startEpochMillis: Long,
    val leadMinutes: Int,
    val items: List<ClassReminderItem>,
)

/**
 * 「下一节课该什么时候提醒」的纯逻辑。
 *
 * 刻意做成零 Android 依赖：闹钟排程、通知文案都只是它的下游，
 * 所以触发时刻、跨天查找、并列合并这些最容易算错的部分全部能被单测覆盖。
 */
object ClassReminderPlanner {

    /**
     * 从 [nowMillis] 起往后找最近一次该响的上课提醒。
     *
     * 规则：
     * - [enabled] = false 直接返回 null（关掉开关就该一条都没有）；
     * - 提前分钟数夹紧到 5..60；
     * - 逐天（含今天，共 `lookaheadDays + 1` 天）按 `session.startUnit` 查节次表取上课时刻，
     *   节次缺失 / 时间非法（不在 0..1439）一律安全跳过，绝不让一节课把整批算崩；
     * - 只保留**触发时刻仍在未来**的项（已经过了提前量的课不再提醒）；
     * - 同一天同一时刻同一「课名 + 地点」去重（教务同一节课可能有多条记录）；
     * - 取最早的触发时刻，把所有同一时刻的课合成一个 [ClassReminderBatch]。
     *
     * @param sessionsForDate 某一天有哪些课（生产实现是 `TodayTimetable.sessionsOn`）
     */
    fun planNextClassReminder(
        nowMillis: Long,
        leadMinutes: Int,
        enabled: Boolean,
        zoneId: ZoneId,
        periodsByIndex: Map<Int, Period>,
        sessionsForDate: (LocalDate) -> List<Session>,
        lookaheadDays: Int = 7,
    ): ClassReminderBatch? = planUpcomingClassReminders(
        nowMillis = nowMillis,
        leadMinutes = leadMinutes,
        enabled = enabled,
        zoneId = zoneId,
        periodsByIndex = periodsByIndex,
        sessionsForDate = sessionsForDate,
        lookaheadDays = lookaheadDays,
        maxBatches = 1,
    ).firstOrNull()

    /**
     * 从 [nowMillis] 起往后找出最多 [maxBatches] 批即将到来的上课提醒（按触发时刻升序）。
     *
     * 为什么一次排多批而不是只排「下一节」：
     * 单闹钟接力链路存在单点故障——一旦某次后台唤醒接力被 ROM 杀掉或竞态中断，
     * 后续整周课程都会失声。一次把接下来多批课程都放进系统 AlarmManager，
     * 即使某次接力失败，当天下午和明天的闹钟依然会准时响起。
     */
    fun planUpcomingClassReminders(
        nowMillis: Long,
        leadMinutes: Int,
        enabled: Boolean,
        zoneId: ZoneId,
        periodsByIndex: Map<Int, Period>,
        sessionsForDate: (LocalDate) -> List<Session>,
        lookaheadDays: Int = 7,
        maxBatches: Int = 5,
    ): List<ClassReminderBatch> {
        if (!enabled || maxBatches <= 0) return emptyList()
        val lead = leadMinutes.coerceIn(CLASS_REMINDER_MIN_LEAD, CLASS_REMINDER_MAX_LEAD)
        val startDate = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val days = lookaheadDays.coerceAtLeast(0)
        val candidates = ArrayList<ClassReminderItem>()

        for (offset in 0..days) {
            val date = startDate.plusDays(offset.toLong())
            val sessions = runCatching { sessionsForDate(date) }.getOrElse { emptyList() }
            if (sessions.isEmpty()) continue
            val items = sessions.mapNotNull { session ->
                val period = periodsByIndex[session.startUnit] ?: return@mapNotNull null
                if (period.startTime !in 0 until MINUTES_PER_DAY) return@mapNotNull null
                val startEpochMillis = date
                    .atTime(period.startTime / 60, period.startTime % 60)
                    .atZone(zoneId)
                    .toInstant()
                    .toEpochMilli()
                val triggerEpochMillis = startEpochMillis - lead * 60_000L
                if (triggerEpochMillis <= nowMillis) return@mapNotNull null
                ClassReminderItem(
                    courseName = session.courseName,
                    room = session.roomText.orEmpty(),
                    startEpochMillis = startEpochMillis,
                    triggerEpochMillis = triggerEpochMillis,
                    leadMinutes = lead,
                )
            }.distinctBy { Triple(it.courseName, it.room, it.startEpochMillis) }
            candidates += items
        }

        if (candidates.isEmpty()) return emptyList()
        return candidates
            .groupBy { it.triggerEpochMillis }
            .entries
            .sortedBy { it.key }
            .take(maxBatches)
            .map { (triggerAt, group) ->
                val sorted = group.sortedWith(compareBy({ it.startEpochMillis }, { it.courseName }))
                ClassReminderBatch(
                    triggerEpochMillis = triggerAt,
                    startEpochMillis = sorted.first().startEpochMillis,
                    leadMinutes = lead,
                    items = sorted,
                )
            }
    }

    /**
     * 通知的 (title, body)。
     *
     * 单节：title 只写「X 分钟后上课」，body 写「课名 · 地点」——锁屏预览一行就能看全
     * 课名和教室，不用展开通知。
     * 多节并列：title 写节数，body 用「；」把各节串起来（每节仍是「课名 · 地点」）。
     */
    fun formatClassReminderNotification(batch: ClassReminderBatch): Pair<String, String> {
        val lead = batch.leadMinutes
        if (batch.items.size <= 1) {
            val item = batch.items.firstOrNull()
                ?: return "${lead} 分钟后上课" to ""
            val body = if (item.room.isNotBlank()) "${item.courseName} · ${item.room}" else item.courseName
            return "${lead} 分钟后上课" to body
        }
        val title = "${lead} 分钟后有 ${batch.items.size} 节课程"
        val body = batch.items.joinToString("；") { item ->
            if (item.room.isNotBlank()) "${item.courseName} · ${item.room}" else item.courseName
        }
        return title to body
    }

    private const val MINUTES_PER_DAY = 1440
}
