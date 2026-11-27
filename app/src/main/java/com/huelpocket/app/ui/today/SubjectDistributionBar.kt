package com.huelpocket.app.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.domain.SubjectSlice
import kotlin.math.roundToInt

/**
 * 科目分布堆叠条 + 图例。
 *
 * 段与段之间**不留 gap**：堆叠条要连续才读得出比例，靠颜色区分即可。
 * 占比极小的科目也要留一条发丝可见的缝（weight 不接受 0），否则用户会以为漏了。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubjectDistributionBar(
    slices: List<SubjectSlice>,
    modifier: Modifier = Modifier,
) {
    if (slices.isEmpty()) return

    val total = slices.sumOf { it.seconds }
    if (total <= 0) return

    val fallback = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
        MaterialTheme.colorScheme.outline,
    )
    val colors = slices.mapIndexed { i, s ->
        if (s.colorArgb != 0) Color(s.colorArgb) else fallback[i % fallback.size]
    }
    val percents = StudyBoard.percentages(slices.map { it.seconds })

    Column(modifier = modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            slices.forEachIndexed { i, slice ->
                Box(
                    Modifier
                        .weight(slice.seconds.toFloat().coerceAtLeast(0.01f))
                        .fillMaxHeight()
                        .background(colors[i]),
                )
            }
        }

        FlowRow(
            Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            slices.forEachIndexed { i, slice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors[i]),
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = "${slice.name} ${percents[i]}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 占比百分比：给详情页的科目排名用（和堆叠条同一份算法，避免两处口径不一致） */
fun ratioPercent(seconds: Int, total: Int): Int =
    if (total <= 0) 0 else (seconds.toFloat() / total * 100f).roundToInt()
