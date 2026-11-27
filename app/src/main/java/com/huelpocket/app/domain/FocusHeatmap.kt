package com.huelpocket.app.domain

import java.time.LocalDate

/** 热力图的一列（一周 7 天）。null = 还没到的日子，占位但不画内容 */
data class HeatmapWeek(val days: List<LocalDate?>) {
    val firstDay: LocalDate? get() = days.firstOrNull { it != null }
}

/**
 * 打卡热力图的网格计算。
 *
 * 借鉴 goodtime 的排布：**一列一周、周一在上**，横着滑 53 周。
 * 未来的日子留 null 占位而不是少画几个格子 —— 少了格子最后一列会矮一截，
 * 看起来像渲染出错。
 */
object FocusHeatmap {

    const val DEFAULT_WEEKS = 53

    fun build(today: LocalDate, weeks: Int = DEFAULT_WEEKS): List<HeatmapWeek> {
        if (weeks <= 0) return emptyList()
        val lastWeekStart = FocusStats.weekStart(today)
        val firstWeekStart = lastWeekStart.minusWeeks((weeks - 1).toLong())
        return (0 until weeks).map { w ->
            val weekStart = firstWeekStart.plusWeeks(w.toLong())
            HeatmapWeek(
                days = (0..6).map { offset ->
                    val day = weekStart.plusDays(offset.toLong())
                    if (day.isAfter(today)) null else day
                },
            )
        }
    }

    /** 这一列要不要标月份：这一周里出现了某个月的 1 号（一个月只会命中一次） */
    fun monthLabel(week: HeatmapWeek): String? {
        val day = week.days.filterNotNull().firstOrNull { it.dayOfMonth == 1 } ?: return null
        return "${day.monthValue}月"
    }

    /**
     * 热力档位 0..4 对应的主题色不透明度。
     * 0 = 不叠主题色、只用底色；1..4 = 20% / 40% / 70% / 100%。
     *
     * 单独成表而不是 when：以前 UI 与图例各自在 intensity() 之上再 `+ 0.2f`，
     * 实际色阶变成了 45/65/90/100，与设计值对不上；现在只有这一处定义，
     * 调用方直接取用，不会再分叉。
     */
    private val HEAT_ALPHAS = floatArrayOf(0f, 0.2f, 0.4f, 0.7f, 1f)

    /** 强度叠色系数（0..1）。0 档不叠色，只留底色 —— 所以"这天没学"和"这天学了一点"一眼能分开。 */
    fun intensity(tier: Int): Float = HEAT_ALPHAS[tier.coerceIn(0, HEAT_ALPHAS.lastIndex)]

    /** 连续打卡天数（从今天往前数，今天没学就返回 0） */
    fun streak(secondsByDay: Map<LocalDate, Int>, today: LocalDate): Int {
        var day = today
        var n = 0
        while ((secondsByDay[day] ?: 0) > 0) {
            n++
            day = day.minusDays(1)
        }
        return n
    }
}
