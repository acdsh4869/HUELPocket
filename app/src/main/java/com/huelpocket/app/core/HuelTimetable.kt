package com.huelpocket.app.core

/**
 * 河南财经政法大学（HUEL）统一作息表。
 *
 * 这里是课表页、今天页和小组件共用的**唯一**节次来源：
 * 界面禁止再散落硬编码时间，新增/调整作息只改这一处。
 *
 * 数据来自用户提供的「课程时间设置」截图（每节 45 分钟，课间 10 分钟）。
 */
object HuelTimetable {

    /** 纯数字（节次/周次）：热路径常量，避免每次解析重建 Pattern。 */
    private val DIGITS_REGEX = Regex("""\d+""")

    /** 数字区间：`1-2` / `3~4` / `5到6` / `7至8` / `9—10`。 */
    private val RANGE_REGEX = Regex("""(\d+)\s*[-–—~到至]\s*(\d+)""")

    /** 单节作息；时间用当天分钟数存储，便于排序与“正在上课”判断。 */
    data class Period(
        val indexNo: Int,
        val nameZh: String,
        val startMinute: Int,
        val endMinute: Int,
        val dayPart: String,
        val segmentIndex: Int,
    )

    private fun period(
        index: Int,
        startH: Int,
        startM: Int,
        endH: Int,
        endM: Int,
        dayPart: String,
        segment: Int,
    ) = Period(
        indexNo = index,
        nameZh = "第${index}节",
        startMinute = startH * 60 + startM,
        endMinute = endH * 60 + endM,
        dayPart = dayPart,
        segmentIndex = segment,
    )

    val PERIODS: List<Period> = listOf(
        // 上午 5 节
        period(1, 8, 0, 8, 45, "上午", 1),
        period(2, 8, 55, 9, 40, "上午", 1),
        period(3, 9, 55, 10, 40, "上午", 1),
        period(4, 10, 50, 11, 35, "上午", 1),
        period(5, 11, 45, 12, 30, "上午", 1),
        // 下午 5 节
        period(6, 13, 30, 14, 15, "下午", 2),
        period(7, 14, 25, 15, 10, "下午", 2),
        period(8, 15, 25, 16, 10, "下午", 2),
        period(9, 16, 20, 17, 5, "下午", 2),
        period(10, 17, 15, 18, 0, "下午", 2),
        // 晚上 3 节
        period(11, 19, 0, 19, 45, "晚上", 3),
        period(12, 19, 50, 20, 35, "晚上", 3),
        period(13, 20, 40, 21, 25, "晚上", 3),
    )

    val PERIOD_COUNT: Int = PERIODS.size

    fun periodAt(index: Int): Period? = PERIODS.firstOrNull { it.indexNo == index }

    /** 480 -> "08:00" */
    fun clock(minute: Int): String {
        val m = ((minute % 1440) + 1440) % 1440
        return "%02d:%02d".format(m / 60, m % 60)
    }

    /** 节次的完整时间段，如 "08:00-08:45"；未知节次返回 null */
    fun timeRange(index: Int): String? {
        val p = periodAt(index) ?: return null
        return "${clock(p.startMinute)}-${clock(p.endMinute)}"
    }

    /**
     * 解析教务的节次字段。
     *
     * 按 `jcs` → `jc` **逐个尝试**，谁能真正解析出合法节次就采用谁：
     * `jcs` 常常是非空占位符（`"-"` / `"无"` / `"null"`），旧实现「第一个非空就收」
     * 会直接拿到 `"-"` 解析失败并退回 (1,1)，把周日晚课全部堆到第 1 行。
     *
     * 兼容：区间（`3-5` / `3-5节` / `第3-5节` / `11-12节`）、单节（`5` / `5节`）、
     * 逗号分隔（`1,2`）、连续多节（`11-12-13` / `11,12,13` → 取首尾 `11 to 13`）。
     *
     * ⚠️ 不按当前作息表的节次数做门禁：教务返回的节次可能超出用户自定义作息表
     * （如删节后），这里若把它判成非法就会退回 (1,1)，课程全部堆到第 1 行
     * ——正是「课程与节次时间对不上」的根因。渲染层负责把超范围节次吸附到最近行。
     */
    fun parseUnits(jc: String?, jcs: String?): Pair<Int, Int> {
        // 顺序固定：jcs → jc。占位符解析失败时继续尝试下一个字段（而不是直接回退）
        parseUnitsStrict(jcs)?.let { return it }
        parseUnitsStrict(jc)?.let { return it }
        return 1 to 1
    }

