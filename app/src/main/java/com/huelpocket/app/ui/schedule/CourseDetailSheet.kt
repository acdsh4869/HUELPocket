package com.huelpocket.app.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.huelpocket.app.core.ScheduleText
import com.huelpocket.app.data.prefs.CourseNoteStore
import com.huelpocket.app.data.repo.ScheduleRepository
import com.huelpocket.app.domain.Period
import com.huelpocket.app.domain.Session
import com.huelpocket.app.ui.today.TimelineEntry
import com.huelpocket.app.ui.today.TimelineKind
import com.huelpocket.app.ui.today.TodayTimeline
import com.huelpocket.glassui.GlassSegmentedControl

/** 课程详情与备注弹窗的统一数据载体（周课表与「今天」时间轴共用）。 */
data class CourseDetailTarget(
    val noteKey: String,
    val courseName: String,
    val timeLabel: String,
    val fullRoom: String?,
    val teacherName: String?,
    /**
     * 对应的上课记录（周课表点开时有；「今天」时间轴只有展示字段）。
     * 有它才能做调课 / 停课 / 恢复教务原样 —— 那几个操作都需要原始槽位信息。
     */
    val session: Session? = null,
) {
    companion object {
        fun fullRoomOf(session: Session): String? {
            val room = session.roomText?.trim().orEmpty()
            val campus = session.campusText?.trim().orEmpty()
            return when {
                room.isEmpty() && campus.isEmpty() -> null
                room.isEmpty() -> campus
                campus.isEmpty() || room.contains(campus) -> room
                else -> "$campus · $room"
            }
        }

        fun timeLabelOf(session: Session, periods: List<Period>): String {
            val weekday = ScheduleText.weekdayName(session.weekday)
            val units = if (session.startUnit == session.endUnit) {
                "${session.startUnit}节"
            } else {
                "${session.startUnit}-${session.endUnit}节"
            }
            val startText = periods.firstOrNull { it.indexNo == session.startUnit }?.startText
                ?: session.startTime
            val endText = periods.firstOrNull { it.indexNo == session.endUnit }?.endText
                ?: session.endTime
            val clock = if (!startText.isNullOrBlank() && !endText.isNullOrBlank()) {
                " · $startText–$endText"
            } else {
                ""
            }
            return "$weekday $units$clock"
        }

        fun fromSession(session: Session, periods: List<Period>): CourseDetailTarget =
            CourseDetailTarget(
                noteKey = CourseNoteStore.keyOf(session),
                courseName = session.courseName,
                timeLabel = timeLabelOf(session, periods),
                fullRoom = fullRoomOf(session),
                teacherName = session.teacherName?.takeIf { it.isNotBlank() },
                session = session,
            )

        fun fromTimelineEntry(entry: TimelineEntry): CourseDetailTarget? {
            if (entry.kind != TimelineKind.COURSE) return null
            val key = entry.noteKey?.takeIf { it.isNotBlank() } ?: return null
            val clock = "${TodayTimeline.clock(entry.startMin)}–${TodayTimeline.clock(entry.endMin)}"
            return CourseDetailTarget(
                noteKey = key,
                courseName = entry.title,
                timeLabel = entry.timeDetail?.takeIf { it.isNotBlank() } ?: clock,
                fullRoom = entry.fullRoom?.takeIf { it.isNotBlank() }
                    ?: entry.subtitle.takeIf { it.isNotBlank() },
                teacherName = entry.teacherName?.takeIf { it.isNotBlank() },
            )
        }
    }
}

