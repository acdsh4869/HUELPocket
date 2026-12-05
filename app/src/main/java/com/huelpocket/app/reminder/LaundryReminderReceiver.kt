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
 * 自动洗衣闹钟的接收者（只处理 [LaundryReminderScheduler.ACTION_AUTO_WASH_REMINDER]）。
 *
 * 关键防线：**闹钟响的时刻，落盘的状态才是真相**。
 * 用户可能在响之前点了「+5 分钟」，那这次广播就是过期的 —— 静默忽略并重新校对闹钟，
 * 否则会出现「明明还剩 5 分钟却收到洗衣完成通知」的误报。
 *
 * 手动洗衣倒计时已整体移除：收到旧版本残留的
 * [LaundryReminderScheduler.ACTION_LEGACY_LAUNDRY_REMINDER] 时只做静默清理，
 * 绝不弹通知。
 */
class LaundryReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val appContext = context.applicationContext

        if (action == LaundryReminderScheduler.ACTION_LEGACY_LAUNDRY_REMINDER) {
            // 遗留手动闹钟：没有对应状态可结算，静默取消即可
            AppGraph.init(appContext)
            val pending = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    LaundryReminderScheduler.restoreOrPrune(appContext)
                } finally {
                    pending.finish()
                }
            }
            return
        }

        if (action != LaundryReminderScheduler.ACTION_AUTO_WASH_REMINDER) return

        AppGraph.init(appContext)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // 10 秒容差：闹钟本身有几百毫秒到几秒的抖动；内部带锁 + 已通知去重，与前台 tick 互斥
                LaundryReminderScheduler.completeAndNotifyDueAutoWashes(
                    context = appContext,
                    toleranceMs = 10_000L,
                )
            } finally {
                pending.finish()
            }
        }
    }
}
