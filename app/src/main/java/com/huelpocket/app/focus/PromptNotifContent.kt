package com.huelpocket.app.focus

/**
 * 常驻通知要显示什么 —— 纯数据 + 纯函数，不碰 Android，便于单测。
 *
 * ## 为什么不显示"下一条提示还有多久"
 *
 * 随机提示的间隔是随机的。把倒计时摆到通知栏上，用户就会盯着它等 ——
 * 那正好毁掉「随机打断、别惦记它」的设计意图。所以等待阶段只显示**已专注多久**，
 * 一个只会往上走的数字，不剧透下一次。
 *
 * ## 为什么用系统计时器而不是自己每秒刷新
 *
 * [usesChronometer] 为 true 时，通知只发一次，之后由 SystemUI 自己按 [whenMs]
 * 推算并绘制秒数。这样既有"秒秒在走"的实时感，又不用每秒 notify() 一次
 * （那会让通知栏每秒抖一次，也白白唤醒进程）。
 */
data class PromptNotifContent(
    val title: String,
    /** 正文；[usesChronometer] 时正文只放说明，秒数由系统画在右边 */
    val text: String,
    /** 是否让系统自己走表 */
    val usesChronometer: Boolean,
    /** 走表的基准时刻（epoch ms）：SystemUI 显示 now - whenMs */
    val whenMs: Long,
) {
    companion object {
        const val TITLE_RUNNING = "随机提示运行中"
        const val TITLE_BREAK = "微休息中"
        const val TITLE_PAUSED = "随机提示已暂停"

        /**
         * @param elapsedMs 已专注时长（暂停不推进的那把尺）
         * @param microBreakRemainingMs 微休息剩余毫秒；非 null = 正在第一声与第二声之间
         * @param paused 用户主动暂停
         * @param nowMs 当前墙钟，用于把 elapsed 换算成走表基准
         */
        fun of(
            elapsedMs: Long,
            microBreakRemainingMs: Long?,
            paused: Boolean,
            nowMs: Long,
        ): PromptNotifContent {
            val elapsed = elapsedMs.coerceAtLeast(0L)
            // 暂停优先：暂停时即便刚好卡在微休息里，也不该继续倒数
            if (paused) {
                return PromptNotifContent(
                    title = TITLE_PAUSED,
                    text = "已专注 ${StandaloneUiFactory.formatHms((elapsed / 1000L).toInt())} · 计时已停",
                    usesChronometer = false,
                    whenMs = nowMs,
                )
            }
            // 微休息：秒级倒数比"已专注"更有用 —— 用户正要决定什么时候睁眼
            if (microBreakRemainingMs != null) {
                val secs = ((microBreakRemainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                return PromptNotifContent(
                    title = TITLE_BREAK,
                    text = "闭眼休息 · 约 $secs 秒后继续",
                    usesChronometer = false,
                    whenMs = nowMs,
                )
            }
            // 正常等待：系统走表，只显示已专注时长
            return PromptNotifContent(
                title = TITLE_RUNNING,
                text = "已专注",
                usesChronometer = true,
                whenMs = nowMs - elapsed,
            )
        }
    }
}
