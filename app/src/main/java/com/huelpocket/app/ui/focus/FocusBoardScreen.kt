package com.huelpocket.app.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.domain.DaySlot
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.FocusSummary
import com.huelpocket.app.domain.RecordKind
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.domain.TagTotal
import com.huelpocket.app.focus.PromptEngine
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.today.ratioPercent
import com.huelpocket.glassui.GlassSegmentedControl
import java.time.LocalDate

/**
 * 「专注数据」页 —— 首页学情卡的落点，也是番茄钟页右上角 Insights 的落点。
 *
 * 这一页合并了原先并存的两个统计页（旧「学习统计」与旧「专注数据」）：
 * 两者共用同一份数据源、同一套汇总函数、同一个热力图组件，只是各写了一遍，
 * 任何一次口径调整都要改两处，迟早会漂移出对不上的数字。
 *
 * 合并后**视角区分靠页内元素，不靠页面**：
 *  - 「番茄钟节奏」→ KPI 的累计番茄 + 明细列表的类型标签
 *  - 「学情总览」→ 热力图 + 时段分布 + 科目排行
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusBoardScreen(
    onBack: () -> Unit,
    vm: FocusStatsViewModel = viewModel(),
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val filterIndex by vm.filterIndex.collectAsStateWithLifecycle()

    var rangeIndex by rememberSaveable { mutableIntStateOf(0) }
    val weeks = if (rangeIndex == 0) StudyBoard.DETAIL_WEEKS_RECENT else StudyBoard.DETAIL_WEEKS_YEAR

    var visibleCount by rememberSaveable { mutableIntStateOf(PAGE_SIZE) }
    var sheetDay by remember { mutableStateOf<LocalDate?>(null) }

    val rows = ui.filteredRecords
    val visible = remember(rows, visibleCount) { rows.take(visibleCount) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("专注数据") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = UiTokens.Spacing.Lg),
            contentPadding = PaddingValues(
                // 首卡与 TopAppBar 之间留出呼吸：4dp 时卡片圆角与标题下沿几乎相切，
                // 滚动到顶时看起来像「卡里的字被顶部裁了一半」
                top = UiTokens.Spacing.Md,
                // dock 是覆盖层：底部余量不够时，最后一张卡片会被胶囊压住，
                // 而紧跟在它下面的切换条就会看起来像「挡住了上面那张卡」
                bottom = LocalDockClearance.current + UiTokens.Spacing.Xl,
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            item(key = "kpi", contentType = "kpi") {
                KpiCard(
                    summary = ui.summary,
                    streak = ui.streak,
                    dailyAverage = ui.dailyAverage,
                    activeDays = ui.activeDays,
                )
            }
            item(key = "heatmap", contentType = "heatmap") {
                HeatmapCard(
                    secondsByDay = ui.secondsByDay,
                    today = ui.today,
                    weeks = weeks,
                    rangeIndex = rangeIndex,
                    onRangeChange = { rangeIndex = it },
                    onDayClick = { sheetDay = it },
                )
            }
            item(key = "slots", contentType = "slots") {
                SlotCard(
                    slots = ui.slots,
                    busiest = ui.busiestSlot,
                    totalSeconds = ui.slotTotalSeconds,
                )
            }
            if (ui.tagTotals.isNotEmpty()) {
                item(key = "subject_rank", contentType = "subject_rank") {
                    SubjectRankCard(totals = ui.tagTotals)
                }
            }
            item(key = "filter_row", contentType = "filter_row") {
                FilterRow(filterIndex = filterIndex, onFilterChange = vm::selectFilter)
            }
            items(
                items = visible,
                key = { it.id },
                contentType = { "record" },
            ) { record ->
                RecordRow(record, promptRef = PromptEngine.CONTEXT_REF_PROMPT)
            }
            if (rows.size > visibleCount) {
                item(key = "load_more", contentType = "load_more") {
                    TextButton(onClick = { visibleCount += PAGE_SIZE }, modifier = Modifier.fillMaxWidth()) {
                        Text("显示更多（还有 ${rows.size - visibleCount} 条）")
                    }
                }
            }
        }
    }

    sheetDay?.let { day ->
        DayDetailSheet(
            day = day,
            records = ui.recordsByDay[day].orEmpty(),
            onDismiss = { sheetDay = null },
        )
    }
}

private const val PAGE_SIZE = 100

@Composable
private fun FilterRow(filterIndex: Int, onFilterChange: (Int) -> Unit) {
    GlassSegmentedControl(
        options = listOf("全部", "今天", "本周", "本月"),
        selectedIndex = filterIndex,
        onSelectedChange = onFilterChange,
        modifier = Modifier.fillMaxWidth(),
    )
}

// ── KPI ──────────────────────────────────────────────────────────────────

@Composable
private fun KpiCard(
    summary: FocusSummary,
    streak: Int,
    dailyAverage: Int,
    activeDays: Int,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(UiTokens.Spacing.Lg), verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md)) {
            val allTime = StudyBoard.bigDurationParts(summary.allTime.seconds)
            val week = StudyBoard.bigDurationParts(summary.week.seconds)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md)) {
                KpiCell("累计专注", allTime.value, allTime.unit, Modifier.weight(1f))
                KpiCell("本周专注", week.value, week.unit, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md)) {
                // 0 天显示 "—"：写 "0 天" 看着像被批评；单位留空，不渲染孤零零的 "天"
                KpiCell(
                    label = "连续天数",
                    value = if (streak <= 0) "—" else streak.toString(),
                    unit = if (streak <= 0) "" else "天",
                    modifier = Modifier.weight(1f),
                )
                KpiCell("累计番茄", summary.allTime.sessions.toString(), "个", Modifier.weight(1f))
            }
            Text(
                text = if (activeDays <= 0) {
                    "还没有专注记录，从首页的专注卡开始一段吧"
                } else {
                    "活跃日均 ${StudyBoard.bigDuration(dailyAverage)} · 共 $activeDays 天有记录"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun KpiCell(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        // 数字与单位分两个 Text 靠 alignByBaseline 对齐：
        // AnnotatedString 混排时小字号 span 是顶对齐、会飘上去，且带不了 tnum。
        //
        // ⚠️ 外层 Row 不能带固定高度：alignByBaseline 算出的高度是「基线上方最高 + 基线下方最深」，
        // 比单行 lineHeight 还高，一旦被外层限高（或被同层 Box 对齐拉齐），字的上下就会各被切掉一截。
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.alignByBaseline(),
            )
            // 单位小一号、跟着数字的基线走；空单位（例如 "—"）不占位
            if (unit.isNotEmpty()) {
                // 4dp 而不是 2dp：30sp 的数字与 13sp 的单位在 2dp 下看着是连在一起的
                // （真机上「0分钟」几乎成了一个词），留出一点呼吸感
                Spacer(Modifier.width(4.dp))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

// ── 热力图 ───────────────────────────────────────────────────────────────

@Composable
private fun HeatmapCard(
    secondsByDay: Map<LocalDate, Int>,
    today: LocalDate,
    weeks: Int,
    rangeIndex: Int,
    onRangeChange: (Int) -> Unit,
    onDayClick: (LocalDate) -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(UiTokens.Spacing.Lg), verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md)) {
            Text("专注足迹", style = MaterialTheme.typography.titleSmall)
            GlassSegmentedControl(
                options = listOf("近 3 个月", "近 1 年"),
                selectedIndex = rangeIndex,
                onSelectedChange = onRangeChange,
                modifier = Modifier.fillMaxWidth(),
            )
            FocusHeatmap(
                secondsByDay = secondsByDay,
                today = today,
                weeks = weeks,
                onDayClick = onDayClick,
            )
            // 唯一一份图例，来自 Heatmap.kt 的 public 版
            HeatmapLegend()
        }
    }
}

// ── 时段分布 ─────────────────────────────────────────────────────────────

@Composable
private fun SlotCard(
    slots: Map<DaySlot, Int>,
    busiest: DaySlot?,
    totalSeconds: Int,
) {
    val max = remember(slots) { slots.values.maxOrNull() ?: 0 }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(UiTokens.Spacing.Lg), verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm)) {
            Text("时段分布", style = MaterialTheme.typography.titleSmall)
            // 0 记录时三行都是 0 分钟，没有任何信息量 —— 直接换成一句说明，
            // 避免「三条空条 + 一句『你最常在上午专注』」这种自相矛盾的画面
            if (totalSeconds <= 0) {
                Text(
                    text = "暂无专注记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                DaySlot.entries.forEach { slot ->
                    val seconds = slots[slot] ?: 0
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = slot.label,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.width(44.dp),
                        )
                        Bar(
                            ratio = if (max <= 0) 0f else seconds.toFloat() / max,
                            height = 8.dp,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = StudyBoard.bigDuration(seconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                busiest?.let {
                    Text(
                        text = "你最常在${it.label}专注",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ── 科目排行 ─────────────────────────────────────────────────────────────

@Composable
private fun SubjectRankCard(totals: List<TagTotal>) {
    if (totals.isEmpty()) return

    val shown = remember(totals) { totals.take(12) }
    val restCount = totals.size - shown.size
    val totalSeconds = remember(totals) { totals.sumOf { it.totals.seconds } }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(UiTokens.Spacing.Lg), verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md)) {
            Text("科目排名", style = MaterialTheme.typography.titleSmall)
            shown.forEachIndexed { i, tag ->
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${i + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(UiTokens.Size.IconSm),
                        )
                        Text(tag.tagName, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = StudyBoard.bigDuration(tag.totals.seconds),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Bar(
                        ratio = ratioPercent(tag.totals.seconds, totalSeconds) / 100f,
                        height = 4.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (restCount > 0) {
                Text(
                    text = "还有 $restCount 个科目",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ── 明细行 ───────────────────────────────────────────────────────────────

@Composable
private fun RecordRow(record: FocusRecord, promptRef: String) {
    val kind = StudyBoard.recordKind(record, promptRef)
    // 随机提示音本来就不是番茄，标"中断"会让用户以为自己搞砸了 ——
    // 这条规则和 TodayTimelineCard 一致
    val interrupted = !record.completed && kind == RecordKind.POMODORO

    GlassCard(Modifier.fillMaxWidth(), shadow = false) {
        Row(
            Modifier.padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = clockOf(record.startedAt),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // 不能用固定宽度：字体放大到 1.3× 时 "08:22" 会超出 46dp 撞到右边的科目名上。
                // 所有行都是同一种 "HH:mm" 格式，自然宽度本来就一致，不需要写死。
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(UiTokens.Spacing.Md))
            Column(Modifier.weight(1f)) {
                Text(
                    text = record.tagName.ifBlank { FocusStats.DEFAULT_SUBJECT },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = FocusStats.humanDuration(record.actualSeconds),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (interrupted) "${kind.label} · 中断" else kind.label,
                style = MaterialTheme.typography.labelSmall,
                color = if (interrupted) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
    }
}

// ── 共用进度条 ───────────────────────────────────────────────────────────

/** 纯色条：底轨 + 填充。ratio 为 0 时不画填充（避免出现一个 1dp 的点） */
@Composable
private fun Bar(ratio: Float, height: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (ratio > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(ratio.coerceIn(0.02f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(height / 2))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}
