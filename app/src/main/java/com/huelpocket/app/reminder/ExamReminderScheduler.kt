package com.huelpocket.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.ExamItem
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 单次即将触发的考前提醒计划（纯数据，可单测） */
data class ExamReminderPlan(
    val examId: String,
    val courseName: String,
    val startClock: String,
    val locationSummary: String,
    val shortPlace: String,
    val startEpochMillis: Long,
    val triggerEpochMillis: Long,
    val leadMinutes: Int,
)

/**
 * 考前提醒纯逻辑（零 Android 依赖，便于单测）。
 */
object ExamReminderPlanner {

    fun planUpcomingExamReminders(
        exams: List<ExamItem>,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        maxPlans: Int = 5,
    ): List<ExamReminderPlan> {
        if (exams.isEmpty() || maxPlans <= 0) return emptyList()
        return exams
            .asSequence()
            .filter { it.remindEnabled }
            .mapNotNull { exam ->
                val startMs = exam.startEpochMillis(zoneId) ?: return@mapNotNull null
                val lead = exam.remindLeadMinutes.coerceIn(10, 180)
                val triggerMs = startMs - lead * 60_000L
                if (triggerMs <= nowMillis) return@mapNotNull null
                ExamReminderPlan(
                    examId = exam.id,
                    courseName = exam.courseName.trim(),
                    startClock = exam.startTime.trim(),
                    locationSummary = exam.locationSummary(),
                    shortPlace = exam.location.trim().ifBlank { exam.formattedSeat() },
                    startEpochMillis = startMs,
                    triggerEpochMillis = triggerMs,
                    leadMinutes = lead,
                )
            }
            .sortedWith(compareBy({ it.triggerEpochMillis }, { it.startEpochMillis }, { it.courseName }))
            .take(maxPlans)
            .toList()
    }

    /** 考前提醒标题、正文与实况胶囊短文案（一眼看清开考时刻 + 科目 + 考场/座位） */
    fun formatExamReminderNotification(plan: ExamReminderPlan): Triple<String, String, String> {
        val clock = plan.startClock.ifBlank { "即将" }
        val title = "$clock 考试 · ${plan.courseName}"
        val body = buildString {
            append("${plan.leadMinutes} 分钟后开考")
            if (plan.locationSummary.isNotBlank()) {
                append(" · ")
                append(plan.locationSummary)
            }
        }
        val chip = LiveActivityNotifications.formatShortChipText(
            prefix = "考",
            clockOrTimer = plan.startClock,
            place = plan.shortPlace.ifBlank { plan.courseName },
        )
        return Triple(title, body, chip)
    }
}

/**
 * 考前提醒闹钟排程器（独立槽位 4321..4325，绝不与上课 4301/4311..4314 或洗衣 4302/4303 冲突）。
 */
object ExamReminderScheduler {

    private const val TAG = "ExamReminder"
    private val ALARM_REQUEST_CODES = intArrayOf(4321, 4322, 4323, 4324, 4325)

    const val ACTION_EXAM_REMINDER = "com.huelpocket.app.action.EXAM_REMINDER"
    const val EXTRA_EXAM_ID = "exam_reminder_id"
    const val EXTRA_TITLE = "exam_reminder_title"
    const val EXTRA_BODY = "exam_reminder_body"
    const val EXTRA_CHIP = "exam_reminder_chip"
    const val EXTRA_START_AT = "exam_reminder_start_at"
    const val EXTRA_TRIGGER_AT = "exam_reminder_trigger_at"

    private val mutex = Mutex()
    private val exceptionHandler = CoroutineExceptionHandler { _, t ->
        Log.w(TAG, "ExamReminderScheduler background failed", t)
    }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        ALARM_REQUEST_CODES.forEach { code -> cancelSlot(appContext, am, code) }
    }

    private fun cancelSlot(appContext: Context, am: AlarmManager, requestCode: Int) {
        val existing = runCatching {
            PendingIntent.getBroadcast(
                appContext,
                requestCode,
                Intent(appContext, ExamReminderReceiver::class.java).setAction(ACTION_EXAM_REMINDER),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull() ?: return
        runCatching { am.cancel(existing) }
        runCatching { existing.cancel() }
    }

    suspend fun reschedule(context: Context, nowMillis: Long = System.currentTimeMillis()) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val appContext = context.applicationContext
                val exams = try {
                    AppGraph.examScheduleStore.all()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "reschedule skipped: failed to read exams", e)
                    return@withLock
                }
                val plans = ExamReminderPlanner.planUpcomingExamReminders(
                    exams = exams,
                    nowMillis = nowMillis,
                    zoneId = ZoneId.systemDefault(),
                    maxPlans = ALARM_REQUEST_CODES.size,
                )
                val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    ?: return@withLock
                if (plans.isEmpty()) {
                    cancel(appContext)
                    return@withLock
                }
                val showIntent = com.huelpocket.app.ui.widget.Widgets.openApp(
                    appContext,
                    com.huelpocket.app.ui.nav.AppRoutes.SCHEDULE,
                )
                plans.forEachIndexed { idx, plan ->
                    val code = ALARM_REQUEST_CODES[idx]
                    val (title, body, chip) = ExamReminderPlanner.formatExamReminderNotification(plan)
                    val pi = request(appContext, code, plan, title, body, chip)
                    ReminderNotifications.scheduleAlarmSafely(
                        context = appContext,
                        triggerAtMillis = plan.triggerEpochMillis,
                        pendingIntent = pi,
                        showIntent = showIntent,
                    )
                }
                for (idx in plans.size until ALARM_REQUEST_CODES.size) {
                    cancelSlot(appContext, am, ALARM_REQUEST_CODES[idx])
                }
            }
        }

    fun rescheduleAsync(context: Context) {
        val appContext = context.applicationContext
        ioScope.launch {
            try {
                reschedule(appContext)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "rescheduleAsync failed", e)
            }
        }
    }

    private fun request(
        context: Context,
        requestCode: Int,
        plan: ExamReminderPlan,
        title: String,
        body: String,
        chip: String,
    ): PendingIntent {
        val intent = Intent(context, ExamReminderReceiver::class.java)
            .setAction(ACTION_EXAM_REMINDER)
            .putExtra(EXTRA_EXAM_ID, plan.examId)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_BODY, body)
            .putExtra(EXTRA_CHIP, chip)
            .putExtra(EXTRA_START_AT, plan.startEpochMillis)
            .putExtra(EXTRA_TRIGGER_AT, plan.triggerEpochMillis)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
