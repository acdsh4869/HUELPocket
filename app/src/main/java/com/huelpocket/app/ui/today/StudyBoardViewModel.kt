package com.huelpocket.app.ui.today

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.FocusSummary
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.domain.SubjectSlice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

/** 首页「专注足迹」卡片的已汇总状态：全量历史遍历在 [Dispatchers.Default] 完成，UI 层只做展示。 */
@Immutable
data class StudyBoardUiState(
    val summary: FocusSummary = FocusSummary(),
    val secondsByDay: Map<LocalDate, Int> = emptyMap(),
    val slices: List<SubjectSlice> = emptyList(),
    val allTime: StudyBoard.DurationParts = StudyBoard.DurationParts("0", "分钟"),
    val week: StudyBoard.DurationParts = StudyBoard.DurationParts("0", "分钟"),
    val quip: String = "",
)

/**
 * 首页学情卡的数据源。
 *
 * 用 `observeRecords` 的 Flow 而不是一次性读：随机提示音/番茄钟结束时才写库，
 * Flow 会自动把首页热力图的今日格子点亮 —— 这正是"专注完立刻看到变化"的关键。
 */
class StudyBoardViewModel : ViewModel() {

    /** 跨日/凌晨 4 点换日锚点：今日变化时触发重算 today/week 统计。 */
    private val dayAnchor = MutableStateFlow(FocusStats.dayKey(System.currentTimeMillis()))

    fun refreshDay() {
        dayAnchor.value = FocusStats.dayKey(System.currentTimeMillis())
    }

    /**
     * 读**全量历史**（从 0 开始），并在 [Dispatchers.Default] 完成汇总、按日聚合与科目分布计算，
     * 不再把全量历史遍历放在主线程 Compose `remember` 里。
     */
    val state: StateFlow<StudyBoardUiState> = combine(
        AppGraph.focusRepository.observeRecords(0L),
        AppGraph.focusRepository.observeTags(),
        dayAnchor,
    ) { records, tags, _ ->
        val summary = FocusStats.summarize(records, System.currentTimeMillis())
        val secondsByDay = FocusStats.secondsByDay(records)
        val tagColors = tags.associate { it.id to it.colorArgb }
        val slices = StudyBoard.subjects(
            records = records,
            colorOf = { tagId -> tagId?.let { tagColors[it] } ?: 0 },
        )
        StudyBoardUiState(
            summary = summary,
            secondsByDay = secondsByDay,
            slices = slices,
            allTime = StudyBoard.bigDurationParts(summary.allTime.seconds),
            week = StudyBoard.bigDurationParts(summary.week.seconds),
            quip = StudyBoard.movieQuip(summary.allTime.seconds),
        )
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StudyBoardUiState())
}
