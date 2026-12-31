package com.huelpocket.app.ui.today

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** 时间轴上一段的类型 */
enum class TimelineKind { COURSE, FOCUS, GAP }

/**
 * 时间轴上的一段。时间统一换算成"当天第几分钟"（0..1440），便于排序与渲染。
 *
 * 这里是**纯数据 + 纯计算**，不依赖 Android/Room，方便单测（见 TodayTimelineTest）。
 */
data class TimelineEntry(
    val kind: TimelineKind,
    /** 当天第几分钟 */
    val startMin: Int,
    val endMin: Int,
    val title: String = "",
    val subtitle: String = "",
    val colorArgb: Long? = null,
    /** COURSE：今天已经在这门课上专注的秒数 */
    val focusSeconds: Int = 0,
    /** GAP：这段空档里已经专注掉的秒数 */
    val usedSeconds: Int = 0,
    /** COURSE：课程+时段稳定备注键（供点击备注弹窗使用） */
    val noteKey: String? = null,
    /** COURSE：完整未截断教室文本 */
    val fullRoom: String? = null,
    /** COURSE：完整节次+时间文本 */
    val timeDetail: String? = null,
    /** COURSE：任课教师 */
    val teacherName: String? = null,
    /** COURSE：是否为考试安排（在日视图时间轴与顶卡高亮展示） */
    val isExam: Boolean = false,
) {
    val minutes: Int get() = (endMin - startMin).coerceAtLeast(0)

    /** 某一分钟是否落在这段里（左闭右开） */
    fun covers(minute: Int): Boolean = minute >= startMin && minute < endMin
}

/**
 * 时间轴渲染节点（纯计算产出，避免 Compose 遍历期间用可变旗标放错「现在」位置）。
 *
 * - 当 `nowMin` 落在某条事件内部时，不产生独立的 [NowIndicatorItem]，
 *   而是将 [EntryItem.ongoing] 置为 true，把当前时间锚定在该课程区间内部；
 * - 仅在非上课时段 / 课间空隙中插入 [NowIndicatorItem]；
 * - 首节点 [connectTop]=false、末节点 [connectBottom]=false，保证竖线首尾不冒头、中间不断裂。
 */
sealed interface TimelineRenderItem {
    val connectTop: Boolean
    val connectBottom: Boolean
    val gapAfterMinutes: Int

    data class EntryItem(
        val entry: TimelineEntry,
        val ongoing: Boolean,
        val progress: Float,
        override val connectTop: Boolean,
        override val connectBottom: Boolean,
        override val gapAfterMinutes: Int,
    ) : TimelineRenderItem

    data class NowIndicatorItem(
        val nowMin: Int,
        override val connectTop: Boolean,
        override val connectBottom: Boolean,
        override val gapAfterMinutes: Int,
    ) : TimelineRenderItem
}

/**
 * 「今天」页时间轴的构建规则。
 *
 * 一根轴回答一个问题：**我这一天长什么样**。轴上只放三类东西——
 * 上课（来自课表）、空档（课与课之间剩下的时间）、已完成的专注（来自番茄钟）。
 * 经典番茄钟 App 没有课表，也就没有"空档"这个概念，这是校园场景独有的东西。
 */
object TodayTimeline {

    /** 短于这个长度的空档不值得单独占一行 */
    const val MIN_GAP_MIN = 15

    /** 节点间最小/最大间距（dp），防止课间过挤或跨午休/晚课拉得过长 */
    const val MIN_GAP_DP = 10f
    const val MAX_GAP_DP = 44f

    /**
     * 取一段**固定长度**的静态切片（首页卡片不再内滑，只露 [maxCount] 条）。
     *
     * 选取规则：
     * - 列表本身不超过 [maxCount] 条：原样返回（避免无谓的复制）；
     * - 锚点优先「现在」指示节点，其次「进行中」条目，都没有就从第一条开始；
     * - 锚点尽量居**中**（前留 1 条已结束、后留 1 条接下来）；
     *   锚点在首位或末位时切片靠边站，不会出现"只有两条"的短切片。
     *
     * 切片是连续的（subList），首尾重新封口：首条 `connectTop = false`、
     * 末条 `connectBottom = false`，中间保持连接 —— 否则截断后的竖线会凭空冒头。
     */
    fun compactSlice(
        items: List<TimelineRenderItem>,
        maxCount: Int = 3,
    ): List<TimelineRenderItem> {
        if (maxCount <= 0) return emptyList()
        if (items.size <= maxCount) return items
        val anchor = items.indexOfFirst { it is TimelineRenderItem.NowIndicatorItem }
            .takeIf { it >= 0 }
            ?: items.indexOfFirst { it is TimelineRenderItem.EntryItem && it.ongoing }
                .takeIf { it >= 0 }
            ?: 0
        val start = when {
            anchor == 0 -> 0
            anchor == items.lastIndex -> (items.size - maxCount).coerceAtLeast(0)
            else -> (anchor - 1).coerceIn(0, items.size - maxCount)
        }
        return items.subList(start, start + maxCount).mapIndexed { index, item ->
            item.withConnectors(
                connectTop = if (index == 0) false else true,
                connectBottom = if (index == maxCount - 1) false else true,
            )
        }
    }

    /** 只改首尾连线标记，其余字段（含 gapAfterMinutes）原样保留。 */
    private fun TimelineRenderItem.withConnectors(
        connectTop: Boolean,
        connectBottom: Boolean,
    ): TimelineRenderItem = when (this) {
        is TimelineRenderItem.EntryItem -> copy(
            connectTop = connectTop,
            connectBottom = connectBottom,
        )
        is TimelineRenderItem.NowIndicatorItem -> copy(
            connectTop = connectTop,
            connectBottom = connectBottom,
        )
    }

