package com.huelpocket.app.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.StudyBoard
import com.huelpocket.app.focus.PromptEngine
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY_TITLE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M 月 d 日")

/**
 * 点热力图某一天弹出的明细抽屉。
 *
 * 一天最多几十条，用 `Column + forEach` 而不是 LazyColumn ——
 * ModalBottomSheet 内部已经是可滚动的，再套一层纵向列表会出现两个滚动条打架。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDetailSheet(
    day: LocalDate,
    records: List<FocusRecord>,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val total = records.sumOf { it.actualSeconds }
    val weekday = day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.CHINA)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = day.format(DAY_TITLE_FORMAT) + " " + weekday,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (records.isEmpty()) {
                    "这天没有专注记录"
                } else {
                    "共 ${records.size} 段 · ${FocusStats.humanDuration(total)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            records.forEach { record ->
                val kind = StudyBoard.recordKind(record, PromptEngine.CONTEXT_REF_PROMPT)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = clockOf(record.startedAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(46.dp),
                    )
                    Text(
                        text = record.tagName.ifBlank { FocusStats.DEFAULT_SUBJECT },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = FocusStats.humanDuration(record.actualSeconds),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = kind.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
