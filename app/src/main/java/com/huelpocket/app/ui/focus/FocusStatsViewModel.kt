package com.huelpocket.app.ui.focus

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.domain.DaySlot
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.FocusSummary
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.domain.TagTotal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

/** 「专注数据」页的全量预计算状态：所有全量历史遍历均在 [Dispatchers.Default] 完成。 */
@Immutable
data class FocusBoardUiState(
    val today: LocalDate = FocusStats.dayKey(System.currentTimeMillis()),
    val summary: FocusSummary = FocusSummary(),
    val secondsByDay: Map<LocalDate, Int> = emptyMap(),
    val streak: Int = 0,
    val activeDays: Int = 0,
    val dailyAverage: Int = 0,
    val slots: Map<DaySlot, Int> = emptyMap(),
    val busiestSlot: DaySlot? = null,
    val slotTotalSeconds: Int = 0,
    val tagTotals: List<TagTotal> = emptyList(),
    val filteredRecords: List<FocusRecord> = emptyList(),
    val recordsByDay: Map<LocalDate, List<FocusRecord>> = emptyMap(),
)

private data class FocusBoardBaseStats(
    val today: LocalDate,
    val now: Long,
    val summary: FocusSummary,
    val secondsByDay: Map<LocalDate, Int>,
    val streak: Int,
    val activeDays: Int,
    val dailyAverage: Int,
    val slots: Map<DaySlot, Int>,
    val busiestSlot: DaySlot?,
    val slotTotalSeconds: Int,
    val tagTotals: List<TagTotal>,
    val focusSortedDesc: List<FocusRecord>,
    val recordsByDay: Map<LocalDate, List<FocusRecord>>,
)

/**
 * 统计页的数据源。将 [FocusStats] / [StudyBoard] 纯函数汇总放在 [Dispatchers.Default] 上执行，
 * 避免全量历史遍历阻塞主线程。
 */
class FocusStatsViewModel : ViewModel() {

    private val _filterIndex = MutableStateFlow(0)
    val filterIndex: StateFlow<Int> = _filterIndex.asStateFlow()

    fun selectFilter(index: Int) {
        _filterIndex.value = index
    }

    /**
     * 第一阶段：只依赖全量历史记录的重计算。切筛选器（全部/今天/本周/本月）不会重跑这里。
     */
    private val baseStatsFlow: Flow<FocusBoardBaseStats> = AppGraph.focusRepository
        .observeRecords(0L)
        .distinctUntilChanged()
        .map { records ->
            val now = System.currentTimeMillis()
            val zone = FocusStats.zone()
            val today = FocusStats.dayKey(now, zone)
            val summary = FocusStats.summarize(records, now, zone)
            val secondsByDay = FocusStats.secondsByDay(records, zone)
            // 全限定名：同包 ui.focus 里有同名 Composable FocusHeatmap，避免解析歧义
            val streak = com.huelpocket.app.domain.FocusHeatmap.streak(secondsByDay, today)
            val activeDays = FocusStats.activeDays(secondsByDay)
            val dailyAverage = FocusStats.activeDailyAverage(summary.allTime.seconds, activeDays)
            val slots = StudyBoard.bySlot(records, zone)
            val busiestSlot = slots.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key
            val slotTotalSeconds = slots.values.sum()
            val focus = FocusStats.focusRecords(records)
            val focusSortedDesc = focus.sortedByDescending { it.startedAt }
            val recordsByDay = focus
                .groupBy { FocusStats.dayKey(it.startedAt, zone) }
                .mapValues { (_, list) -> list.sortedBy { it.startedAt } }
            FocusBoardBaseStats(
                today = today,
                now = now,
                summary = summary,
                secondsByDay = secondsByDay,
                streak = streak,
                activeDays = activeDays,
                dailyAverage = dailyAverage,
                slots = slots,
                busiestSlot = busiestSlot,
                slotTotalSeconds = slotTotalSeconds,
                tagTotals = summary.perTag,
                focusSortedDesc = focusSortedDesc,
                recordsByDay = recordsByDay,
            )
        }
        .flowOn(Dispatchers.Default)

    /** 第二阶段：结合筛选条件切出明细列表，同样在 [Dispatchers.Default] 完成过滤。 */
    val state: StateFlow<FocusBoardUiState> = combine(baseStatsFlow, _filterIndex) { base, filter ->
        val zone = FocusStats.zone()
        val from = when (filter) {
            1 -> FocusStats.dayStart(base.today, zone)
            2 -> FocusStats.dayStart(FocusStats.weekStart(base.today), zone)
            3 -> FocusStats.dayStart(FocusStats.monthStart(base.today), zone)
            else -> Long.MIN_VALUE
        }
        val filtered = base.focusSortedDesc.filter { it.startedAt >= from && it.startedAt <= base.now }
        FocusBoardUiState(
            today = base.today,
            summary = base.summary,
            secondsByDay = base.secondsByDay,
            streak = base.streak,
            activeDays = base.activeDays,
            dailyAverage = base.dailyAverage,
            slots = base.slots,
            busiestSlot = base.busiestSlot,
            slotTotalSeconds = base.slotTotalSeconds,
            tagTotals = base.tagTotals,
            filteredRecords = filtered,
            recordsByDay = base.recordsByDay,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FocusBoardUiState())
}