    /**
     * 把课程与专注记录合成一根时间轴。
     *
     * - **空档只画在课与课之间**。早八前、末节课后不画空档：
     *   那两段时间由卡片顶部的提示负责——"下一节 10:00《…》· 40 分钟后，够一个番茄"、
     *   "今天的课已上完"。否则一天没课时会画出一条 14 小时的"空档"，纯噪音。
     * - 一节课都没有时不产生空档（这时由界面提示"今天没课"）。
     */
    fun build(
        courses: List<TimelineEntry>,
        focuses: List<TimelineEntry>,
        minGapMin: Int = MIN_GAP_MIN,
    ): List<TimelineEntry> {
        val cs = courses.filter { it.endMin > it.startMin }.sortedBy { it.startMin }
        val fs = focuses.filter { it.endMin > it.startMin }.sortedBy { it.startMin }
        if (cs.isEmpty() && fs.isEmpty()) return emptyList()

        // 相邻两节课之间剩下的时间就是一个可用的专注窗口
        val gaps = ArrayList<TimelineEntry>()
        cs.zipWithNext().forEach { (prev, next) ->
            if (next.startMin - prev.endMin >= minGapMin) {
                gaps += gapEntry(prev.endMin, next.startMin, fs)
            }
        }

        return (cs + gaps + fs).sortedWith(
            compareBy({ it.startMin }, { kindRank(it.kind) }),
        )
    }

    /**
     * 生成包含「现在」锚点规则、上下连线标记与真实课间间隔的渲染列表。
     */
    fun buildRenderItems(
        entries: List<TimelineEntry>,
        nowMin: Int,
    ): List<TimelineRenderItem> {
        if (entries.isEmpty()) return emptyList()
        val ordered = entries.sortedBy { it.startMin }
        val hasOngoing = ordered.any { it.covers(nowMin) }

        val rawNodes = ArrayList<RawNode>(ordered.size + 1)
        var nowInserted = false
        for (entry in ordered) {
            if (!hasOngoing && !nowInserted && entry.startMin > nowMin) {
                rawNodes += RawNode.Now(nowMin)
                nowInserted = true
            }
            rawNodes += RawNode.Entry(entry)
        }
        if (!hasOngoing && !nowInserted) {
            rawNodes += RawNode.Now(nowMin)
        }

        return rawNodes.mapIndexed { index, node ->
            val connectTop = index > 0
            val connectBottom = index < rawNodes.lastIndex
            val gapAfter = if (connectBottom) {
                (rawNodes[index + 1].startMin - node.endMin).coerceAtLeast(0)
            } else {
                0
            }
            when (node) {
                is RawNode.Entry -> {
                    val ongoing = node.entry.covers(nowMin)
                    val progress = if (ongoing) {
                        val span = node.entry.minutes.coerceAtLeast(1)
                        ((nowMin - node.entry.startMin).toFloat() / span).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    TimelineRenderItem.EntryItem(
                        entry = node.entry,
                        ongoing = ongoing,
                        progress = progress,
                        connectTop = connectTop,
                        connectBottom = connectBottom,
                        gapAfterMinutes = gapAfter,
                    )
                }
                is RawNode.Now -> TimelineRenderItem.NowIndicatorItem(
                    nowMin = node.nowMin,
                    connectTop = connectTop,
                    connectBottom = connectBottom,
                    gapAfterMinutes = gapAfter,
                )
            }
        }
    }

    /** 相邻节点间距（dp）：按真实间隔分钟数动态缩放，并钳制在合理上下限内。 */
    fun gapDpValue(gapMinutes: Int): Float =
        (MIN_GAP_DP + gapMinutes.coerceAtLeast(0) * 0.22f).coerceIn(MIN_GAP_DP, MAX_GAP_DP)

    /** 条目自身按时长微调的底部余量（dp），体现短专注与连堂长课的视觉体量差。 */
    fun durationExtraDpValue(durationMinutes: Int): Float =
        ((durationMinutes - 60).coerceAtLeast(0) * 0.08f).coerceIn(0f, 14f)

    private sealed class RawNode(val startMin: Int, val endMin: Int) {
        class Entry(val entry: TimelineEntry) : RawNode(entry.startMin, entry.endMin)
        class Now(val nowMin: Int) : RawNode(nowMin, nowMin)
    }

    private fun gapEntry(startMin: Int, endMin: Int, focuses: List<TimelineEntry>): TimelineEntry =
        TimelineEntry(
            kind = TimelineKind.GAP,
            startMin = startMin,
            endMin = endMin,
            title = "空档",
            // 只统计"开始于这段空档内"的专注，避免跨段重复计数
            usedSeconds = focuses.filter { it.startMin in startMin until endMin }
                .sumOf { it.minutes * 60 },
        )

    private fun kindRank(kind: TimelineKind): Int = when (kind) {
        TimelineKind.COURSE -> 0
        TimelineKind.GAP -> 1
        TimelineKind.FOCUS -> 2
    }

    /** 480 → "08:00" */
    fun clock(minute: Int): String {
        val m = ((minute % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    /** 80 → "1 小时 20 分"；45 → "45 分钟" */
    fun duration(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> "$r 分钟"
            r == 0 -> "$h 小时"
            else -> "$h 小时 $r 分"
        }
    }

    /** "08:00" / "8:00" → 480；解析不了返回 null */
    fun minuteOfDay(text: String?): Int? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        val parts = t.split(':')
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].take(2).toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    /** 时间戳 → 当天第几分钟（按本地时区） */
    fun minuteOfEpoch(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
        val t = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime()
        return t.hour * 60 + t.minute
    }
}
