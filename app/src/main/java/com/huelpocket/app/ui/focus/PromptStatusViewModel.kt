package com.huelpocket.app.ui.focus

import androidx.lifecycle.ViewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.focus.PromptEngine
import com.huelpocket.app.focus.StandaloneUi
import kotlinx.coroutines.flow.StateFlow

/**
 * 只读「独立随机提示音会话」运行态的轻量 ViewModel。
 *
 * 刻意不复用 [FocusViewModel]：后者构造时要拉统计、标签、课表课程名，
 * 而「今天」页只是想在卡片上显示一个倒计时和两个图标 —— 不该为它多查一遍数据库。
 */
class PromptStatusViewModel : ViewModel() {

    private val engine: PromptEngine = AppGraph.promptEngine

    val ui: StateFlow<StandaloneUi> = engine.standaloneUi

    fun pause() = engine.pauseStandalone()
    fun resume() = engine.resumeStandalone()
    fun stop() = engine.stopStandalone()
}
