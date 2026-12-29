package com.huelpocket.app.focus

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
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

    /** 提示音响起时是否叠加轻微震动（与 [hapticIntensity] 联动：>0 即开启） */
    @Volatile
    var vibrateOnPrompt: Boolean = true

    /** 番茄钟与随机提示音共用的触感轻震强度（0..100，步进 10；0 = 关闭） */
    @Volatile
    var hapticIntensity: Int = PromptHaptics.DEFAULT_HAPTIC_INTENSITY

    fun updateHapticIntensity(intensity: Int) {
        val clean = PromptHaptics.normalizeIntensity(intensity)
        hapticIntensity = clean
        vibrateOnPrompt = clean > 0
    }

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

/**
 * 番茄钟与随机提示音共用的触感轻震引擎：
 * - 走独立 VibratorManager 通道，看网课/刷视频时绝不抢占音频焦点、绝不暂停视频；
 * - 0..100 共 10 格强度同时缩放硬件振幅（24..255）与脉冲脉宽；
 * - 三套可盲辨节奏：随机第一声（柔和双轻震）、第二声（利落单震）、番茄完成（三连阶梯震）。
 */
object PromptHaptics {

    const val DEFAULT_HAPTIC_INTENSITY = 60

    /** 收敛到 0..100 的 10% 步进档位 */
    fun normalizeIntensity(raw: Int): Int {
        val clamped = raw.coerceIn(0, 100)
        return ((clamped + 5) / 10) * 10
    }

    /** 强度百分比（0..100）→ Android 线性马达振幅（0 或 24..255） */
    fun intensityToAmplitude(intensityPercent: Int): Int {
        val clean = normalizeIntensity(intensityPercent)
        if (clean <= 0) return 0
        return (18 + (clean * 237) / 100).coerceIn(24, 255)
    }

    /** 简洁档位标签 */
    fun tierLabel(intensityPercent: Int): String {
        val clean = normalizeIntensity(intensityPercent)
        return when {
            clean <= 0 -> "关闭"
            clean <= 30 -> "轻柔"
            clean <= 70 -> "适中"
            else -> "强劲"
        }
    }

    /** 随机提示音轻震：第一声柔和双轻震，第二声利落单震 */
    fun vibratePrompt(
        context: Context,
        isFirstChime: Boolean,
        intensityPercent: Int = PromptRuntime.hapticIntensity,
    ) {
        val clean = normalizeIntensity(intensityPercent)
        if (clean <= 0) return
        val amp = intensityToAmplitude(clean)
        val pulseMs = (28L + (clean * 32L) / 100L).coerceIn(28L, 60L)
        vibrateEffect(context) { hasAmp ->
            if (isFirstChime) {
                if (hasAmp) {
                    VibrationEffect.createWaveform(
                        longArrayOf(0L, pulseMs, 75L, pulseMs),
                        intArrayOf(0, amp, 0, amp),
                        -1,
                    )
                } else {
                    VibrationEffect.createWaveform(longArrayOf(0L, pulseMs, 75L, pulseMs), -1)
                }
            } else {
                val singleAmp = if (hasAmp) (amp + 12).coerceAtMost(255) else VibrationEffect.DEFAULT_AMPLITUDE
                VibrationEffect.createOneShot((pulseMs + 10L).coerceAtMost(72L), singleAmp)
            }
        }
    }

    /** 番茄钟阶段完成轻震：三连阶梯震，与随机提示音盲辨区分 */
    fun vibratePomodoroDone(
        context: Context,
        intensityPercent: Int = PromptRuntime.hapticIntensity,
    ) {
        val clean = normalizeIntensity(intensityPercent)
        if (clean <= 0) return
        val amp = intensityToAmplitude(clean)
        val softAmp = (amp * 72 / 100).coerceIn(24, 255)
        val baseMs = (34L + (clean * 34L) / 100L).coerceIn(34L, 68L)
        vibrateEffect(context) { hasAmp ->
            val timings = longArrayOf(0L, baseMs, 75L, baseMs + 18L, 75L, baseMs + 28L)
            if (hasAmp) {
                VibrationEffect.createWaveform(
                    timings,
                    intArrayOf(0, softAmp, 0, amp, 0, amp),
                    -1,
                )
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }
        }
    }

    /** 滑轨步进实时手感反馈：单点短震，振幅与时长随格位由轻变强、利落跟手 */
    fun vibrateStepPreview(context: Context, intensityPercent: Int) {
        val clean = normalizeIntensity(intensityPercent)
        if (clean <= 0) return
        val amp = intensityToAmplitude(clean)
        val ms = (22L + (clean * 30L) / 100L).coerceIn(22L, 52L)
        vibrateEffect(context) { hasAmp ->
            VibrationEffect.createOneShot(ms, if (hasAmp) amp else VibrationEffect.DEFAULT_AMPLITUDE)
        }
    }

    private inline fun vibrateEffect(
        context: Context,
        buildEffect: (hasAmplitudeControl: Boolean) -> VibrationEffect,
    ) {
        runCatching {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                ?: return@runCatching
            val vibrator = vm.defaultVibrator
            if (!vibrator.hasVibrator()) return@runCatching
            val effect = buildEffect(vibrator.hasAmplitudeControl())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // 使用 USAGE_ALARM：不受「响铃时不震动（vibrate_when_ringing=0）」拦截，
                // 且在前台滑轨调节、后台看网课、息屏状态下均能稳定发震。
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect)
            }
        }
    }
}
