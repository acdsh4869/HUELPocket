package com.huelpocket.app.focus

import androidx.annotation.RawRes
import com.huelpocket.app.R

/**
 * 随机提示音的可选音源：五款 CC0 本地素材（作者与来源见 docs/licenses/随机提示音素材.md）。
 *
 * [stableId] 是持久化的唯一标识 —— 一次专注的随机计划里必须带它，
 * 恢复/兜底重建后还是同款声音，不能"又随机一次"变成别的音。
 */
enum class FocusPromptSound(
    val stableId: String,
    val label: String,
    @RawRes val res: Int,
) {
    DING_DONG("ding_dong", "柔和双铃", R.raw.focus_prompt_ding_dong),
    LOW_DING("low_ding", "低音单铃", R.raw.focus_prompt_low_ding),
    MESSAGE_4("message_4", "简洁消息提示", R.raw.focus_prompt_message_4),
    CHIME("chime", "清亮 Chime", R.raw.focus_prompt_chime),
    COMPUTER_CHIMES("computer_chimes", "电脑风铃", R.raw.focus_prompt_computer_chimes),
    ;

    companion object {
        val DEFAULT = DING_DONG

        /** 未知 / 旧版本遗留的 id 一律安全回退默认款，绝不崩 */
        fun of(stableId: String?): FocusPromptSound =
            entries.firstOrNull { it.stableId == stableId } ?: DEFAULT
    }
}