    /** 单个节次字段的严格解析；解析不出任何合法正整数节次时返回 null */
    private fun parseUnitsStrict(raw: String?): Pair<Int, Int>? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        // 连续多节写法："11-12-13" / "11,12,13" —— 直接取全部正整数中的首尾
        val nums = DIGITS_REGEX.findAll(text)
            .mapNotNull { it.value.toIntOrNull() }
            .filter { it >= 1 }
            .toList()
        if (nums.isEmpty()) return null

        val first = nums.first()
        val last = nums.last().takeIf { it >= first } ?: first
        return first to last
    }

    // ── 星期 ────────────────────────────────────────────────────────────

    /** 中文星期字 → ISO 星期（周一=1 … 周日=7）；按"先长后短"顺序匹配，避免误判 */
    private val WEEKDAY_ZH: List<Pair<String, Int>> = listOf(
        "一" to 1,
        "二" to 2,
        "三" to 3,
        "四" to 4,
        "五" to 5,
        "六" to 6,
        "日" to 7,
        "天" to 7,
    )

    /** 英文星期（忽略大小写）；sunday/sun → 7 */
    private val WEEKDAY_EN: List<Pair<String, Int>> = listOf(
        "sunday" to 7,
        "sun" to 7,
        "monday" to 1,
        "mon" to 1,
        "tuesday" to 2,
        "tue" to 2,
        "wednesday" to 3,
        "wed" to 3,
        "thursday" to 4,
        "thu" to 4,
        "friday" to 5,
        "fri" to 5,
        "saturday" to 6,
        "sat" to 6,
    )

    /**
     * 解析教务的星期字段，统一规整为 ISO **1..7**（周一=1 … 周日=7）。
     *
     * 解析顺序：`xqj` → [mappedXqj]（来自 `TimetableResponse.xqjmcMap[xqj]`）→ `xqjmc` → 兜底 1。
     *
     * 兼容写法（HUEL 正方实测都有出现过）：
     *  1. 数字：`"1".."7"` → 1..7；`"0"` → 7（正方/部分排课系统把周日编码成 0）；
     *  2. 中文：`"星期一"` / `"周一"` / `"星期日"` / `"星期天"` / `"周天"` / `"日"`；
     *  3. 末位数字：`"星期7"` / `"周7"` / `"星期0"` → 7；
     *  4. 英文：`"Sunday"` / `"Sun"`（忽略大小写）→ 7。
     *
     * 全都解析不出来时兜底 **1（周一）** —— 与旧实现 `xqj.toIntOrNull() ?: 1` 口径一致，
     * 保证不会因为一条脏数据把整门课丢掉（需要「是否真能识别」时用 [resolveWeekdayOrNull]）。
     */
    fun parseWeekday(xqj: String?, xqjmc: String? = null, mappedXqj: String? = null): Int =
        resolveWeekdayOrNull(xqj, xqjmc, mappedXqj) ?: 1

    /**
     * 与 [parseWeekday] 同一口径，但**解析不出来返回 null**（不兜底）。
     *
     * 上层用它统计/判断「这条记录到底有没有可识别的星期」：
     * `sjkList` 里的纯实践说明没有星期时段，硬兜底成周一就会凭空多出一节周一课。
     */
    fun resolveWeekdayOrNull(xqj: String?, xqjmc: String? = null, mappedXqj: String? = null): Int? {
        parseWeekdayStrict(xqj)?.let { return it }
        parseWeekdayStrict(mappedXqj)?.let { return it }
        parseWeekdayStrict(xqjmc)?.let { return it }
        return null
    }

    /** 单个字段的严格解析；解析不出来返回 null（交给调用方决定回退顺序） */
    internal fun parseWeekdayStrict(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        // 1) 纯数字（允许 "6.0" 这种带小数的脏值）：0 → 周日，1..7 原样
        val num = text.toDoubleOrNull()?.takeIf { it == it.toInt().toDouble() }?.toInt()
        if (num != null) {
            return when (num) {
                0 -> 7
                in 1..7 -> num
                else -> null
            }
        }

        // 2) 中文："星期日" / "周日" / "星期天" / "周天" / "日"
        WEEKDAY_ZH.firstOrNull { text.contains(it.first) }?.let { return it.second }

        // 3) 末位数字："星期7" / "周7" / "星期0"（只在含「星期 / 周」时启用，避免把课程名当星期）
        if (text.contains("星期") || text.contains("周")) {
            val lastDigit = text.lastOrNull { it.isDigit() }
            val digit = lastDigit?.digitToInt()
            if (digit != null) {
                return when (digit) {
                    0 -> 7
                    in 1..7 -> digit
                    else -> null
                }
            }
        }

        // 4) 英文："Sunday" / "Sun"（忽略大小写）
        val lower = text.lowercase()
        WEEKDAY_EN.firstOrNull { lower.contains(it.first) }?.let { return it.second }
        return null
    }

    // ── 周次 ────────────────────────────────────────────────────────────

    /** 周次上限：教务位图/文本都不会超过 64 周 */
    const val MAX_WEEKS: Int = 64

    /** 解析不出任何周次时的兜底周次（与学期默认 20 周口径一致，绝不静默丢课） */
    val FALLBACK_WEEKS: List<Int> = (1..20).toList()

    /**
     * 解析教务的周次，返回**升序去重**的教学周列表。
     *
     * 解析顺序：
     *  1. `oldzc` 位图（纯数字且 > 0）：第 n 位 = 第 n+1 周；
     *  2. `oldzc` 为空 / 非数字 / `"0"`（展开为空）时回退 `zcd` 文本：
     *     `"1-16周"`、`"5周"`、`"1-15周(单)"`、`"2-16周(双)"`、`"(双)2-8周"`、`"1-4周,7-10周"`；
     *  3. 两者都解析不出来 → [FALLBACK_WEEKS]（1..20），宁可多显示不可静默消失。
     *
     * 单双周过滤以**段内**是否含「单」/「双」为准（`"(双)2-8周"` 这种前缀写法也覆盖）。
     */
    fun parseWeeks(oldzc: String?, zcd: String? = null): List<Int> {
        val bitmap = oldzc?.trim()?.toLongOrNull()
        if (bitmap != null && bitmap > 0L) {
            val weeks = (0 until MAX_WEEKS)
                .filter { (bitmap shr it) and 1L == 1L }
                .map { it + 1 }
            if (weeks.isNotEmpty()) return weeks
        }
        val fromText = parseWeeksText(zcd)
        return fromText.ifEmpty { FALLBACK_WEEKS }
    }

    /**
     * 把周次文本解析成升序去重列表；解析不出来返回空表（由 [parseWeeks] 决定兜底）。
     *
     * 分隔符：逗号（中英文）、顿号、分号（中英文）都算一段的边界。
     */
    fun parseWeeksText(zcd: String?): List<Int> {
        val text = zcd?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val segments = text.split(',', '，', '、', ';', '；')
        val weeks = LinkedHashSet<Int>()
        segments.forEach { raw ->
            val seg = raw.trim()
            if (seg.isEmpty()) return@forEach
            // 单双周：段内出现"单"/"双"即整段按奇偶过滤（兼容 "(双)2-8周" 的前缀写法）
            val oddOnly = seg.contains("单")
            val evenOnly = seg.contains("双")
            // 只取数字与区间，忽略 "周"、括号、"第" 等装饰字符
            val range = RANGE_REGEX.find(seg)
            val singles = DIGITS_REGEX.findAll(seg).mapNotNull { it.value.toIntOrNull() }.toList()
            val candidates: List<Int> = if (range != null) {
                val a = range.groupValues[1].toIntOrNull()
                val b = range.groupValues[2].toIntOrNull()
                if (a != null && b != null) {
                    val lo = minOf(a, b)
                    val hi = maxOf(a, b)
                    (lo..hi).toList()
                } else {
                    singles
                }
            } else {
                singles
            }
            candidates.forEach { w ->
                if (w !in 1..MAX_WEEKS) return@forEach
                when {
                    oddOnly && !evenOnly && w % 2 == 0 -> Unit
                    evenOnly && !oddOnly && w % 2 == 1 -> Unit
                    else -> weeks.add(w)
                }
            }
        }
        return weeks.sorted()
    }
}
