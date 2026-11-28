package com.huelpocket.app.focus

import androidx.annotation.RawRes
import com.huelpocket.app.R

/**
 * 随机提示音的可选音源。
 *
 * [stableId] 是持久化的唯一标识 —— 一次专注的随机计划里必须带它，
 * 恢复/兜底重建后还是同款声音，不能「又随机一次」变成别的音。
 *
 * ## 怎么换音频
 *
 * 只需要两步，**不用改这里以外的任何代码**：
 * 1. 把新文件放进 `app/src/main/res/raw/`，文件名全小写（只允许 `a-z0-9_`）；
 * 2. 把对应枚举项的 `res` 指向新文件（或改 [AUDIO_RES] 映射表）。
 *
 * 硬性要求：时长 0.2–2.0 秒（超过 2 秒会被排期挤掉末尾提示）、无前导静音、
 * 响度约 -16 dB。详见 `docs/licenses/随机提示音素材.md`。
 */
enum class FocusPromptSound(
    val stableId: String,
    val label: String,
    @RawRes val res: Int,
) {
    /** 空灵：气声铺底、余韵长，最不打扰 */
    KONGLING("kongling", "空灵", R.raw.prompt_kongling),

    /** 灵动：跳跃的高音小点，短促轻快 */
    LINGDONG("lingdong", "灵动", R.raw.prompt_lingdong),

    /** 冒泡：单个气泡音，极短（0.25s），最接近「嗯」一声 */
    MAOPAO("maopao", "冒泡", R.raw.prompt_maopao),

    /** 冒泡叮：气泡 + 一声叮，比冒泡更明确 */
    MAOPAO_DING("maopaoding", "冒泡叮", R.raw.prompt_maopaoding),

    /** 弹出：有弹性的短促上扬，收尾干净 */
    TANCHU("tanchu", "弹出", R.raw.prompt_tanchu),

    /** 轻快：明亮快速的两三连音 */
    QINGKUAI("qingkuai", "轻快", R.raw.prompt_qingkuai),

    /** 风琴：暖色持续音，最「有温度」的一个 */
    FENGQIN("fengqin", "风琴", R.raw.prompt_fengqin),
    ;

    companion object {
        /** 旧素材：留着给老配置的 stableId 兜底，UI 里不再出现 */
        private val LEGACY: Map<String, FocusPromptSound> = mapOf(
            "ding_dong" to KONGLING,
            "low_ding" to MAOPAO,
            "message_4" to TANCHU,
            "chime" to QINGKUAI,
            "computer_chimes" to FENGQIN,
        )

        val DEFAULT = KONGLING

        /** 未知 / 旧版本遗留的 id 一律安全回退默认款，绝不崩 */
        fun of(stableId: String?): FocusPromptSound =
            entries.firstOrNull { it.stableId == stableId }
                ?: LEGACY[stableId]
                ?: DEFAULT
    }
}

/**
 * 音频资源映射表：`stableId` → `res/raw` 资源。
 *
 * 这张表是为了「直接替换音频文件」而留的单一改动点：
 * 想让「空灵」换成别的文件，只改这一行，不必碰枚举或 UI。
 *
 * 表里没有的 id 会回退到 [FocusPromptSound.of] 的 `res`，所以两者不会打架。
 */
val AUDIO_RES: Map<String, Int> = FocusPromptSound.entries.associate { it.stableId to it.res }
