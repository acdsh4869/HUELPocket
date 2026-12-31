package com.huelpocket.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.ui.widget.Widgets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 系统事件后的闹钟与桌面组件恢复。
 *
 * 覆盖四类会把已排闹钟「弄丢」的情况：
 * - `BOOT_COMPLETED`：重启后 AlarmManager 里的闹钟全部清空；
 * - `MY_PACKAGE_REPLACED`：覆盖安装（本 App 走 APK 分发，更新很频繁）；
 * - `TIME_SET` / `TIMEZONE_CHANGED`：墙钟被改，原先按 epoch 排的时刻需要重新按本地时区算；
 * - `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`：用户刚在系统设置里放开/收回精确闹钟。
 *
 * 两个 Store 的状态都在 DataStore 里，所以「恢复」就是重新算一遍，同时补齐小组件边界闹钟。
 */
class ReminderBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return
        val appContext = context.applicationContext
        AppGraph.init(appContext)

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(RECEIVER_TIMEOUT_MS) {
                    // 各自独立容错：其中一个失败不拖垮另一个，超时取消则立刻收敛退出
                    runStep("class_reminder") { ClassReminderScheduler.reschedule(appContext) }
                    runStep("exam_reminder") { ExamReminderScheduler.reschedule(appContext) }
                    runStep("laundry_reminder") { LaundryReminderScheduler.restoreOrPrune(appContext) }
                    runStep("widgets") { Widgets.refreshAll(appContext) }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "boot receiver restore failed: action=$action", t)
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    private suspend fun runStep(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "boot restore step failed: $name", t)
        }
    }

    private companion object {
        const val TAG = "ReminderBootReceiver"
        const val RECEIVER_TIMEOUT_MS = 8_500L

        val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
