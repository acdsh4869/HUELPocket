package com.huelpocket.app.domain

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

/** 一天里的时段：用来回答"我是上午效率高还是晚上效率高" */
enum class DaySlot(val label: String) {
    MORNING("上午"),   // 04:00–11:59（凌晨那段归上午，和 FocusStats 的 4 点起算一致）
    AFTERNOON("下午"), // 12:00–17:59
    EVENING("晚上"),   // 18:00–23:59
    ;

    companion object {
        /**
         * 凌晨（0–3 点）归上午，和 [FocusStats] 以 4 点为界划分“一天”的口径一致：
         * 凌晨两点学的那段，直觉上也属于“今天上午”而不是“晚上”。
         */
        fun of(hour: Int): DaySlot = when (hour) {
            in 0..11 -> MORNING
            in 12..17 -> AFTERNOON
            else -> EVENING
        }
    }
}

/** 科目分布条的一段 */
data class SubjectSlice(
    val name: String,
    val seconds: Int,
    /** 0 = 用主题色序列（「其他」和没设色的标签） */
    val colorArgb: Int = 0,
) {
    /** 在整条里的占比 0f..1f */
    fun ratio(total: Int): Float = if (total <= 0) 0f else seconds.toFloat() / total
}

/** 明细列表的类型标签：这一段是番茄钟还是随机提示音 */
enum class RecordKind(val label: String) {
    POMODORO("番茄钟"),
    PROMPT("随机提示音"),
}

/**
 * 学情看板的纯逻辑层：科目分布、时段分布、百分比凑整、趣味文案。
 *
 * 全部是纯函数，不碰 Android / Compose / Room —— 这样口径能被单测钉死，
 * 界面里只剩排版。数据来源仍然是 [FocusRecord]，和 [FocusStats] 同一份。
 */
object StudyBoard {

    /** 首页热力图卡片默认展示的周数：13 周 ≈ 近 3 个月，一屏放得下 */
    const val HOME_WEEKS = 13

    /** 详情页可切换的两档 */
    const val DETAIL_WEEKS_RECENT = 13
    const val DETAIL_WEEKS_YEAR = 53

    /** 558 分钟 = 院线版《指环王》三部曲（178 + 179 + 201） */
    private const val LORD_OF_THE_RINGS_MINUTES = 558f

    /**
     * 判定一条记录属于哪种专注方式。
     *
     * [promptContextRef] 由调用方传入（UI 层传 `PromptEngine.CONTEXT_REF_PROMPT`）——
     * domain 包不能反向依赖 focus 包，所以这里不 import 那个常量，
     * 否则 domain → focus 会形成循环依赖的方向。
     */
    fun recordKind(record: FocusRecord, promptContextRef: String): RecordKind =
        if (promptContextRef.isNotBlank() && record.contextRef == promptContextRef) {
            RecordKind.PROMPT
        } else {
            RecordKind.POMODORO
        }

    /**
     * 科目分布：直接复用 [FocusStats.byTag] 的口径，只做两件事 ——
     * ① 只留前 [limit] 个（默认 4），剩下的合并成「其他」，避免堆叠条碎成十几段；
     * ② 从 tagId → colorArgb 的映射里取色。
     */
    fun subjects(
        records: List<FocusRecord>,
        colorOf: (tagId: Long?) -> Int = { 0 },
        limit: Int = 4,
    ): List<SubjectSlice> {
        val totals = FocusStats.byTag(records)
        if (totals.isEmpty()) return emptyList()
        if (limit <= 0) return emptyList()
        val head = totals.take(limit).map { t ->
            SubjectSlice(t.tagName, t.totals.seconds, colorOf(t.tagId))
        }
        val rest = totals.drop(limit)
        if (rest.isEmpty()) return head
        return head + SubjectSlice("其他", rest.sumOf { it.totals.seconds }, 0)
    }

