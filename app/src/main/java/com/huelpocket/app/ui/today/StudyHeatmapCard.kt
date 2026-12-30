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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.focus.FocusHeatmap
import com.huelpocket.app.ui.focus.HeatmapLegend
import com.huelpocket.app.ui.theme.UiTokens

/**
 * 首页紧凑版「专注足迹」卡片：标题栏右侧单行摘要 + 近 13 周热力格 + 科目分布条。
 *
 * 所有全量历史统计均在 [StudyBoardViewModel] 的后台线程算好，这里只负责轻量渲染。
 */
@Composable
fun StudyHeatmapCard(
    state: StudyBoardUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val today by rememberToday()
    val allTime = state.allTime
    val week = state.week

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
                secondsByDay = state.secondsByDay,
                today = today,
                weeks = StudyBoard.HOME_WEEKS,
            )

            HeatmapLegend()

            if (state.slices.isNotEmpty()) {
                SubjectDistributionBar(slices = state.slices)
            }

            if (state.quip.isNotBlank()) {
                Text(
                    text = state.quip,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

