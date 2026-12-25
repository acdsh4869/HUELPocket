package com.huelpocket.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 上课提醒闹钟的接收者。
 *
 * 两件事：发通知 + **补齐后续闹钟槽位**。
 * 持有短时 PARTIAL_WAKE_LOCK（最长 10 秒），避免息屏唤醒后尚未读完 DataStore / Room 就被 ROM 休眠。
 */
class ClassReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ClassReminderScheduler.ACTION_CLASS_REMINDER) return
        val appContext = context.applicationContext
        // 闹钟可能把进程从冷启动拉起：AppGraph 必须先就绪，否则后面的 Store 全拿不到 Context
        AppGraph.init(appContext)

        val title = intent.getStringExtra(ClassReminderScheduler.EXTRA_TITLE).orEmpty()
        val body = intent.getStringExtra(ClassReminderScheduler.EXTRA_BODY).orEmpty()
        val triggerAt = intent.getLongExtra(
            ClassReminderScheduler.EXTRA_TRIGGER_AT,
            System.currentTimeMillis(),
        )

        val wakeLock = runCatching {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "huelpocket:class_reminder")?.apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }.getOrNull()

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // 二次确认开关：用户可能在闹钟排好之后关掉了提醒，残留的这一次不该再响
                val enabled = runCatching {
                    AppGraph.uiPrefsStore.flow.first().classReminderEnabled
                }.getOrDefault(false)
                if (enabled) {
                    ReminderNotifications.postClassReminder(
                        appContext,
                        title.ifBlank { "该上课了" },
                        body,
                    )
                    Log.w(TAG, "posted class reminder: $title | $body")
                } else {
                    Log.w(TAG, "class reminder suppressed: switch disabled")
                }
                // 无论这次有没有发，都要按当前课表补齐后续闹钟槽位：关掉开关时 reschedule 会清空全部槽位
                runCatching {
                    ClassReminderScheduler.reschedule(
                        appContext,
                        nowMillis = maxOf(System.currentTimeMillis(), triggerAt + 1_000L),
                    )
                }.onFailure { err ->
                    Log.w(TAG, "reschedule in receiver failed", err)
                }
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "ClassReminder"
        const val WAKE_LOCK_TIMEOUT_MS = 10_000L
    }
}
