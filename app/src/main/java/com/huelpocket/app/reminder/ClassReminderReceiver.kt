package com.huelpocket.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 上课提醒闹钟的接收者。
 *
 * 两件事：发通知 + **接力预约下一节**。
 * 接力这一步不能省 —— 否则只有第一节有提醒，后面的课全哑了。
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
                }
                // 无论这次有没有发，都要按当前课表重排：关掉开关时 reschedule 内部会自行返回
                ClassReminderScheduler.reschedule(
                    appContext,
                    nowMillis = maxOf(System.currentTimeMillis(), triggerAt + 1_000L),
                )
            } finally {
                pending.finish()
            }
        }
    }
}
