package com.huelpocket.app.focus

/**
 * 随机提示音媒体服务启动与恢复的防闪退 / 防启动死循环纯逻辑判定。
 *
 * 抽成无 Android 依赖的纯函数，方便单测直接覆盖所有边界条件。
 */
object PromptRestoreGuard {

    private const val ACTION_MEDIA_BUTTON = "android.intent.action.MEDIA_BUTTON"

    /**
     * 启动恢复熔断条件：若某段会话上一次拉起媒体服务前落盘的「待确认启动标记」
     * 至今未被播放器进入 READY / 播放态清除，说明上一次启动在就绪前就异常中止（或崩溃），
     * 本次冷启动不再自动拉起同一会话的媒体服务，改为清理残留状态，杜绝启动死循环。
     */
    fun shouldAbortRestore(planSessionId: Long, pendingBootSessionId: Long): Boolean =
        planSessionId > 0L && pendingBootSessionId == planSessionId

    /** 仅当确实具备 WAKE_LOCK 权限时才启用 ExoPlayer `WAKE_MODE_LOCAL`，否则降级为 `WAKE_MODE_NONE` */
    fun shouldUseLocalWakeMode(hasWakeLockPermission: Boolean): Boolean = hasWakeLockPermission

    /**
     * 仅系统媒体按键广播交给 `MediaSessionService.onStartCommand`（其返回 `START_STICKY`）；
     * 本应用自定义控制 Intent 与系统粘性空 Intent 一律由 `FocusMediaService` 自处理并返回 `START_NOT_STICKY`，
     * 避免服务崩溃后被系统无限重启。
     */
    fun shouldDelegateToSuperOnStartCommand(action: String?): Boolean =
        action == ACTION_MEDIA_BUTTON
}
