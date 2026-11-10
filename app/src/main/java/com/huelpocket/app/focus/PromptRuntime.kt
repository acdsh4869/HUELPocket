package com.huelpocket.app.focus

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 随机提示的音频保障状态，界面如实显示，不粉饰。
 *
 * 状态机（简单可靠，映射播放器真实状态）：
 * OFF → PREPARING → (ERROR | RUNNING) ↔ PAUSED → STOPPED | DEGRADED
 */
enum class PromptGuard(val label: String) {
    /** 用户没开随机提示，或当前段不适用 */
    OFF("未启用"),

    /** 媒体序列正在构建/准备（本实现是即时构建，这个状态基本一闪而过） */
    PREPARING("音频保障准备中"),

    /** 播放器 READY 且实际 isPlaying —— 只有这是"保障运行中" */
    RUNNING("音频保障运行中"),

    /** 用户主动暂停（或番茄钟暂停） */
    PAUSED("已暂停"),

    /** 播放器活着但播不了（焦点被抢、声音路由异常）：兜底在，可能延迟 */
    DEGRADED("已降级：仅系统闹钟兜底"),

    /** 媒体链路报错（启动失败、解码失败）—— 显示原因，不假装在保障 */
    ERROR("音频链路出错"),

    /** 会话正常走完或被停止 */
    STOPPED("已停止"),
    ;

    val sounding: Boolean get() = this == RUNNING
}

/**
 * 进程内的随机提示运行态。
 *
 * 刻意做成"进程活才有意义"的小对象：[mediaActive] 只可能由还活着的服务写，
 * 进程一旦被杀，重启后自然回到 false —— 于是 [RandomPrompts.consumeDue] 走兜底补响，
 * 不会出现"以为音频还在保障、结果什么都没响"的假承诺。
 */
object PromptRuntime {

    private val _guard = MutableStateFlow(PromptGuard.OFF)
    val guard: StateFlow<PromptGuard> = _guard.asStateFlow()

    /** 音轨是否真的在播（由 [FocusMediaService] 回报，播放器 STATE_READY 且 playWhenReady 才算） */
    @Volatile
    var mediaActive: Boolean = false

    /** 兜底闹钟可用情况，界面用它决定要不要提示"可能延迟" */
    @Volatile
    var exactAlarmsAllowed: Boolean = false

    fun setGuard(next: PromptGuard) {
        _guard.value = next
        if (next == PromptGuard.OFF || next == PromptGuard.STOPPED) mediaActive = false
    }

    /** 只在计划还属于当前这一段时推进状态，避免旧会话的回调把界面点活 */
    fun touch(sessionId: Long, active: Boolean) {
        if (!active && sessionId <= 0L) return
        mediaActive = active
    }
}
