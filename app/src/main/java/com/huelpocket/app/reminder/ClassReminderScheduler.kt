package com.huelpocket.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.repo.TodayTimetable
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 上课提醒的闹钟排程。
 *
 * 同时在系统 AlarmManager 中维护最多 [ALARM_REQUEST_CODES]（5 批）即将到来的课程闹钟，
 * 并用 [rescheduleMutex] 串行化重排、先算后写（避免冷启动竞态把刚排好的闹钟误取消，
 * 也避免单闹钟接力一旦失败就整周失声）。
 */
object ClassReminderScheduler {

    private const val TAG = "ClassReminder"

    /** 主槽位固定 requestCode（兼容旧版本已存在的 PendingIntent） */
    const val REQUEST_CLASS_REMINDER = 4301

    /**
     * 最多预排 5 批即将到来的上课提醒（避开洗衣提醒的 4302 / 4303）。
     * 即使某次后台唤醒接力被 ROM 杀掉，当天剩余与明后天的课依然已在系统闹钟队列中。
     */
    private val ALARM_REQUEST_CODES = intArrayOf(
        REQUEST_CLASS_REMINDER,
        4311,
        4312,
        4313,
        4314,
    )

    const val ACTION_CLASS_REMINDER = "com.huelpocket.app.action.CLASS_REMINDER"

    const val EXTRA_TITLE = "class_reminder_title"
    const val EXTRA_BODY = "class_reminder_body"
    const val EXTRA_SHORT_CHIP = "class_reminder_short_chip"
    const val EXTRA_START_AT = "class_reminder_start_at"
    const val EXTRA_TRIGGER_AT = "class_reminder_trigger_at"

    /** 往后看多少天找下一节课（含今天共 8 天，足够跨过周末） */
    private const val LOOKAHEAD_DAYS = 7

    /** 串行化重排，防止 Application.onCreate 与 BroadcastReceiver 并发 cancel/schedule 竞态 */
    private val rescheduleMutex = Mutex()

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "ClassReminderScheduler background coroutine failed", throwable)
    }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    /** 显式取消全部已排的上课提醒闹钟；没有排过时什么也不做 */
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
                Intent(appContext, ClassReminderReceiver::class.java).setAction(ACTION_CLASS_REMINDER),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull() ?: return
        runCatching { am.cancel(existing) }
        runCatching { existing.cancel() }
    }

    /**
     * 重新计算并排接下来的多批上课提醒。
     *
     * 关键保障：
     * 1. 全程在 IO 线程与 [rescheduleMutex] 内串行执行；
     * 2. **先算后改**——绝不在读取 DataStore / Room 之前调用 `cancel()`，
     *    防止中途进程被冻结或读取异常时把原本正常的闹钟清空。
     */
    suspend fun reschedule(context: Context, nowMillis: Long = System.currentTimeMillis()) =
        withContext(Dispatchers.IO) {
            rescheduleMutex.withLock {
                val appContext = context.applicationContext

                val prefs = try {
                    AppGraph.uiPrefsStore.flow.first()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "reschedule skipped: failed to read UiPrefs", e)
                    return@withLock
                }
                if (!prefs.classReminderEnabled) {
                    cancel(appContext)
                    return@withLock
                }

                val periods = try {
                    AppGraph.periodSettingsStore.periods()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "reschedule skipped: failed to read periods", e)
                    emptyList()
                }.associateBy { it.indexNo }
                if (periods.isEmpty()) {
                    Log.w(TAG, "reschedule skipped: periods empty")
                    return@withLock
                }

                val zone = ZoneId.systemDefault()
                val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
                val sessionsByDate = HashMap<java.time.LocalDate, List<com.huelpocket.app.domain.Session>>()
                for (offset in 0..LOOKAHEAD_DAYS) {
                    val date = today.plusDays(offset.toLong())
                    sessionsByDate[date] = try {
                        TodayTimetable.sessionsOn(
                            repo = AppGraph.scheduleRepository,
                            prefs = AppGraph.uiPrefsStore,
                            date = date,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Log.w(TAG, "reschedule failed to read sessions for $date", e)
                        emptyList()
                    }
                }

                val batches = try {
                    ClassReminderPlanner.planUpcomingClassReminders(
                        nowMillis = nowMillis,
                        leadMinutes = prefs.classReminderLeadMinutes,
                        enabled = true,
                        zoneId = zone,
                        periodsByIndex = periods,
                        sessionsForDate = { date -> sessionsByDate[date].orEmpty() },
                        lookaheadDays = LOOKAHEAD_DAYS,
                        maxBatches = ALARM_REQUEST_CODES.size,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "reschedule failed during plan", e)
                    return@withLock
                }

                val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    ?: return@withLock
                if (batches.isEmpty()) {
                    cancel(appContext)
                    Log.w(TAG, "reschedule: no upcoming classes within $LOOKAHEAD_DAYS days")
                    return@withLock
                }

                val showIntent = com.huelpocket.app.ui.widget.Widgets.openApp(
                    appContext,
                    com.huelpocket.app.ui.nav.AppRoutes.SCHEDULE,
                )
                batches.forEachIndexed { idx, batch ->
                    val code = ALARM_REQUEST_CODES[idx]
                    val (title, body) = ClassReminderPlanner.formatClassReminderNotification(batch)
                    val chip = ClassReminderPlanner.formatLiveChipText(batch)
                    val pi = request(
                        context = appContext,
                        requestCode = code,
                        triggerAtMillis = batch.triggerEpochMillis,
                        startAtMillis = batch.startEpochMillis,
                        title = title,
                        body = body,
                        shortChip = chip,
                    )
                    ReminderNotifications.scheduleAlarmSafely(
                        context = appContext,
                        triggerAtMillis = batch.triggerEpochMillis,
                        pendingIntent = pi,
                        showIntent = showIntent,
                    )
                }
                for (idx in batches.size until ALARM_REQUEST_CODES.size) {
                    cancelSlot(appContext, am, ALARM_REQUEST_CODES[idx])
                }
                Log.w(
                    TAG,
                    "rescheduled ${batches.size} slot(s), first=${Instant.ofEpochMilli(batches.first().triggerEpochMillis).atZone(zone)}",
                )
            }
        }

    /**
     * 非 suspend 场景（ViewModel 的普通回调、Composable 里的点击）用的轻量触发。
     *
     * 用 IO 作用域是因为里面要读 DataStore 与 Room；结果没人等，失败静默。
     */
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

    /** 带最新文案与实况胶囊短文本的 PendingIntent（extras 会被下次排程覆盖） */
    private fun request(
        context: Context,
        requestCode: Int,
        triggerAtMillis: Long,
        startAtMillis: Long,
        title: String,
        body: String,
        shortChip: String,
    ): PendingIntent {
        val intent = Intent(context, ClassReminderReceiver::class.java)
            .setAction(ACTION_CLASS_REMINDER)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_BODY, body)
            .putExtra(EXTRA_SHORT_CHIP, shortChip)
            .putExtra(EXTRA_START_AT, startAtMillis)
            .putExtra(EXTRA_TRIGGER_AT, triggerAtMillis)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
