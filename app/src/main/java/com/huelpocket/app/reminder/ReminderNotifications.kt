package com.huelpocket.app.reminder

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.huelpocket.app.R
import com.huelpocket.app.ui.nav.AppRoutes
import com.huelpocket.app.ui.widget.Widgets

/**
 * 上课提醒与洗衣倒计时提醒的通知基础设施。
 *
 * 两个渠道都独立于番茄钟（`pomodoro_*`）：
 * 用户可能在系统设置里单独关掉「专注结束提醒」，但上课提醒是他自己开的，不该被牵连。
 */
object ReminderNotifications {

    /** 上课提醒渠道 */
    const val CHANNEL_CLASS_REMINDER = "class_reminder"

    /** 洗衣倒计时提醒渠道 */
    const val CHANNEL_LAUNDRY_REMINDER = "laundry_reminder"

    /** 上课提醒通知 id */
    private const val NOTIF_ID_CLASS = 4101

    /** 洗衣完成通知 id */
    private const val NOTIF_ID_LAUNDRY = 4102

    /**
     * 幂等创建两个高优先级渠道。
     *
     * `createNotificationChannel` 本身对已存在的渠道是空操作（不会重置用户改过的设置），
     * 所以在 `Application.onCreate` 和每次发通知前都调一次是安全的。
     */
    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CLASS_REMINDER,
                "上课提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "上课前按设定的提前量提醒，点开直达课表"
                enableVibration(true)
                enableLights(true)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LAUNDRY_REMINDER,
                "洗衣倒计时提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "手动洗衣倒计时结束时提醒取衣"
                enableVibration(true)
                enableLights(true)
            },
        )
    }

    /**
     * 能不能弹通知。
     *
     * Android 13+ 要 POST_NOTIFICATIONS 运行时权限；所有版本都要看通知总开关
     * （用户可能在系统设置里整个关掉）。两个条件缺一都返回 false。
     */
    fun hasNotificationPermission(context: Context): Boolean {
        val enabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(false)
        if (!enabled) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return true
    }

    /**
     * 能不能定「精确」闹钟（Android 12+ 需要用户在系统设置里授权）。
     *
     * 拿不到系统服务 / 老 ROM 抛异常时按 false 处理：调用方据此退回非精确闹钟
     * 并给出「可能延迟」的提示，比乐观地相信精确更诚实。
     */
    fun canScheduleExactAlarms(context: Context): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    /** 精确闹钟授权页；拿不到系统服务时返回 null（调用方不显示入口） */
    fun exactAlarmSettingsIntent(context: Context): Intent? {
        return Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = Uri.parse("package:${context.packageName}")
        }
    }

    /**
     * 本应用是否已在系统「电池优化」白名单里（AOSP Doze 豁免）。
     *
     * 这只反映系统层的电池优化，**读不到厂商自己的后台高耗电 / 自启动开关** ——
     * 返回 true 不代表 vivo / 小米 / 华为一定不冻结本应用，所以界面在豁免之后
     * 仍保留一份折叠的厂商步骤（见 [BatteryGuideState.EXEMPTED_VENDOR_STEPS]）。
     *
     * 拿不到系统服务或 ROM 抛异常时按 false 处理：宁可多提示一次，也别漏报。
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }
            .getOrDefault(false)
    }

    /**
     * 打开系统电池优化设置，三个入口依次降级；全部拉不起来才返回 false。
     *
     * 1. [Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS]（带 package）：直接弹系统的豁免确认框，
     *    一步到位；需要清单里声明 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS。
     * 2. [Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS]：电池优化列表页，用户自己找本应用。
     * 3. 应用详情页：前两个都被 ROM 改掉时的最后退路（各家都有这一页）。
     */
    @SuppressLint("BatteryLife")
    fun openBatteryOptimizationSettings(context: Context): Boolean {
        val needsNewTask = context !is android.app.Activity
        val candidates = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", context.packageName, null)),
        )
        for (intent in candidates) {
            if (needsNewTask) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching {
                context.startActivity(intent)
            }.isSuccess
            if (launched) return true
        }
        return false
    }

    /**
     * 定一个闹钟，**绝不抛异常**。
     *
     * 三级降级：
     * 1. 有精确闹钟权限时优先用 `setAlarmClock`（Doze 与国产 ROM 后台冻结豁免级别最高，
     *    状态栏会显示下一个闹钟图标，点击可跳回 [showIntent] 指定页面）；
     * 2. 若个别 ROM 对 `setAlarmClock` 抛异常，退回 `setExactAndAllowWhileIdle`；
     * 3. 未授权精确闹钟或仍抛 `SecurityException` 时，退回 `setAndAllowWhileIdle`（可能晚几分钟）。
     *
     * @return true = 走的是精确/闹钟级唤醒；false = 退化成非精确（界面据此提示"可能延迟"）
     */
    fun scheduleAlarmSafely(
        context: Context,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent,
        showIntent: PendingIntent? = null,
    ): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val at = triggerAtMillis.coerceAtLeast(0L)
        if (canScheduleExactAlarms(context)) {
            val clockOk = runCatching {
                val info = AlarmManager.AlarmClockInfo(at, showIntent)
                am.setAlarmClock(info, pendingIntent)
            }.isSuccess
            if (clockOk) return true

            val exactOk = runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent)
            }.isSuccess
            if (exactOk) return true
        }
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent) }
        return false
    }

    /** 上课提醒：点通知直达课表页 */
    fun postClassReminder(context: Context, title: String, content: String) {
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_CLASS_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(content)
            // 多节并列时正文可能较长，展开后能一次看全
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(Widgets.openApp(context, AppRoutes.SCHEDULE))
            .setAutoCancel(true)
            .build()
        notifySafely(context, NOTIF_ID_CLASS, notification)
    }

    /** 洗衣完成：点通知直达生活页（倒计时卡片就在那一页） */
    fun postLaundryDone(context: Context, title: String, content: String) {
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_LAUNDRY_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(Widgets.openApp(context, AppRoutes.LIFE))
            .setAutoCancel(true)
            .build()
        notifySafely(context, NOTIF_ID_LAUNDRY, notification)
    }

    /**
     * 没有通知权限时 `notify` 会抛 SecurityException（API 33+）。
     * 提醒发不出去也不该让接收器崩掉 —— 状态本身已经落盘，下次进 App 还能看到。
     */
    @SuppressLint("MissingPermission")
    private fun notifySafely(context: Context, id: Int, notification: android.app.Notification) {
        if (!hasNotificationPermission(context)) return
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // 权限被用户在运行中收回 / ROM 额外限制：忽略，不影响主流程
        }
    }
}
