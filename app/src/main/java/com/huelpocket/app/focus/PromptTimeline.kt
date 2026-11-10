package com.huelpocket.app.focus

/**
 * 随机提示的媒体时间轴：把"随机会话内第几秒该响"翻译成
 * "ExoPlayer 播放列表里第几个条目、条目内第几毫秒"。
 *
 * 条目结构固定交替：静音 → 提示音 → 静音 → 提示音 → … → 收尾静音。
 * 静音条目长度 = 下一个提示起点 − 上一条提示音自身的时长，
 * 这样**每个提示的起点都严格落在 offsetsSeconds 上**，不靠播放器凑合。
 *
 * 纯逻辑、无 Android 依赖，回归见 PromptTimelineTest。
 */
class PromptTimeline(
    /** 提示起点（相对会话开始的毫秒），升序不重复 */
    val offsetsMs: List<Long>,
    /** 每条提示音自身的时长（毫秒），与 offsetsMs 一一对应 */
    val clipDurationsMs: List<Long>,
    /** 会话总时长（毫秒）；最后一条收尾静音补到这里 */
    val totalMs: Long,
) {
    init {
        require(offsetsMs.size == clipDurationsMs.size) { "offsets/clips 长度不一致" }
        require(totalMs > 0) { "totalMs 必须为正" }
        for (i in offsetsMs.indices) {
            require(clipDurationsMs[i] > 0) { "提示音时长必须为正" }
            if (i > 0) {
                require(offsetsMs[i] >= offsetsMs[i - 1] + clipDurationsMs[i - 1]) {
                    "提示音重叠"
                }
            }
        }
    }

    /** 播放列表条目数 = 静音与提示音交替，最后多一条收尾静音 */
    val itemCount: Int get() = offsetsMs.size * 2 + 1

    /** 第 [index] 个条目的时长（毫秒）；偶数下标 = 静音，奇数下标 = 提示音 */
    fun itemDurationMs(index: Int): Long = when {
        index < 0 || index >= itemCount -> 0L
        index == itemCount - 1 -> tailSilenceMs()
        index % 2 == 0 -> silenceDurationMs(index / 2)
        else -> clipDurationsMs[index / 2]
    }

    /** 第 [silenceIndex] 段静音（0 起）的时长 */
    private fun silenceDurationMs(silenceIndex: Int): Long {
        val start = if (silenceIndex == 0) 0L else offsetsMs[silenceIndex - 1] + clipDurationsMs[silenceIndex - 1]
        return (offsetsMs[silenceIndex] - start).coerceAtLeast(0L)
    }

    private fun tailSilenceMs(): Long {
        val last = offsetsMs.size
        if (last == 0) return totalMs
        val afterLastClip = offsetsMs[last - 1] + clipDurationsMs[last - 1]
        return (totalMs - afterLastClip).coerceAtLeast(0L)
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
        val (index, pos) = locate(elapsedMs)
        return index % 2 == 1
    }

    companion object {
        /**
         * 从"秒级随机计划"构建：offsetsSeconds + 每条提示音的实际时长（毫秒）。
         * 素材时长集中读取并缓存（同一素材时长恒定）。
         */
        fun of(
            offsetsSeconds: List<Int>,
            clipDurationsMs: List<Long>,
            totalSeconds: Int,
        ): PromptTimeline = PromptTimeline(
            offsetsMs = offsetsSeconds.map { it * 1000L },
            clipDurationsMs = clipDurationsMs,
            totalMs = totalSeconds * 1000L,
        )
    }
}
