package com.huelpocket.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 系统事件后的闹钟恢复。
 *
 * 覆盖四类会把已排闹钟「弄丢」的情况：
 * - `BOOT_COMPLETED`：重启后 AlarmManager 里的闹钟全部清空；
 * - `MY_PACKAGE_REPLACED`：覆盖安装（本 App 走 APK 分发，更新很频繁）；
 * - `TIME_SET` / `TIMEZONE_CHANGED`：墙钟被改，原先按 epoch 排的时刻需要重新按本地时区算；
 * - `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`：用户刚在系统设置里放开/收回精确闹钟。
 *
 * 两个 Store 的状态都在 DataStore 里，所以「恢复」就是重新算一遍。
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
                // 两个都包在 runCatching 里：其中一个失败不该拖垮另一个
                runCatching { ClassReminderScheduler.reschedule(appContext) }
                runCatching { LaundryReminderScheduler.restoreOrPrune(appContext) }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
