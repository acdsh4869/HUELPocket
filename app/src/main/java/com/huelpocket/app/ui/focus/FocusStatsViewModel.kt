package com.huelpocket.app.ui.focus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.domain.FocusRecord
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * 统计页的数据源。只吐原始记录，具体怎么汇总交给纯函数
 * [com.huelpocket.app.domain.FocusStats] ——
 * 这样统计口径能被单测覆盖，界面里不留业务逻辑。
 */
class FocusStatsViewModel : ViewModel() {

    /**
     * 读**全量历史**（从 0 开始），不再截断到最近 400 天。
     *
     * 累计时长/次数是真·累计：一年以前跑过的番茄钟不能从总数里消失。
     * 热力图只画可见的那几周（按日期键切片），数据多不会让图变胖。
     */
    val records: StateFlow<List<FocusRecord>> = AppGraph.focusRepository
        .observeRecords(0L)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