/**
 * 课程完整信息与个人备注编辑底部弹层。
 *
 * 解决周课表格子太窄导致教室名截断（如 `教1-...`）的问题，并支持保存 / 修改 / 清空课程备注。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseDetailSheet(
    targets: List<CourseDetailTarget>,
    notes: Map<String, String>,
    onSaveNote: (key: String, note: String) -> Unit,
    onDismiss: () -> Unit,
    /** 自定义课程 / 日程：编辑与删除（null = 不展示，今天页旧调用不受影响） */
    onEditCustomPlan: ((Session) -> Unit)? = null,
    onDeleteCustomPlan: ((Session) -> Unit)? = null,
    /** 教务课程：仅调本次 / 长期修改 / 恢复教务原样 */
    onAdjustSingleWeek: ((Session) -> Unit)? = null,
    onAdjustLongTerm: ((Session) -> Unit)? = null,
    onRestoreOriginal: ((Session) -> Unit)? = null,
) {
    if (targets.isEmpty()) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedIndex by remember(targets) { mutableIntStateOf(0) }
    val target = targets[selectedIndex.coerceIn(0, targets.lastIndex)]
    val savedNote = notes[target.noteKey].orEmpty()
    // ⚠️ 只以 noteKey 为 key：不能用 savedNote 做 key。
    //    notes 是 DataStore 流，首次 emit / 别处保存都会让 savedNote 变化，
    //    若把它当 key，正在输入的内容会被重置（与教务 WebView 重载冲掉输入同一类 bug）。
    var draft by remember(target.noteKey) { mutableStateOf(savedNote) }
    // 异步补填：DataStore 首次 emit 晚于弹窗打开时，草稿为空则回填已存备注；
    // 用户已开始输入（draft 非空）则绝不覆盖。
    androidx.compose.runtime.LaunchedEffect(target.noteKey, savedNote) {
        if (draft.isEmpty() && savedNote.isNotEmpty()) draft = savedNote
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (targets.size > 1) {
                GlassSegmentedControl(
                    options = targets.map { it.courseName },
                    selectedIndex = selectedIndex.coerceIn(0, targets.lastIndex),
                    onSelectedChange = { selectedIndex = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text(
                text = target.courseName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            DetailMetaRow(
                icon = Icons.Filled.Schedule,
                label = "时间",
                value = target.timeLabel,
            )

            DetailMetaRow(
                icon = Icons.Filled.LocationOn,
                label = "教室",
                value = target.fullRoom ?: "未指定教室",
            )

            target.teacherName?.let { teacher ->
                DetailMetaRow(
                    icon = Icons.Filled.Person,
                    label = "教师",
                    value = teacher,
                )
            }

            // ── 调课 / 停课操作区 ──────────────────────────────────────────
            // 只有从周课表点开（带 session）时才有；「今天」时间轴不传回调，这里整块不出现。
            target.session?.let { session ->
                val isCustom = session.source == ScheduleRepository.SOURCE_CUSTOM
                if (isCustom) {
                    if (onEditCustomPlan != null || onDeleteCustomPlan != null) {
                        HorizontalDivider(Modifier.padding(vertical = 2.dp))
                        Text(
                            text = "自定义课程",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            onEditCustomPlan?.let { edit ->
                                OutlinedButton(onClick = { edit(session) }) { Text("编辑") }
                            }
                            onDeleteCustomPlan?.let { delete ->
                                OutlinedButton(onClick = { delete(session) }) {
                                    Text("删除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                } else {
                    val hasActions = onAdjustSingleWeek != null ||
                        onAdjustLongTerm != null ||
                        onRestoreOriginal != null
                    if (hasActions) {
                        HorizontalDivider(Modifier.padding(vertical = 2.dp))
                        if (session.overrideId != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "已手动调整",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .background(
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                            RoundedCornerShape(6.dp),
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                                Text(
                                    text = "原：" +
                                        ScheduleText.weekdayName(session.origWeekday) +
                                        " 第 ${session.origStartUnit}-${session.origEndUnit} 节",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            onAdjustSingleWeek?.let { adjust ->
                                OutlinedButton(onClick = { adjust(session) }) {
                                    Text("仅调整本次（第 ${session.weekIndex} 周）")
                                }
                            }
                            onAdjustLongTerm?.let { adjust ->
                                OutlinedButton(onClick = { adjust(session) }) {
                                    Text("长期修改")
                                }
                            }
                        }
                        onRestoreOriginal?.let { restore ->
                            if (session.overrideId != null) {
                                OutlinedButton(
                                    onClick = { restore(session) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("恢复教务原样")
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 2.dp))

            Text(
                text = "课程备注",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("记录作业、教材、实验要求或调课提醒…") },
                minLines = 2,
                maxLines = 5,
            )

            Spacer(Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        draft = ""
                        onSaveNote(target.noteKey, "")
                        onDismiss()
                    },
                    enabled = draft.isNotBlank() || savedNote.isNotBlank(),
                ) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSaveNote(target.noteKey, draft)
                        onDismiss()
                    },
                ) {
                    Text("保存")
                }
            }
        }
    }
}

@Composable
private fun DetailMetaRow(
    icon: ImageVector,
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
