package com.huelpocket.app.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.domain.DaySlot
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.FocusSummary
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.today.ratioPercent
import com.huelpocket.glassui.GlassSegmentedControl
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 专注数据详情页（首页学情卡的落点）。
 *
 * 和番茄钟页的「学习统计」（[FocusStatsScreen]）**并存**：那个是番茄钟视角，
 * 这个是学情看板视角。等用户反馈再决定要不要合并。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusBoardScreen(
    onBack: () -> Unit,
    vm: FocusStatsViewModel = viewModel(),
) {
    val records by vm.records.collectAsStateWithLifecycle()
    val today = remember { LocalDate.now() }
    val summary = remember(records) { FocusStats.summarize(records, System.currentTimeMillis()) }

    var rangeIndex by rememberSaveable { mutableIntStateOf(0) }
    val weeks = if (rangeIndex == 0) StudyBoard.DETAIL_WEEKS_RECENT else StudyBoard.DETAIL_WEEKS_YEAR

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
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = LocalDockClearance.current),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            GlassSegmentedControl(
                options = listOf("近 3 个月", "近 1 年"),
                selectedIndex = rangeIndex,
                onSelectedChange = { rangeIndex = it },
                modifier = Modifier.fillMaxWidth(),
            )

            HeatmapSection(records = records, today = today, weeks = weeks)

            SlotSection(records = records)

            SubjectRankSection(records = records)

            OverviewSection(summary = summary)

            val quip = StudyBoard.movieQuip(summary.allTime.seconds)
            if (quip.isNotBlank()) {
                Text(
                    text = quip,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun HeatmapSection(
    records: List<FocusRecord>,
    today: LocalDate,
    weeks: Int,
) {
    var selected by remember { mutableStateOf<LocalDate?>(null) }
    val secondsByDay = remember(records) { FocusStats.secondsByDay(records) }
    // 换范围时清掉选中日：选中日可能落在新范围之外，留着会让详情行指向看不见的格子
    remember(weeks) { selected = null }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("专注热力图", style = MaterialTheme.typography.titleSmall)
            FocusHeatmap(
                secondsByDay = secondsByDay,
                today = today,
                weeks = weeks,
                selectedDay = selected,
                onDayClick = { selected = if (selected == it) null else it },
            )
            selected?.let { day ->
                val seconds = secondsByDay[day] ?: 0
                Text(
                    text = "${day.format(DateTimeFormatter.ofPattern("M 月 d 日"))} · " +
                        if (seconds > 0) "专注 ${FocusStats.humanDuration(seconds)}" else "没有专注记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HeatmapLegend()
        }
    }
}

@Composable
private fun HeatmapLegend() {
    val labelStyle = MaterialTheme.typography.labelSmall
    val cell = 10.dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("少", style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        (0..4).forEach { tier ->
            Box(
                Modifier
                    .size(cell)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f))
                    .then(
                        if (tier > 0) {
                            // 图例只用 intensity 本体：热力格那边额外叠的 0.2f 是为了
                            // 让最浅一档也能看见，图例没有底色可叠，叠了反而把最深两档拉成一样白
                            Modifier.background(
                                MaterialTheme.colorScheme.primary.copy(
                                    alpha = com.huelpocket.app.domain.FocusHeatmap.intensity(tier),
                                ),
                            )
                        } else {
                            Modifier
                        },
                    ),
            )
        }
        Text("多", style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(cell))
        Text(
            text = "1 格 ≈ 半小时",
            style = labelStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SlotSection(records: List<FocusRecord>) {
    val slots = remember(records) { StudyBoard.bySlot(records) }
    val max = slots.values.maxOrNull() ?: 0
    val busiest = remember(records) { StudyBoard.busiestSlot(records) }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("时段分布", style = MaterialTheme.typography.titleSmall)
            DaySlot.entries.forEach { slot ->
                val seconds = slots[slot] ?: 0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = slot.label,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.width(44.dp),
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        val ratio = if (max <= 0) 0f else seconds.toFloat() / max
                        if (ratio > 0f) {
                            Box(
                                Modifier
                                    .fillMaxWidth(ratio.coerceIn(0.02f, 1f))
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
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

@Composable
private fun SubjectRankSection(records: List<FocusRecord>) {
    val totals = remember(records) { FocusStats.byTag(records) }
    if (totals.isEmpty()) return

    val shown = totals.take(12)
    val restCount = totals.size - shown.size
    val totalSeconds = totals.sumOf { it.totals.seconds }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("科目排名", style = MaterialTheme.typography.titleSmall)
            shown.forEachIndexed { i, tag ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${i + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(18.dp),
                        )
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(tag.tagName, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = StudyBoard.bigDuration(tag.totals.seconds),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        val ratio = ratioPercent(tag.totals.seconds, totalSeconds) / 100f
                        if (ratio > 0f) {
                            Box(
                                Modifier
                                    .fillMaxWidth(ratio.coerceIn(0.02f, 1f))
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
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

@Composable
private fun OverviewSection(summary: FocusSummary) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("总览", style = MaterialTheme.typography.titleSmall)
            PeriodRow("今天", summary.today.seconds)
            PeriodRow("本周", summary.week.seconds)
            PeriodRow("本月", summary.month.seconds)
            PeriodRow("今年", summary.year.seconds)
            PeriodRow("累计", summary.allTime.seconds)
        }
    }
}

@Composable
private fun PeriodRow(label: String, seconds: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = FocusStats.humanDuration(seconds),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
