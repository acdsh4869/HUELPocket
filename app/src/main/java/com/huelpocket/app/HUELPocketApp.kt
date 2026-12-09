package com.huelpocket.app

import android.app.Application
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.reminder.ClassReminderScheduler
import com.huelpocket.app.reminder.LaundryReminderScheduler
import com.huelpocket.app.reminder.ReminderNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HUELPocketApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        AppGraph.tokenStore.warmUp()
        AppGraph.pomodoroNotifications.ensureChannels()

        // 番茄钟与独立随机提示音都可能在上一轮进程里就被杀了 —— 启动时把状态接回来。
        // 剩余时间都是用墙钟算的，所以"接回来"之后不用做任何补偿。
        appScope.launch {
            runCatching { AppGraph.pomodoroEngine.restore() }
            runCatching { AppGraph.promptEngine.restore() }
            // 提醒渠道必须在任何一次 notify 之前建好（否则通知会落到默认渠道、丢掉高优先级）
            runCatching { ReminderNotifications.ensureChannels(this@HUELPocketApp) }
            // 闹钟可能在上个进程里被系统清掉（更新/重启/被杀）：启动时按 DataStore 里的状态重排
            runCatching { ClassReminderScheduler.reschedule(this@HUELPocketApp) }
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
}
