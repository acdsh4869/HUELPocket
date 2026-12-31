package com.huelpocket.app.reminder

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.huelpocket.app.R

/**
 * Android 16 (API 36+) 原生 Live Updates（Promoted Ongoing 实况胶囊）适配工具。
 *
 * 严格遵循 Android 16 规范（`setOngoing(true)` + `setRequestPromotedOngoing(true)` +
 * `setShortCriticalText` + 标准样式禁用 `RemoteViews`），在支持标准的 OriginOS / ColorOS /
 * HyperOS / One UI / Pixel 设备上可自动升级为状态栏胶囊/灵动岛；
 * Android 15 及以下自动无损回退为标准倒计时/高优先级通知。
 */
object LiveActivityNotifications {

    /** 当前系统是否原生支持 Android 16 Live Updates（API 36+） */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 36

    /** 系统是否已允许本应用发布实况胶囊通知（API < 36 返回 false） */
    fun canPostLiveUpdates(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { canPostPromotedApi36(nm) }.getOrDefault(false)
    }

    @RequiresApi(36)
    private fun canPostPromotedApi36(nm: NotificationManager): Boolean =
        nm.canPostPromotedNotifications()

    /** 打开系统通知设置页（用户可在此确认开启「实时动态通知 / 实况通知」） */
    fun settingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * 拼出状态栏胶囊短文本（严格控制在 16 字符内，保证灵动岛/胶囊不截断成省略号）。
     */
    internal fun formatShortChipText(
        prefix: String,
        clockOrTimer: String,
        place: String = "",
    ): String {
        val p = prefix.trim()
        val c = clockOrTimer.trim()
        val loc = place.trim().replace(" ", "").take(6)
        val joined = listOf(p, c, loc).filter { it.isNotEmpty() }.joinToString(" ")
        return joined.take(16)
    }

    /** 快捷操作按钮（用于番茄钟暂停/跳过/结束） */
    data class ActionSpec(
        val label: String,
        val intent: PendingIntent,
    )

    /**
     * 构建支持 Android 16 Live Updates 的倒计时/提醒通知。
     *
     * @param targetEpochMillis 目标时刻（开课/开考/洗衣完成/专注结束）；用于原生倒计时与胶囊自动过期
     * @param timeoutAfterMs 到点后自动收起时长（毫秒，<= 0 表示不自动超时，如番茄钟前台服务）
     * @param shortChipText 状态栏胶囊精简文案（如 `08:00 博学302` / `考 09:00 博学302`）
     * @param ongoing 是否标记为持续实况通知（Live Updates 要求 `true`）
     * @param useCountdownChronometer 是否启用系统原生倒计时（剩余时间自动跳秒）
     * @param silentUpdate 是否静默刷新（番茄钟每秒刷新/洗衣续期用 `true`，课前/考前首次弹出用 `false`）
     */
    fun buildCountdownNotification(
        context: Context,
        channelId: String,
        title: String,
        body: String,
        shortChipText: String,
        contentIntent: PendingIntent,
        targetEpochMillis: Long? = null,
        timeoutAfterMs: Long = 0L,
        ongoing: Boolean = true,
        useCountdownChronometer: Boolean = true,
        silentUpdate: Boolean = false,
        category: String = NotificationCompat.CATEGORY_REMINDER,
        actions: List<ActionSpec> = emptyList(),
        foregroundImmediate: Boolean = false,
    ): Notification {
        if (Build.VERSION.SDK_INT >= 36) {
            return buildApi36Promoted(
                context = context,
                channelId = channelId,
                title = title,
                body = body,
                shortChipText = shortChipText,
                contentIntent = contentIntent,
                targetEpochMillis = targetEpochMillis,
                timeoutAfterMs = timeoutAfterMs,
                ongoing = ongoing,
                useCountdownChronometer = useCountdownChronometer,
                silentUpdate = silentUpdate,
                category = category,
                actions = actions,
                foregroundImmediate = foregroundImmediate,
            )
        }
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(silentUpdate)
            .setSilent(silentUpdate)
            .setPriority(if (silentUpdate) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .setCategory(category)

        if (targetEpochMillis != null && targetEpochMillis > 0L) {
            builder.setWhen(targetEpochMillis)
            builder.setShowWhen(true)
            if (useCountdownChronometer) {
                builder.setUsesChronometer(true)
                builder.setChronometerCountDown(true)
            }
        } else {
            builder.setShowWhen(false)
        }
        if (timeoutAfterMs > 0L) {
            builder.setTimeoutAfter(timeoutAfterMs)
        }
        if (foregroundImmediate) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        actions.forEach { act ->
            builder.addAction(0, act.label, act.intent)
        }
        return builder.build()
    }

    @RequiresApi(36)
    private fun buildApi36Promoted(
        context: Context,
        channelId: String,
        title: String,
        body: String,
        shortChipText: String,
        contentIntent: PendingIntent,
        targetEpochMillis: Long?,
        timeoutAfterMs: Long,
        ongoing: Boolean,
        useCountdownChronometer: Boolean,
        silentUpdate: Boolean,
        category: String,
        actions: List<ActionSpec>,
        foregroundImmediate: Boolean,
    ): Notification {
        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(silentUpdate)
            .setCategory(category)

        if (ongoing) {
            // AOSP Android 16 Live Updates 标准键（与 NotificationCompat.setRequestPromotedOngoing 等价）
            builder.addExtras(
                android.os.Bundle().apply {
                    putBoolean("android.requestPromotedOngoing", true)
                },
            )
            if (shortChipText.isNotBlank()) {
                runCatching { builder.setShortCriticalText(shortChipText.take(16)) }
            }
        }
        if (targetEpochMillis != null && targetEpochMillis > 0L) {
            builder.setWhen(targetEpochMillis)
            builder.setShowWhen(true)
            if (useCountdownChronometer) {
                builder.setUsesChronometer(true)
                builder.setChronometerCountDown(true)
            }
        } else {
            builder.setShowWhen(false)
        }
        if (timeoutAfterMs > 0L) {
            builder.setTimeoutAfter(timeoutAfterMs)
        }
        if (foregroundImmediate) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        actions.forEach { act ->
            builder.addAction(
                Notification.Action.Builder(null, act.label, act.intent).build(),
            )
        }
        return builder.build()
    }
}
