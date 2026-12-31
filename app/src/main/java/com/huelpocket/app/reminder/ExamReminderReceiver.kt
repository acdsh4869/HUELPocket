package com.huelpocket.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 考前提醒闹钟接收者：二次核对本地考试仍存在且已开启提醒后发出高优先级通知 + Android 16 实况胶囊，
 * 并接力补齐后续考前闹钟。
 */
class ExamReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ExamReminderScheduler.ACTION_EXAM_REMINDER) return
        val appContext = context.applicationContext
        AppGraph.init(appContext)

        val examId = intent.getStringExtra(ExamReminderScheduler.EXTRA_EXAM_ID).orEmpty()
        val title = intent.getStringExtra(ExamReminderScheduler.EXTRA_TITLE).orEmpty()
        val body = intent.getStringExtra(ExamReminderScheduler.EXTRA_BODY).orEmpty()
        val chip = intent.getStringExtra(ExamReminderScheduler.EXTRA_CHIP).orEmpty()
        val startAt = intent.getLongExtra(ExamReminderScheduler.EXTRA_START_AT, 0L)
        val triggerAt = intent.getLongExtra(
            ExamReminderScheduler.EXTRA_TRIGGER_AT,
            System.currentTimeMillis(),
        )

        val wakeLock = runCatching {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "huelpocket:exam_reminder")?.apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }.getOrNull()

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(RECEIVER_TIMEOUT_MS) {
                    val stillActive = try {
                        examId.isNotBlank() && AppGraph.examScheduleStore.all()
                            .any { it.id == examId && it.remindEnabled }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        true
                    }
                    if (stillActive) {
                        ReminderNotifications.postExamReminder(
                            context = appContext,
                            title = title.ifBlank { "即将开考" },
                            content = body,
                            shortChipText = chip.ifBlank { "即将开考" },
                            startEpochMillis = startAt,
                        )
                    }
                    try {
                        ExamReminderScheduler.reschedule(
                            appContext,
                            nowMillis = maxOf(System.currentTimeMillis(), triggerAt + 1_000L),
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Throwable) {
                        Log.w(TAG, "exam reschedule in receiver failed", err)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "exam reminder receiver failed", t)
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                runCatching { pending.finish() }
            }
        }
    }

    private companion object {
        const val TAG = "ExamReminder"
        const val WAKE_LOCK_TIMEOUT_MS = 10_000L
        const val RECEIVER_TIMEOUT_MS = 8_500L
    }
}
