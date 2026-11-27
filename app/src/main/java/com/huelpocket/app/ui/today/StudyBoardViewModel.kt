package com.huelpocket.app.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * 首页学情卡的数据源。
 *
 * 用 `observeRecords` 的 Flow 而不是一次性读：随机提示音/番茄钟结束时才写库，
 * Flow 会自动把首页热力图的今日格子点亮 —— 这正是"专注完立刻看到变化"的关键。
 */
class StudyBoardViewModel : ViewModel() {

    /** 和 FocusStatsViewModel 同口径：热力图最久 53 周，多留一点余量 */
    private val since = FocusStats.dayStart(
        FocusStats.dayKey(System.currentTimeMillis()).minusDays(400),
    )

    val records: StateFlow<List<FocusRecord>> = AppGraph.focusRepository
        .observeRecords(since)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tags: StateFlow<List<FocusTagEntity>> = AppGraph.focusRepository
        .observeTags()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
