package com.huelpocket.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.huelpocket.app.ui.life.WashTimerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 自动洗衣（胖乖订单反推）的链式闹钟。
 *
 * 状态只有一份：[WashTimerStore] 里的本机计时列表；闹钟只是「到点叫我一声」。
 * 因此所有操作都遵守同一个顺序：**先落盘，再排闹钟** —— 中途被杀也不会出现
 * 「界面上有倒计时但到点不响」或「响了但界面没有倒计时」的半截状态。
 */
object LaundryReminderScheduler {

    /** 自动识别（胖乖订单反推）的洗衣闹钟：与上课提醒的 4301 分开 */
    const val REQUEST_AUTO_WASH_REMINDER = 4303

    /**
     * 已废弃的手动倒计时闹钟 requestCode。
     *
     * 手动倒计时已整体移除，但旧版本/旧测试包可能还留着这枚闹钟；[restoreOrPrune]
     * 会静默把它取消掉，避免它到点触发一条没有对应状态的幽灵通知。
     */
    private const val REQUEST_LEGACY_MANUAL_REMINDER = 4302

    const val ACTION_AUTO_WASH_REMINDER = "com.huelpocket.app.action.AUTO_WASH_REMINDER"

    /** 已废弃的手动倒计时 action：接收器收到只做静默清理，绝不弹通知 */
    const val ACTION_LEGACY_LAUNDRY_REMINDER = "com.huelpocket.app.action.LAUNDRY_REMINDER"

    const val EXTRA_TITLE = "laundry_reminder_title"
    const val EXTRA_BODY = "laundry_reminder_body"
    const val EXTRA_END_AT = "laundry_reminder_end_at"

    /**
     * 自动洗衣的排程/结算互斥锁。
     *
     * 前台每秒 tick 归零与后台闹钟广播可能同时命中同一批到期机器，
     * 没有这把锁就会出现两条重复通知（各自都看到 notified=false）。
     */
    private val autoWashLock = Any()

    /**
     * 进程重启 / 回前台 / 开机 / 改时区时的校对：
     *
     * 1. 静默取消可能来自旧测试包或旧版本残留的 4302 手动闹钟（已无任何状态能结算它）；
     * 2. 按当前计时列表重排自动洗衣闹钟（无运行中机器时等于撤掉 4303）。
     *
     * 只做这两件事，所以 `HUELPocketApp` 与 `ReminderBootReceiver` 的调用点无需改动。
     */
    suspend fun restoreOrPrune(context: Context, nowMillis: Long = System.currentTimeMillis()) =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            runCatching { cancelLegacyManualAlarm(appContext) }
            runCatching { rescheduleAutoWashes(appContext, nowMillis) }
            Unit
        }

    /** 取消旧版本手动倒计时的残留闹钟（找不到就是没有，静默返回） */
    private fun cancelLegacyManualAlarm(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val existing = runCatching {
            PendingIntent.getBroadcast(
                context,
                REQUEST_LEGACY_MANUAL_REMINDER,
                Intent(context, LaundryReminderReceiver::class.java)
                    .setAction(ACTION_LEGACY_LAUNDRY_REMINDER),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull() ?: return
        runCatching { am.cancel(existing) }
        runCatching { existing.cancel() }
    }

    /** 把本地自动计时列表转成纯逻辑模型（带已通知标记） */
    private fun autoWashItems(appContext: Context): List<AutoWashItem> =
        WashTimerStore.read(appContext).map { w ->
            AutoWashItem(
                id = w.id,
                machineName = w.machineName,
                mode = w.mode,
                endAtEpochMillis = w.endAt(),
                abnormal = w.abnormal,
                notified = WashTimerStore.isNotified(appContext, w),
            )
        }

    /**
     * 重排自动洗衣闹钟：先撤旧的 4303，再只预约**最近一批**。
     *
     * 链式：一次只挂一个闹钟，到点后由 [completeAndNotifyDueAutoWashes] 再预约下一台，
     * 这样多台洗衣机也不会互相覆盖（AlarmManager 同 requestCode 只能挂一个）。
     */
    fun rescheduleAutoWashes(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val appContext = context.applicationContext
        synchronized(autoWashLock) {
            cancelAutoWashAlarm(appContext)
            val batch = LaundryTimerLogic.planNextAutoWashReminder(autoWashItems(appContext), nowMillis)
            if (batch == null) {
                ReminderNotifications.cancelLaundryLiveCountdown(appContext)
                return
            }
            val (title, body) = LaundryTimerLogic.formatAutoWashNotification(batch.items)
            val pi = autoWashRequest(appContext, batch.triggerAtMillis, title, body)
            ReminderNotifications.scheduleAlarmSafely(appContext, batch.triggerAtMillis, pi)
            val first = batch.items.firstOrNull()
            if (first != null) {
                ReminderNotifications.postLaundryLiveCountdown(
                    context = appContext,
                    machineName = first.machineName,
                    mode = first.mode,
                    endAtEpochMillis = batch.triggerAtMillis,
                )
            }
        }
    }

    /**
     * 结算所有到期的自动洗衣机并发出**一条**合并通知，随后链式预约下一批。
     *
     * 用 `synchronized` 保证前台 tick 与后台广播互斥：先查到期 → 立即 markNotified →
     * 再发通知，两侧都只会有一方拿到非空列表。
     *
     * @return true = 本次确实发了通知
     */
    fun completeAndNotifyDueAutoWashes(
        context: Context,
        toleranceMs: Long = 0L,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val appContext = context.applicationContext
        var notifiedAny = false
        synchronized(autoWashLock) {
            val items = autoWashItems(appContext)
            val due = LaundryTimerLogic.findDueAutoWashes(items, nowMillis, toleranceMs)
            if (due.isNotEmpty()) {
                val byId = WashTimerStore.read(appContext).associateBy { it.id }
                due.forEach { item ->
                    byId[item.id]?.let { WashTimerStore.markNotified(appContext, it) }
                }
                val (title, body) = LaundryTimerLogic.formatAutoWashNotification(due)
                ReminderNotifications.postLaundryDone(appContext, title, body)
                notifiedAny = true
            }
            // 无论有无到期都重排：链式把闹钟推到下一台（全部完成时即撤掉闹钟）
            rescheduleAutoWashes(appContext, maxOf(nowMillis, System.currentTimeMillis()))
        }
        return notifiedAny
    }

    /** 显式取消自动洗衣闹钟 */
    fun cancelAutoWashAlarm(context: Context) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val existing = runCatching {
            PendingIntent.getBroadcast(
                appContext,
                REQUEST_AUTO_WASH_REMINDER,
                Intent(appContext, LaundryReminderReceiver::class.java)
                    .setAction(ACTION_AUTO_WASH_REMINDER),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull() ?: return
        runCatching { am.cancel(existing) }
        runCatching { existing.cancel() }
    }

    private fun autoWashRequest(
        context: Context,
        triggerAtMillis: Long,
        title: String,
        body: String,
    ): PendingIntent {
        val intent = Intent(context, LaundryReminderReceiver::class.java)
            .setAction(ACTION_AUTO_WASH_REMINDER)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_BODY, body)
            .putExtra(EXTRA_END_AT, triggerAtMillis)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_AUTO_WASH_REMINDER,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
