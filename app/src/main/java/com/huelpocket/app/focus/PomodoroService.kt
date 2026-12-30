package com.huelpocket.app.focus

import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 番茄钟前台服务。
 *
 * 只用它做两件事：让系统别在后台把进程回收掉，以及把常驻通知显示出来。
 * **计时逻辑完全不在这里** —— 时间由墙钟算，服务被杀也只是通知没了，
 * 重新打开 App 后剩余时间照旧正确。
 */
class PomodoroService : Service() {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        android.util.Log.e(TAG, "Uncaught coroutine exception in PomodoroService", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private var observing: Job? = null
    private var pendingNextJob: Job? = null
    private var awaitingNextStart = false
    private var foregroundStarted = false

    private val engine get() = AppGraph.pomodoroEngine
    private val notifier get() = AppGraph.pomodoroNotifications

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifier.ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action != ACTION_NEXT) {
            awaitingNextStart = false
            pendingNextJob?.cancel()
            pendingNextJob = null
        }

        when (action) {
            ACTION_PAUSE -> engine.pause()
            ACTION_RESUME -> engine.resume()
            ACTION_SKIP -> engine.skip()
            ACTION_STOP -> engine.stop()
            ACTION_NEXT -> {
                awaitingNextStart = true
                engine.startNext()
            }
            ACTION_SYNC -> Unit // 只是把服务叫起来（比如进程恢复后）
        }

        val snapshot = engine.state.value
        // 只要通过 startForegroundService 拉起，无论最终是否需要立刻 stopSelf，
        // 都必须先挂上前台通知（仅在 onSuccess 时置位），否则 Android 12+ 会抛
        // ForegroundServiceDidNotStartInTimeException。
        if (!foregroundStarted) {
            val notification = if (snapshot.idle) {
                notifier.buildSyncPlaceholderNotification()
            } else {
                notifier.buildTimerNotification(
                    phase = snapshot.phase,
                    remainingSeconds = snapshot.remainingSeconds,
                    plannedSeconds = snapshot.snapshot.plannedSeconds,
                    tagName = snapshot.snapshot.tagName,
                    round = snapshot.snapshot.focusRound,
                    longBreakEvery = engine.longBreakEvery(),
                    running = snapshot.running,
                )
            }
            if (!promoteForeground(notification)) {
                return START_NOT_STICKY
            }
        }

        if (snapshot.idle) {
            if (action == ACTION_NEXT) {
                // startNext() 是异步落库后再发出新状态：保留短暂过渡窗口，超时仍空闲则自停
                pendingNextJob?.cancel()
                pendingNextJob = scope.launch {
                    delay(NEXT_START_GRACE_MS)
                    if (awaitingNextStart && engine.state.value.idle) {
                        awaitingNextStart = false
                        stopSelfSafely()
                    }
                }
            } else {
                stopSelfSafely()
                return START_NOT_STICKY
            }
        }

        if (observing == null) {
            observing = scope.launch {
                var lastRendered: String? = null
                engine.state.collect { ui ->
                    if (ui.idle) {
                        if (awaitingNextStart) return@collect
                        stopSelfSafely()
                        return@collect
                    }
                    awaitingNextStart = false
                    pendingNextJob?.cancel()
                    pendingNextJob = null

                    // 引擎每 500ms 发一次状态，但通知只需要在"秒数或运行状态变了"的时候更新 ——
                    // 否则通知栏每秒被写两次，费电还刷日志。
                    val fingerprint = "${ui.remainingSeconds}|${ui.running}|${ui.phase}|" +
                        "${ui.snapshot.tagName}|${ui.snapshot.plannedSeconds}|${ui.snapshot.focusRound}"
                    if (fingerprint == lastRendered) return@collect
                    lastRendered = fingerprint

                    val notification = notifier.buildTimerNotification(
                        phase = ui.phase,
                        remainingSeconds = ui.remainingSeconds,
                        plannedSeconds = ui.snapshot.plannedSeconds,
                        tagName = ui.snapshot.tagName,
                        round = ui.snapshot.focusRound,
                        longBreakEvery = engine.longBreakEvery(),
                        running = ui.running,
                    )
                    if (!foregroundStarted) {
                        if (!promoteForeground(notification)) return@collect
                    } else {
                        notifyTimerSafely(notification)
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun promoteForeground(notification: android.app.Notification): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        return runCatching {
            ServiceCompat.startForeground(
                this,
                PomodoroNotifications.NOTIF_ID_TIMER,
                notification,
                type,
            )
        }.onSuccess {
            foregroundStarted = true
            isForegroundActive = true
        }.onFailure { t ->
            android.util.Log.e(TAG, "startForeground failed", t)
            stopSelfSafely()
        }.isSuccess
    }

    private fun notifyTimerSafely(notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(this)
                .notify(PomodoroNotifications.NOTIF_ID_TIMER, notification)
        } catch (se: SecurityException) {
            android.util.Log.w(TAG, "notify timer denied", se)
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "notify timer failed", t)
        }
    }

    private fun stopSelfSafely() {
        awaitingNextStart = false
        pendingNextJob?.cancel()
        pendingNextJob = null
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        foregroundStarted = false
        isForegroundActive = false
        stopSelf()
    }

    override fun onDestroy() {
        isForegroundActive = false
        pendingNextJob?.cancel()
        pendingNextJob = null
        observing?.cancel()
        observing = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PomodoroService"
        private const val NEXT_START_GRACE_MS = 3_000L

        /** 标记当前前台服务是否处于活跃前台态，避免回前台时重复拉起 */
        @Volatile
        var isForegroundActive: Boolean = false
            private set

        const val ACTION_SYNC = "com.huelpocket.app.focus.SYNC"
        const val ACTION_PAUSE = "com.huelpocket.app.focus.PAUSE"
        const val ACTION_RESUME = "com.huelpocket.app.focus.RESUME"
        const val ACTION_SKIP = "com.huelpocket.app.focus.SKIP"
        const val ACTION_STOP = "com.huelpocket.app.focus.STOP"
        const val ACTION_NEXT = "com.huelpocket.app.focus.NEXT"
    }
}
