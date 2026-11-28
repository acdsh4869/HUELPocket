package com.huelpocket.app.focus

/**
 * 预设搭配组：一组「第一声 + 第二声」的成套组合，让用户一键选到听起来协调的搭配。
 *
 * 这些组合是按音色互补配的，不是随便凑的：
 *  - 第一声要「把人从屏幕里拉出来」但别惊吓，所以偏气声/暖色；
 *  - 第二声要「把注意力推回去」，所以偏清亮/短促；
 *  - 两声必须**音色明显不同**，用户闭着眼只听声音就得分辨「该歇」还是「该干活」。
 *
 * [matches] 是「当前选择是否就是这个预设」的唯一判据 —— 用户手动改了任一声之后，
 * 高亮自动消失（变成「自定义」），不需要额外记录「用户点过哪个预设」这种易失状态。
 */
enum class PromptPairPreset(
    val label: String,
    val first: FocusPromptSound,
    val second: FocusPromptSound,
) {
    /** 默认：空灵铺底 + 弹出收束，最不打扰又分得清 */
    CLASSIC("舒缓经典", FocusPromptSound.KONGLING, FocusPromptSound.TANCHU),

    /** 两个气泡音，音量最低、最不打断思路 */
    MINIMAL("低打扰极简", FocusPromptSound.MAOPAO, FocusPromptSound.MAOPAO_DING),

    /** 风琴的暖 + 灵动的亮，偏「有人陪着」的听感 */
    WARM("温暖琴音", FocusPromptSound.FENGQIN, FocusPromptSound.LINGDONG),
    ;

    fun matches(firstId: String?, secondId: String?): Boolean =
        firstId == first.stableId && secondId == second.stableId

    companion object {
        val DEFAULT = CLASSIC

        /** 当前搭配对应哪个预设；一个都不匹配就是「自定义」，返回 null */
        fun of(firstId: String?, secondId: String?): PromptPairPreset? =
            entries.firstOrNull { it.matches(firstId, secondId) }
    }
}
