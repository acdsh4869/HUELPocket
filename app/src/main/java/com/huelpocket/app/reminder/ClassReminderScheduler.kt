package com.huelpocket.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.repo.TodayTimetable
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 上课提醒的闹钟排程。
 *
 * 只维护**一个**闹钟（下一次该响的那一批课）：响过之后由 [ClassReminderReceiver]
 * 接力预约下一节，所以永远不需要为整学期排一堆闹钟，也不会因为课表变化留下孤儿闹钟。
 */
object ClassReminderScheduler {

    /** PendingIntent 的固定 requestCode（与洗衣提醒的 4302 分开，两者互不覆盖） */
    const val REQUEST_CLASS_REMINDER = 4301

    const val ACTION_CLASS_REMINDER = "com.huelpocket.app.action.CLASS_REMINDER"

    const val EXTRA_TITLE = "class_reminder_title"
    const val EXTRA_BODY = "class_reminder_body"
    const val EXTRA_TRIGGER_AT = "class_reminder_trigger_at"

    /** 往后看多少天找下一节课（含今天共 8 天，足够跨过周末） */
    private const val LOOKAHEAD_DAYS = 7

    /** 显式取消已排的闹钟；没有排过时什么也不做 */
    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val existing = runCatching {
            PendingIntent.getBroadcast(
                appContext,
                REQUEST_CLASS_REMINDER,
                Intent(appContext, ClassReminderReceiver::class.java).setAction(ACTION_CLASS_REMINDER),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull() ?: return
        runCatching { am.cancel(existing) }
    }

    /**
     * 重新计算并排下一次上课提醒。
     *
     * 任何一步失败（没登录、DataStore 读不出来、没有节次配置）都只是「这次不排」，
     * 绝不向上抛 —— 它被课表刷新、设置页保存、开机恢复等多处调用，抛异常会污染那些主链路。
     */
    suspend fun reschedule(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val appContext = context.applicationContext
        cancel(appContext)

        val prefs = runCatching { AppGraph.uiPrefsStore.flow.first() }.getOrNull() ?: return
        if (!prefs.classReminderEnabled) return

        val periods = runCatching { AppGraph.periodSettingsStore.periods() }
            .getOrDefault(emptyList())
            .associateBy { it.indexNo }
        if (periods.isEmpty()) return

        // 「某天有哪些课」是挂起函数，而 planner 刻意保持纯函数（零 Android 依赖、可直接单测），
        // 所以先把 8 天的课表取出来装进 map，再交给它按日期查。
        val zone = ZoneId.systemDefault()
        val today = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val sessionsByDate = HashMap<java.time.LocalDate, List<com.huelpocket.app.domain.Session>>()
        for (offset in 0..LOOKAHEAD_DAYS) {
            val date = today.plusDays(offset.toLong())
            sessionsByDate[date] = runCatching {
                TodayTimetable.sessionsOn(
                    repo = AppGraph.scheduleRepository,
                    prefs = AppGraph.uiPrefsStore,
                    date = date,
                )
            }.getOrElse { emptyList() }
        }

        val batch = runCatching {
            ClassReminderPlanner.planNextClassReminder(
                nowMillis = nowMillis,
                leadMinutes = prefs.classReminderLeadMinutes,
                enabled = true,
                zoneId = zone,
                periodsByIndex = periods,
                sessionsForDate = { date -> sessionsByDate[date].orEmpty() },
                lookaheadDays = LOOKAHEAD_DAYS,
            )
        }.getOrNull() ?: return

        val (title, body) = ClassReminderPlanner.formatClassReminderNotification(batch)
        val pi = request(appContext, batch.triggerEpochMillis, title, body)
        val showIntent = com.huelpocket.app.ui.widget.Widgets.openApp(
            appContext,
            com.huelpocket.app.ui.nav.AppRoutes.SCHEDULE,
        )
        ReminderNotifications.scheduleAlarmSafely(
            context = appContext,
            triggerAtMillis = batch.triggerEpochMillis,
            pendingIntent = pi,
            showIntent = showIntent,
        )
    }

    /**
     * 非 suspend 场景（ViewModel 的普通回调、Composable 里的点击）用的轻量触发。
     *
     * 用 IO 作用域是因为里面要读 DataStore 与 Room；结果没人等，失败静默。
     */
    fun rescheduleAsync(context: Context) {
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { reschedule(appContext) }
        }
    }

    /** 带最新文案的 PendingIntent（extras 会被下次排程覆盖，这正是我们要的） */
    private fun request(
        context: Context,
        triggerAtMillis: Long,
        title: String,
        body: String,
    ): PendingIntent {
        val intent = Intent(context, ClassReminderReceiver::class.java)
            .setAction(ACTION_CLASS_REMINDER)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_BODY, body)
            .putExtra(EXTRA_TRIGGER_AT, triggerAtMillis)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CLASS_REMINDER,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
