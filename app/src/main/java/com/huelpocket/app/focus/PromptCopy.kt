package com.huelpocket.app.focus

/**
 * 随机提示音对用户说的那几句话，集中放一份。
 *
 * 设置弹窗（跟随番茄钟）、独立提示音页、以及「关于」页都引用这里的同一份文案 ——
 * 分开写迟早会漂移成两套说法。
 */

/** 原理条目：一条效应 + 一句解释。UI 侧把 [name] 加粗、[detail] 用正文色。 */
data class PromptPrinciple(val name: String, val detail: String)

/**
 * 三条原理。共同说明「为什么在专注途中插两声短提示是有依据的」，
 * 不是营销话术 —— 每条都对应一个心理学效应，措辞保持克制。
 */
val PROMPT_PRINCIPLES: List<PromptPrinciple> = listOf(
    PromptPrinciple(
        name = "神经重放",
        detail = "专注途中插入短暂微休息，有助于大脑快速巩固刚接触的内容并缓解疲劳。",
    ),
    PromptPrinciple(
        name = "变比率强化",
        detail = "提示时间不固定，更容易维持警觉度和专注状态。",
    ),
    PromptPrinciple(
        name = "蔡格尼克效应",
        detail = "把未完成任务拆进短时段推进，更容易顺势接续下去。",
    ),
)

/**
 * 使用步骤，按顺序读。
 *
 * 第 3 条特意写明「等状态变成音频保障运行中再息屏」—— 那是引擎真正拿到播放器的时刻，
 * 早于它息屏可能被系统掐掉媒体链路。
 */
val PROMPT_USAGE_TEXT: List<String> = listOf(
    "设定专注时长与随机间隔（默认 3–8 分钟），打开「随机提示」后先点「试听」，把媒体音量调到能听清的程度。",
    "听到提示音时，闭眼放松几秒，听到声音后再继续开始当前任务。",
    "开始专注后，等状态变成「音频保障运行中」再息屏或切到其他 App；暂停、休息或结束专注时会自动停音。",
)
