package com.huelpocket.app.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.focus.FocusHeatmap
import com.huelpocket.app.ui.focus.HeatmapLegend
import com.huelpocket.app.ui.theme.UiTokens

/**
 * 首页紧凑版「专注足迹」卡片：标题栏右侧单行摘要 + 近 13 周热力格 + 科目分布条。
 *
 * 将原先占用高度的三栏大数字收敛为标题栏右侧「累计 X · 本周 Y」，完整保留热力图与学情入口。
 */
@Composable
fun StudyHeatmapCard(
    records: List<FocusRecord>,
    tags: List<FocusTagEntity>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val today by rememberToday()
    val summary = remember(records) { FocusStats.summarize(records, System.currentTimeMillis()) }
    val secondsByDay = remember(records) { FocusStats.secondsByDay(records) }

    // 标签色映射：没有 colorArgb 的走主题色（在 SubjectDistributionBar 里兜底）
    val tagColors = remember(tags) { tags.associate { it.id to it.colorArgb } }
    val colorOf: (Long?) -> Int = { tagId -> tagId?.let { tagColors[it] } ?: 0 }
    val slices = remember(records, tags) { StudyBoard.subjects(records, colorOf) }

    val allTime = remember(summary) { StudyBoard.bigDurationParts(summary.allTime.seconds) }
    val week = remember(summary) { StudyBoard.bigDurationParts(summary.week.seconds) }
    val quip = remember(summary) { StudyBoard.movieQuip(summary.allTime.seconds) }

    GlassCard(modifier = modifier, onClick = onClick) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(UiTokens.Spacing.Lg),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                Icon(
                    imageVector = Icons.Filled.Route,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UiTokens.Size.IconSm),
                )
                Text(
                    text = "专注足迹",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "累计 ${allTime.value}${allTime.unit} · 本周 ${week.value}${week.unit}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(UiTokens.Size.IconSm),
                )
            }

            FocusHeatmap(
                secondsByDay = secondsByDay,
                today = today,
                weeks = StudyBoard.HOME_WEEKS,
            )

            HeatmapLegend()

            if (slices.isNotEmpty()) {
                SubjectDistributionBar(slices = slices)
            }

            if (quip.isNotBlank()) {
                Text(
                    text = quip,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

