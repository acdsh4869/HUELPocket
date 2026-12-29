package com.huelpocket.app.focus

/**
 * 独立随机提示音会话的界面态。
 *
 * 与 [PromptGuard] 的分工：guard 说的是"音频保障链路现在是什么状态"，
 * 这里说的是"这段会话走到哪了"（剩余多久、进度多少、下一条提示还有多久）。
 * 两者不合并 —— 混成一个枚举就会出现"暂停时不知道剩余时间"这类信息丢失。
 *
 * 纯数据 + 纯函数，不依赖 Android，便于单测（见 StandaloneUiTest）。
 */
data class StandaloneUi(
    val active: Boolean = false,
    val paused: Boolean = false,
    val guard: PromptGuard = PromptGuard.OFF,
    val totalSeconds: Int = 0,
    val remainingSeconds: Int = 0,
    /** 0f..1f，已走过总时长的比例 */
    val progress: Float = 0f,
    /** 距离下一条提示音还有多少秒；null = 本段已经没有提示了 */
    val nextPromptInSeconds: Int? = null,
    /** 当前会话用的提示音中文名 */
    val soundLabel: String = "",
    /** 当前会话科目名（空串 = 自由专注） */
    val subjectLabel: String = "",
    /** 随机提示间隔上下限（分钟）与微休息时长（秒） */
    val minMinutes: Int = 3,
    val maxMinutes: Int = 8,
    val restSeconds: Int = RandomPrompts.MICRO_BREAK_SECONDS,
    /** 本轮已响过的微休息提示次数（按第一声计数） */
    val firedChimeCount: Int = 0,
    /** 正处于第一声→第二声微休息窗口时，剩余微休息秒数；否则 null */
    val microBreakRemainingSeconds: Int? = null,
    /** 第一声素材 stableId，用于播放页快速试听 */
    val soundFirstId: String = PromptPairPreset.CLASSIC.first.stableId,
    /** 提示音响起时是否叠加轻微震动 */
    val vibrateOnPrompt: Boolean = true,
) {
    val idle: Boolean get() = !active
}

object StandaloneUiFactory {

    fun of(
        snapshot: StandaloneSnapshot?,
        plan: PromptPlan?,
        nowMs: Long,
    ): StandaloneUi {
        if (snapshot == null || snapshot.idle) return StandaloneUi()
        val total = snapshot.plannedSeconds.coerceAtLeast(0)
        val elapsed = snapshot.elapsedMs(nowMs)
        val elapsedSec = (elapsed / 1000L).toInt()
        val remaining = ((total * 1000L - elapsed) / 1000L).coerceAtLeast(0L).toInt()
        val progress = if (total <= 0) {
            0f
        } else {
            (elapsed.toFloat() / (total * 1000f)).coerceIn(0f, 1f)
        }
        val matchingPlan = plan?.takeIf { it.sessionId == snapshot.sessionId }
        val next = matchingPlan
            ?.nextOffsetSeconds
            ?.let { (it - elapsedSec) }
            ?.coerceAtLeast(0)
        val firedChimes = matchingPlan?.offsetsSeconds?.indices?.count { idx ->
            idx % 2 == 0 && matchingPlan.offsetsSeconds[idx] <= elapsedSec
        } ?: 0
        val microBreakRemaining: Int? = matchingPlan?.let { p ->
            var found: Int? = null
            var i = 0
            while (i + 1 < p.offsetsSeconds.size) {
                val start = p.offsetsSeconds[i]
                val end = p.offsetsSeconds[i + 1]
                if (elapsedSec in start until end) {
                    found = (end - elapsedSec).coerceAtLeast(1)
                    break
                }
                i += 2
            }
            found
        }
        val cleanCfg = snapshot.config.sanitized()
        val firstSound = FocusPromptSound.of(cleanCfg.soundId)
        val secondSound = FocusPromptSound.of(cleanCfg.soundIdSecond)
        return StandaloneUi(
            active = true,
            paused = snapshot.pausedAt > 0L,
            // 真实 guard 由引擎在 emit 时覆盖（这里拿不到 _state，也不该依赖它）
            guard = PromptGuard.RUNNING,
            totalSeconds = total,
            remainingSeconds = remaining,
            progress = progress,
            nextPromptInSeconds = next,
            soundLabel = "${firstSound.label} → ${secondSound.label}",
            subjectLabel = cleanCfg.tagName.trim(),
            minMinutes = cleanCfg.minMinutes,
            maxMinutes = cleanCfg.maxMinutes,
            restSeconds = cleanCfg.restSeconds,
            firedChimeCount = firedChimes,
            microBreakRemainingSeconds = microBreakRemaining,
            soundFirstId = firstSound.stableId,
            vibrateOnPrompt = cleanCfg.vibrateOnPrompt,
        )
    }

    /** 01:30:00 / 90:00 这种大数字；超过 1 小时用 h:mm:ss */
    fun formatHms(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
    }

    /** "距离下次提示音预计还有 X 分钟"：向上取整，不显示"0 分钟" */
    fun nextPromptMinutesText(nextPromptInSeconds: Int?): String =
        nextPromptInSeconds?.let { "距离下次提示音预计还有 ${(it + 59) / 60} 分钟" }
            ?: "本段已没有待播放的提示音"

    /**
     * 会话结束时该往 `focus_sessions` 写多少秒。
     *
     * 口径和番茄钟一致：用 `elapsedMs`（扣掉暂停）而不是墙钟差 ——
     * 暂停期间去接水不算专注。不足 1 秒就是点错了 / 素材坏了，
     * 这种不该在统计里留一条 0 秒的记录。
     */
    fun settle(snapshot: StandaloneSnapshot?, nowMs: Long): StandaloneSettle {
        if (snapshot == null || snapshot.focusSessionId <= 0L) return StandaloneSettle.Drop
        val actual = (snapshot.elapsedMs(nowMs) / 1000L).toInt()
            .coerceIn(0, snapshot.plannedSeconds)
        return if (actual < 1) StandaloneSettle.Drop else StandaloneSettle.Close(actual)
    }
}

/** [StandaloneUiFactory.settle] 的结果：删掉还是按多少秒收尾 */
sealed interface StandaloneSettle {
    /** 没写记录、或者一秒都没走完 —— 不留痕 */
    data object Drop : StandaloneSettle

    /** 按 [actualSeconds] 收尾 */
    data class Close(val actualSeconds: Int) : StandaloneSettle
}