    /**
     * 时段分布：把每条记录按其 `startedAt` 落在哪个 [DaySlot] 累加。
     *
     * 跨时段的记录按开始时刻归属（不切分）—— 切分会让"一条 90 分钟的晚间专注"
     * 变成 60+30 两段，反而看不出"我晚上在学"。
     */
    fun bySlot(records: List<FocusRecord>, zone: ZoneId = FocusStats.zone()): Map<DaySlot, Int> {
        val out = linkedMapOf<DaySlot, Int>()
        DaySlot.entries.forEach { out[it] = 0 }
        FocusStats.focusRecords(records).forEach { r ->
            val hour = LocalTime.ofInstant(Instant.ofEpochMilli(r.startedAt), zone).hour
            val slot = DaySlot.of(hour)
            out[slot] = (out[slot] ?: 0) + r.actualSeconds
        }
        return out
    }

    /** 时段分布里最长的那个；全为 0 时返回 null */
    fun busiestSlot(records: List<FocusRecord>, zone: ZoneId = FocusStats.zone()): DaySlot? =
        bySlot(records, zone).maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key

    /**
     * 把一组秒数换算成**加起来正好 100** 的百分比。
     *
     * 先各取下整，再把剩下的几个点按小数部分从大到小补给排名靠前的项。
     * 不这么做就会出现 `40% + 30% + 29% = 99%` —— 用户一定会来问。
     */
    fun percentages(seconds: List<Int>): List<Int> {
        val positive = seconds.map { it.coerceAtLeast(0) }
        val total = positive.sum()
        if (total <= 0) return positive.map { 0 }
        val exact = positive.map { it.toDouble() * 100.0 / total }
        val floors = exact.map { floor(it).toInt() }.toMutableList()
        var remainder = 100 - floors.sum()
        // 余数按小数部分从大到小补；同小数时索引小的优先，保证结果稳定
        val order = exact.indices.sortedWith(
            compareByDescending<Int> { exact[it] - floor(exact[it]) }.thenBy { it },
        )
        var i = 0
        while (remainder > 0 && order.isNotEmpty()) {
            floors[order[i % order.size]] += 1
            remainder--
            i++
        }
        return floors
    }

    /**
     * 趣味文案：把累计秒数换算成"看完了 X 部《指环王》"。
     *
     * 不足 1 部时给"还差多久"的鼓励话；0 秒给空串（调用方据此不显示这一行）。
     */
    fun movieQuip(totalSeconds: Int): String {
        if (totalSeconds <= 0) return ""
        val movies = totalSeconds / 60f / LORD_OF_THE_RINGS_MINUTES
        return when {
            movies >= 1f -> "你的专注时长相当于看完了 ${formatOneDecimal(movies)} 部《指环王》"
            else -> {
                val need = ((LORD_OF_THE_RINGS_MINUTES * 60) - totalSeconds).toInt()
                "再攒 ${need / 60 + 1} 分钟，就够看完一部《指环王》了"
            }
        }
    }

    /** 首页大字号：累计时长用小时为单位，不足 1 小时显示分钟 */
    fun bigDuration(totalSeconds: Int): String {
        if (totalSeconds <= 0) return "0 分钟"
        return if (totalSeconds < 3600) {
            "${totalSeconds / 60} 分钟"
        } else {
            formatOneDecimal(totalSeconds / 3600f) + " 小时"
        }
    }

    /** 时长的「数值」与「单位」两段：给 KPI 卡片用大小字号分排，避免单位被折到下一行。 */
    data class DurationParts(val value: String, val unit: String)

    /**
     * 与 [bigDuration] 同源，只是把数字和单位拆开。
     *
     * KPI 卡片必须用这个：单串交给 30sp 的 headlineSmall 会在 167dp 宽的格子里断行
     * （"8 分钟" 断成 "8 分" / "钟"），而 "45.5 小时" 更是必断。
     * 拆成两段后数字可 maxLines=1 + softWrap=false，单位用小字号跟基线。
     */
    fun bigDurationParts(totalSeconds: Int): DurationParts = when {
        totalSeconds <= 0 -> DurationParts("0", "分钟")
        totalSeconds < 3600 -> DurationParts((totalSeconds / 60).toString(), "分钟")
        else -> DurationParts(formatOneDecimal(totalSeconds / 3600f), "小时")
    }

    /** "45.5" 这种一位小数；整数时不带 ".0"。Locale.US 是必须的 —— 否则某些区域会输出 "45,5" */
    fun formatOneDecimal(v: Float): String {
        val rounded = (v * 10f).roundToInt() / 10f
        return if (rounded == rounded.toInt().toFloat()) {
            rounded.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
    }
}
