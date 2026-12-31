package com.huelpocket.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.reminder.ClassReminderScheduler
import com.huelpocket.app.reminder.ExamReminderScheduler
import com.huelpocket.app.reminder.LaundryReminderScheduler
import com.huelpocket.app.reminder.ReminderNotifications
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HUELPocketApp : Application() {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        android.util.Log.e(TAG, "Uncaught coroutine exception in appScope", throwable)
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val startedActivities = AtomicInteger(0)

    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) {
                    if (startedActivities.incrementAndGet() > 0) {
                        isAppInForeground = true
                    }
                }
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) {
                    val remaining = startedActivities.decrementAndGet().coerceAtLeast(0)
                    if (remaining == 0) {
                        startedActivities.set(0)
                        isAppInForeground = false
                    }
                }
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
        AppGraph.tokenStore.warmUp()

        // 番茄钟与独立随机提示音都可能在上一轮进程里就被杀了 —— 在 IO 线程把状态接回来，不阻塞冷启动主线程。
        // 若本次进程是由后台广播/小组件/闹钟拉起（isAppInForeground=false），仅恢复状态与闹钟兜底，
        // 绝不在后台调用 startForegroundService（防 Android 12–16 ForegroundServiceStartNotAllowedException）；
        // 用户回到前台时由 MainActivity.onStart() 安全补齐前台服务。
        appScope.launch {
            runCatching { AppGraph.pomodoroNotifications.ensureChannels() }
            // 提醒渠道必须在任何一次 notify 之前建好（否则通知会落到默认渠道、丢掉高优先级）
            runCatching { ReminderNotifications.ensureChannels(this@HUELPocketApp) }
            val canStartFgs = isAppInForeground
            runCatching { AppGraph.pomodoroEngine.restore(canStartForeground = canStartFgs) }
            runCatching { AppGraph.promptEngine.restore(canStartForeground = canStartFgs) }
            // 闹钟可能在上个进程里被系统清掉（更新/重启/被杀）：启动时按 DataStore 里的状态重排
            runCatching { ClassReminderScheduler.reschedule(this@HUELPocketApp) }
            runCatching { ExamReminderScheduler.reschedule(this@HUELPocketApp) }
            runCatching { LaundryReminderScheduler.restoreOrPrune(this@HUELPocketApp) }
        }
    }

    /**
     * 内存回收：退到后台（TRIM_MEMORY_UI_HIDDEN）及更高等级时，
     * 把 WebView 池里**空闲**的实例全部回收（正在展示的实例不动，见 [EmbeddedWebViewPool.trimIdle]）。
     * 回收前会 flush Cookie，登录态不丢。
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching { com.huelpocket.app.ui.web.EmbeddedWebViewPool.trimIdle() }
        }
    }

    /** 系统内存吃紧：同样只回收空闲 WebView */
    override fun onLowMemory() {
        super.onLowMemory()
        runCatching { com.huelpocket.app.ui.web.EmbeddedWebViewPool.trimIdle() }
    }

    companion object {
        private const val TAG = "HUELPocketApp"

        @Volatile
        var isAppInForeground: Boolean = false
            private set
    }
}
