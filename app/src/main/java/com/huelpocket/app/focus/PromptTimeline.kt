package com.huelpocket.app.focus

/**
 * 提示音时间轴：静音与提示音严格奇偶交替。
 *
 * [offsetsMs] 是「展开后」的提示音起点。一组两声在列表里是两个相邻元素，
 * 因此第 n 个提示音（下标 n）的音源由 n 的奇偶决定：偶数第一声、奇数第二声。
 */
class PromptTimeline(
    /** 提示起点（相对会话开始的毫秒），升序不重复 */
    val offsetsMs: List<Long>,
    /** 每条提示音自身的时长（毫秒），与 offsetsMs 一一对应 */
    val clipDurationsMs: List<Long>,
    /** 会话总时长（毫秒）；最后一条收尾静音补到这里 */
    val totalMs: Long,
    /**
     * 启动音：会话一开始就响的那一声，不占用 [offsetsMs] 的位置。
     *
     * 0 = 无启动音（恢复会话时传 0：用户不是刚点的开始，不该再响一次）。
     * 它放在时间轴**最前面**、占满 [offsetMs] 之前的那段空白，所以不会挤掉任何
     * 计划内的提示音，也不会让原有提示音的绝对时刻发生位移。
     */
    val startClipMs: Long = 0L,
) {
    init {
        require(offsetsMs.size == clipDurationsMs.size) { "offsets/clips 长度不一致" }
        require(totalMs > 0) { "totalMs 必须为正" }
        require(startClipMs >= 0) { "startClipMs 不能为负" }
        for (i in offsetsMs.indices) {
            require(clipDurationsMs[i] > 0) { "提示音时长必须为正" }
            if (i > 0) {
                require(offsetsMs[i] >= offsetsMs[i - 1] + clipDurationsMs[i - 1]) {
                    "提示音重叠"
                }
            }
        }
        // 启动音必须塞得进第一段静音里，否则会和第一个提示音重叠
        if (startClipMs > 0 && offsetsMs.isNotEmpty()) {
            require(startClipMs <= offsetsMs[0]) {
                "启动音（${startClipMs}ms）比第一段静音（${offsetsMs[0]}ms）还长，会压到第一个提示音"
            }
        }
    }

    /** 播放列表条目数 = 静音与提示音交替，最后多一条收尾静音；有启动音时最前面再多一条 */
    val itemCount: Int get() = startShift + offsetsMs.size * 2 + 1

    /** 第 [index] 个条目的时长（毫秒）；偶数下标 = 静音，奇数下标 = 提示音 */
    fun itemDurationMs(index: Int): Long = when {
        index < 0 || index >= itemCount -> 0L
        hasStartClip && index == 0 -> startClipMs
        index == itemCount - 1 -> tailSilenceMs()
        // 有启动音时，真正的条目从下标 1 起算，奇偶性整体平移
        (index - startShift) % 2 == 0 -> silenceDurationMs((index - startShift) / 2)
        else -> clipDurationsMs[(index - startShift) / 2]
    }

    /** 启动音条目占掉的位置数（0 或 1） */
    private val startShift: Int get() = if (hasStartClip) 1 else 0

    private val hasStartClip: Boolean get() = startClipMs > 0 && offsetsMs.isNotEmpty()

    /**
     * 条目 [index] 的种类。
     *
     * 以前这里靠「下标奇偶 + startShift 平移」隐式推导，结果启动音被当成静音
     * （`index < startShift` 直接返回 false，于是落到静音分支），点「开始」响的
     * 其实是 679ms 空白 —— 监听器里 `isPlaying=true`、`items` 也对得上，但没声音。
     * 所以改成显式枚举：谁能出声、谁不能，一眼可见，不用心算平移。
     */
    fun itemKindAt(index: Int): PromptItemKind = when {
        index < 0 || index >= itemCount -> PromptItemKind.SILENCE
        // 启动音在最前面，它是真素材（要出声），不是静音
        hasStartClip && index == 0 -> PromptItemKind.START_CLIP
        // 收尾静音：最后一条，补到 totalMs
        index == itemCount - 1 -> PromptItemKind.SILENCE
        (index - startShift) % 2 == 0 -> PromptItemKind.SILENCE
        else -> PromptItemKind.CLIP
    }

    /** 条目 [index] 是否要出声（启动音或计划内提示音） */
    fun isClipItem(index: Int): Boolean = itemKindAt(index) != PromptItemKind.SILENCE

    /**
     * 条目 [index] 对应的提示音序号（0 起，即 [offsetsMs] 的下标）。
     * 只有 [itemKindAt] 为 [PromptItemKind.CLIP] 的条目才有意义；
     * [PromptItemKind.START_CLIP] 不属于任何计划内的提示音。
     */
    fun clipIndexAt(index: Int): Int = (index - startShift) / 2

    /** 第 [silenceIndex] 段静音（0 起）的时长 */
    private fun silenceDurationMs(silenceIndex: Int): Long {
        val start = if (silenceIndex == 0) {
            // 启动音吃掉了开头的一部分静音，剩余静音从它结束处算
            startClipMs
        } else {
            offsetsMs[silenceIndex - 1] + clipDurationsMs[silenceIndex - 1]
        }
        return (offsetsMs[silenceIndex] - start).coerceAtLeast(0L)
    }

    private fun tailSilenceMs(): Long {
        val last = offsetsMs.size
        if (last == 0) return totalMs
        val afterLastClip = offsetsMs[last - 1] + clipDurationsMs[last - 1]
        return (totalMs - afterLastClip).coerceAtLeast(0L)
    }

    /**
     * 时间轴条目下标 → **播放列表**下标。
     *
     * 两者不一定相等：时长为 0 的静音条目不会进播放列表（`SilenceMediaSource(0)` 是空条目，
     * 只会把播放器卡住），而 [locate] / [itemStartMs] 是按时间轴下标算的。
     * 启动音刚好占满第一段静音（或两条提示音首尾相接）时就会出现这种 0 时长静音，
     * 不换算就会 seek 到错位置 —— 表现为“恢复后提示音提前/推迟响”。
     */
    fun playlistIndexAt(index: Int): Int {
        var n = 0
        for (i in 0 until index.coerceIn(0, itemCount)) {
            if (itemDurationMs(i) > 0) n++
        }
        return n
    }

    /**
     * [playlistIndexAt] 的反向换算：播放列表下标 → 时间轴条目下标。
     *
     * 播放器只知道自己在第几个**播放列表**条目里，而 [locate] / [elapsedAt]
     * 用的是**时间轴**下标。0 时长条目被跳过时两者不等，所以进度换算必须走这里，
     * 否则通知里的「已专注时长」会跳一段。
     */
    fun timelineIndexAt(playlistIndex: Int): Int {
        var n = 0
        for (i in 0 until itemCount) {
            if (itemDurationMs(i) > 0) {
                if (n == playlistIndex) return i
                n++
            }
        }
        return (itemCount - 1).coerceAtLeast(0)
    }

    /**
     * 微休息窗口（第一声之后、第二声之前的静音）还剩多少毫秒；不在窗口内返回 null。
     *
     * 常驻通知靠它把标题切成「微休息中」。窗口的边界刻意用**素材结束**算起点，
     * 而不是用第一声的起点 —— 第一声还在响的时候不该说「微休息中」。
     */
    fun microBreakRemainingMs(elapsedMs: Long): Long? {
        var i = 0
        // offsets 是成对的：偶数下标第一声、奇数下标第二声，微休息夹在同一组两声之间
        while (i + 1 < offsetsMs.size) {
            val start = offsetsMs[i] + clipDurationsMs[i]
            val end = offsetsMs[i + 1]
            if (end > start && elapsedMs >= start && elapsedMs < end) return end - elapsedMs
            i += 2
        }
        return null
    }

    /** 条目起点（在全局时间轴上的毫秒偏移） */
    fun itemStartMs(index: Int): Long {
        var acc = 0L
        for (i in 0 until index) acc += itemDurationMs(i)
        return acc
    }

    /**
     * 全局 elapsed（暂停不推进的那把尺）→ (条目下标, 条目内位置)。
     * [elapsedMs] 超过会话末尾时收敛到最后一格。
     */
    fun locate(elapsedMs: Long): Pair<Int, Long> {
        val e = elapsedMs.coerceIn(0L, totalMs - 1)
        var index = 0
        var acc = 0L
        while (index < itemCount - 1) {
            val d = itemDurationMs(index)
            if (e < acc + d) return index to (e - acc)
            acc += d
            index++
        }
        return (itemCount - 1) to (e - acc).coerceAtLeast(0L)
    }

    /** 反向：条目 + 条目内位置 → 全局 elapsed。用于恢复/闹钟校正 */
    fun elapsedAt(index: Int, positionMs: Long): Long {
        if (index !in 0 until itemCount) return 0L
        return itemStartMs(index) + positionMs.coerceIn(0L, itemDurationMs(index))
    }

    /** 某个全局时刻是否正落在提示音条目里（用于判断"这一声该不该响"） */
    fun isInsideClip(elapsedMs: Long): Boolean {
        val (index, _) = locate(elapsedMs)
        // 启动音也算"在响"：它确实出声，不该被当成静音
        return itemKindAt(index) != PromptItemKind.SILENCE
    }

    /** 某个全局时刻是否正落在启动音里 */
    fun isInsideStartClip(elapsedMs: Long): Boolean =
        hasStartClip && elapsedMs >= 0 && elapsedMs < startClipMs

    companion object {
        /**
         * 从"秒级随机计划"构建：offsetsSeconds + 每条提示音的实际时长（毫秒）。
         * 素材时长集中读取并缓存（同一素材时长恒定）。
         */
        fun of(
            offsetsSeconds: List<Int>,
            clipDurationsMs: List<Long>,
            totalSeconds: Int,
            startClipMs: Long = 0L,
        ): PromptTimeline = PromptTimeline(
            offsetsMs = offsetsSeconds.map { it * 1000L },
            clipDurationsMs = clipDurationsMs,
            totalMs = totalSeconds * 1000L,
            startClipMs = startClipMs,
        )
    }
}

/**
 * 时间轴条目的种类。
 *
 * 存在这个枚举的理由：三种条目在播放列表里的处理**互不相同**，
 * 靠下标算术隐式区分出过一次真实事故（启动音被当成静音，点开始没声音）。
 */
enum class PromptItemKind {
    /** 静音段（含收尾静音）：不进音频源，或进 SilenceMediaSource */
    SILENCE,

    /** 会话开头那一声「已启动」，用第二声音色 */
    START_CLIP,

    /** 计划内的提示音（第一声 / 第二声交替） */
    CLIP,
}
