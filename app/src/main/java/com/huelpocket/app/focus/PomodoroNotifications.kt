package com.huelpocket.app.focus

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.huelpocket.app.MainActivity
import com.huelpocket.app.R
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.PomodoroClock
import com.huelpocket.app.reminder.LiveActivityNotifications
import com.huelpocket.app.ui.nav.AppRoutes

/**
 * 番茄钟通知。
 *
 * 两个通道分开：
 *  - TIMER：常驻的倒计时通知，**静音**（每秒/每分钟都响会疯掉）；
 *  - ALARM：一段结束时的提醒，走默认提示音 —— 这个必须吵，不然用户不知道时间到了。
 */
class PomodoroNotifications(private val context: Context) {

    fun ensureChannels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_TIMER,
                "专注倒计时",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "常驻的番茄钟倒计时，静音"
                setShowBadge(false)
                enableVibration(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALARM,
                "专注结束提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "一段专注或休息结束时提醒"
            },
        )
        // 随机提示的兜底通道：IMPORTANCE_DEFAULT（不是 HIGH —— 随机弹横幅很打扰人），
        // 声音走系统默认提示音，不打包任何音频素材。
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CHIME,
                "随机提示兜底",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "音频保障中断时，用系统提示音补一次随机提醒"
            },
        )
    }

    /** 常驻倒计时通知；由前台服务负责让它显示出来 */
    fun buildTimerNotification(
        phase: Phase,
        remainingSeconds: Int,
        plannedSeconds: Int,
        tagName: String,
        round: Int,
        longBreakEvery: Int,
        running: Boolean,
    ): Notification {
        val title = when {
            tagName.isNotBlank() -> "${phase.label} · $tagName"
            else -> phase.label
        }
        val pizza = if (phase == Phase.FOCUS && longBreakEvery > 0) {
            "  ${round % longBreakEvery}/$longBreakEvery"
        } else {
            ""
        }
        val text = PomodoroClock.format(remainingSeconds) +
            " / ${plannedSeconds / 60} 分钟$pizza"
        val chip = LiveActivityNotifications.formatShortChipText(
            prefix = if (running) phase.label else "已暂停",
            clockOrTimer = PomodoroClock.format(remainingSeconds),
        )
        val endEpochMillis = if (running && remainingSeconds > 0) {
            System.currentTimeMillis() + remainingSeconds * 1_000L
        } else {
            null
        }
        return LiveActivityNotifications.buildCountdownNotification(
            context = context,
            channelId = CHANNEL_TIMER,
            title = title,
            body = text,
            shortChipText = chip,
            contentIntent = openAppIntent(AppRoutes.FOCUS, REQ_OPEN_FOCUS),
            targetEpochMillis = endEpochMillis,
            timeoutAfterMs = 0L,
            ongoing = true,
            useCountdownChronometer = running && remainingSeconds > 0,
            silentUpdate = true,
            category = NotificationCompat.CATEGORY_STOPWATCH,
            actions = listOf(
                LiveActivityNotifications.ActionSpec(
                    if (running) "暂停" else "继续",
                    serviceIntent(if (running) PomodoroService.ACTION_PAUSE else PomodoroService.ACTION_RESUME, 1),
                ),
                LiveActivityNotifications.ActionSpec("跳过", serviceIntent(PomodoroService.ACTION_SKIP, 2)),
                LiveActivityNotifications.ActionSpec("结束", serviceIntent(PomodoroService.ACTION_STOP, 3)),
            ),
            foregroundImmediate = true,
        )
    }

    /** 前台服务拉起但引擎尚未离开 idle 时的轻量占位通知，满足 Android 12+ 立即 startForeground 契约 */
    fun buildSyncPlaceholderNotification(): Notification =
        NotificationCompat.Builder(context, CHANNEL_TIMER)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle("番茄钟")
            .setContentText("正在同步计时状态…")
            .setContentIntent(openAppIntent(AppRoutes.FOCUS, REQ_OPEN_FOCUS))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    /** 一段走完时的提醒：可以不带前台服务，直接弹；[showNextAction] 为 false 时不附带「开始下一段」按钮（自动连跑已开时防重复触发） */
    fun notifyPhaseDone(
        finishedPhase: Phase,
        next: Phase?,
        tagName: String,
        showNextAction: Boolean = next != null,
    ) {
        val title = when {
            finishedPhase == Phase.FOCUS && next == Phase.LONG_BREAK -> "本轮专注完成 · 进入长休息"
            finishedPhase == Phase.FOCUS -> "本轮专注完成"
            else -> "休息结束 · 准备下一轮"
        }
        val body = buildString {
            if (tagName.isNotBlank()) append("$tagName · ")
            append(
                when {
                    finishedPhase == Phase.FOCUS -> "已完成 1 个番茄"
                    else -> "休息已结束"
                },
            )
            next?.let { append("，接下来${it.label}") }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent(AppRoutes.FOCUS, REQ_OPEN_FOCUS))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)

        if (next != null && showNextAction) {
            builder.addAction(
                0,
                "开始${next.label}",
                serviceIntent(PomodoroService.ACTION_NEXT, 4),
            )
        }
        notifySafely(NOTIF_ID_ALARM, builder.build())
    }

    fun cancelAlarm() = NotificationManagerCompat.from(context).cancel(NOTIF_ID_ALARM)

    /**
     * 兜底补响一条随机提示。
     *
     * 只有媒体链路没赶上（进程死过、焦点被抢、服务没起来）才会走到这里 ——
     * 要不要响由 [RandomPrompts.consumeDue] 判定，这里不做第二套规则。
     */
    fun postFallbackChime() {
        val n = NotificationCompat.Builder(context, CHANNEL_CHIME)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle("随机提示")
            .setContentText("回到手上这件事")
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(AppRoutes.PROMPT_RUN, REQ_OPEN_PROMPT_RUN))
            .build()
        notifySafely(NOTIF_ID_CHIME, n)
    }

    /** 一次跳过多条时只在通知里说明，绝不连响一串 */
    fun noteSkippedPrompts(count: Int) {
        if (count <= 0) return
        silentNote(
            NOTIF_ID_NOTE_SKIP,
            "已略过 $count 条超时提示",
            "后续随机提示将按计划继续",
            route = AppRoutes.PROMPT_RUN,
            requestCode = REQ_OPEN_PROMPT_RUN,
        )
    }

    /** 专注太短，连一个随机间隔都放不下 */
    fun noteNoRoomForPrompts() {
        silentNote(
            NOTIF_ID_NOTE_ROOM,
            "本轮暂不触发随机提示",
            "当前专注时长短于最短间隔，可适当调小间隔或延长专注时长",
            route = AppRoutes.PROMPT,
            requestCode = REQ_OPEN_PROMPT,
        )
    }

    /** 音轨生成失败：明确告知，不假装保障已开启 */
    fun promptTrackFailed() {
        val n = NotificationCompat.Builder(context, CHANNEL_TIMER)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle("随机提示已切换为闹钟模式")
            .setContentText("音频通道暂不可用，当前由系统闹钟继续提醒")
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(AppRoutes.PROMPT, REQ_OPEN_PROMPT))
            .build()
        notifySafely(NOTIF_ID_NOTE_TRACK, n)
    }

    private fun silentNote(
        id: Int,
        title: String,
        body: String,
        route: String,
        requestCode: Int,
    ) {
        val n = NotificationCompat.Builder(context, CHANNEL_TIMER)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(openAppIntent(route, requestCode))
            .build()
        notifySafely(id, n)
    }

    /**
     * 没有通知权限时 notify 会抛 SecurityException（API 33+），
     * 而番茄钟本身不该因为通知发不出去就崩 —— 所以吞掉。
     */
    private fun notifySafely(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // Android 13+ 拒绝通知权限时静默跳过，避免影响番茄钟核心计时
        } catch (_: Throwable) {
            // 兼容个别 ROM 通知服务异常
        }
    }

    private fun openAppIntent(route: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppRoutes.EXTRA_ROUTE, route)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, PomodoroService::class.java).setAction(action)
        return PendingIntent.getForegroundService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL_TIMER = "pomodoro_timer"
        const val CHANNEL_ALARM = "pomodoro_alarm"
        const val CHANNEL_CHIME = "pomodoro_chime"
        const val NOTIF_ID_TIMER = 1001
        const val NOTIF_ID_ALARM = 1002
        const val NOTIF_ID_CHIME = 1003
        const val NOTIF_ID_NOTE_SKIP = 1004
        const val NOTIF_ID_NOTE_ROOM = 1005
        const val NOTIF_ID_NOTE_TRACK = 1006
        private const val REQ_OPEN_FOCUS = 2001
        private const val REQ_OPEN_PROMPT_RUN = 2002
        private const val REQ_OPEN_PROMPT = 2003
    }
}
