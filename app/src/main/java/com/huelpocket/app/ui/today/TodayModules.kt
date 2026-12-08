package com.huelpocket.app.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.bentoui.BentoCard
import com.huelpocket.bentoui.BentoPill
import com.huelpocket.bentoui.BentoPillTone
import com.huelpocket.bentoui.BentoTheme

/**
 * 「今天的自定义日程」Bento 卡片（使用柔和琥珀语义条与教务课区分）。
 */
@Composable
fun TodayCustomScheduleCard(
    entries: List<TimelineEntry>,
    onOpenSchedule: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    val colors = BentoTheme.colors

    BentoCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onOpenSchedule,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "今天的自定义日程",
                    color = colors.textTertiary,
                    style = BentoTheme.typography.label,
                )
                BentoPill(text = "${entries.size} 项", tone = BentoPillTone.Warn)
            }

            entries.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.warnSoft)
                        .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(colors.warn),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = TodayTimeline.clock(entry.startMin),
                            color = colors.textPrimary,
                            style = BentoTheme.typography.tabularCaption.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.width(46.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                color = colors.textPrimary,
                                style = BentoTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val detail = listOfNotNull(
                                TodayTimeline.clock(entry.endMin).let { "至 $it" },
                                entry.subtitle.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            Text(
                                text = detail,
                                color = colors.textSecondary,
                                style = BentoTheme.typography.caption.copy(fontSize = 11.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
