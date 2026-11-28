package com.huelpocket.app.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.domain.FocusHeatmap
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.focus.FocusHeatmap
import com.huelpocket.app.ui.focus.HeatmapLegend
import java.time.LocalDate

/**
 * 首页「专注足迹」卡片：三个大数字 + 近 13 周热力格 + 科目分布条 + 趣味文案。
 *
 * 整卡可点（走 [GlassCard] 自带的 onClick，不另包 clickable，否则会和玻璃的按压反馈打架）。
 * 空数据时不**整卡消失** —— 那样首页会跳版，改成显示 0 分钟 / — / 全灰格子。
 */
@Composable
fun StudyHeatmapCard(
    records: List<FocusRecord>,
    tags: List<FocusTagEntity>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 跨零点要自己跟着走：以前这里是 `remember { LocalDate.now() }`（无 key），
    // 进程不重启就永远停在首次组合那天的日期 —— 过了零点，「今天」的格子、连续天数
    // 全都还指着昨天。现在由 [rememberToday] 在零点自动推进。
    val today by rememberToday()
    val summary = remember(records) { FocusStats.summarize(records, System.currentTimeMillis()) }
    val secondsByDay = remember(records) { FocusStats.secondsByDay(records) }
    val streak = remember(secondsByDay, today) { FocusHeatmap.streak(secondsByDay, today) }

    // 标签色映射：没有 colorArgb 的走主题色（在 SubjectDistributionBar 里兜底）
    val tagColors = remember(tags) { tags.associate { it.id to it.colorArgb } }
    val colorOf: (Long?) -> Int = { tagId -> tagId?.let { tagColors[it] } ?: 0 }
    val slices = remember(records, tags) { StudyBoard.subjects(records, colorOf) }
    val quip = remember(summary) { StudyBoard.movieQuip(summary.allTime.seconds) }

    GlassCard(modifier = modifier, onClick = onClick) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    // 「足迹」用路线图标：火焰是「连续打卡/热度」的语汇，与「足迹」的语义对不上
                    imageVector = Icons.Filled.Route,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text("专注足迹", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val allTime = StudyBoard.bigDurationParts(summary.allTime.seconds)
                val week = StudyBoard.bigDurationParts(summary.week.seconds)
                BigStat(
                    label = "累计专注",
                    value = allTime.value,
                    unit = allTime.unit,
                    modifier = Modifier.weight(1f),
                )
                BigStat(
                    label = "本周专注",
                    value = week.value,
                    unit = week.unit,
                    modifier = Modifier.weight(1f),
                )
                // 0 天显示 —：写"0 天"看着像被批评；单位留空，不渲染孤零零的 "天"
                BigStat(
                    label = "连续天数",
                    value = if (streak <= 0) "—" else streak.toString(),
                    unit = if (streak <= 0) "" else "天",
                    modifier = Modifier.weight(1f),
                )
            }

            FocusHeatmap(
                secondsByDay = secondsByDay,
                today = today,
                weeks = StudyBoard.HOME_WEEKS,
            )

            // 图例：色阶与「1 格 ≈ 半小时」两端对齐，与详情页同一份组件
            HeatmapLegend()

            SubjectDistributionBar(slices = slices)

            Text(
                text = quip.ifBlank { "还没有专注记录，从上面那张卡开始一段吧" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BigStat(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        // 与 FocusBoardScreen.KpiCell 同构：数字/单位分两个 Text 靠基线对齐，单位不会被折行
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
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(2.dp))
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
        )
    }
}
