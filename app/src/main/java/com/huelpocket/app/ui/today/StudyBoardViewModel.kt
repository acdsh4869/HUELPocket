package com.huelpocket.app.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.domain.FocusRecord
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

    /**
     * 读**全量历史**（从 0 开始），不截断到最近 400 天。
     *
     * 首页学情卡上的累计数字是真·累计，一年前的记录不能在满 400 天时凭空减少；
     * 热力图只画 13 周（[com.huelpocket.app.domain.StudyBoard.HOME_WEEKS]），
     * 按日期键切片，数据多不会多画格子。
     */
    val records: StateFlow<List<FocusRecord>> = AppGraph.focusRepository
        .observeRecords(0L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tags: StateFlow<List<FocusTagEntity>> = AppGraph.focusRepository
        .observeTags()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
