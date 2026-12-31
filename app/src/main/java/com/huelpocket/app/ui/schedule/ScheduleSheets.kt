package com.huelpocket.app.ui.schedule

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.huelpocket.app.core.HuelSemester
import com.huelpocket.app.data.prefs.ExamItem
import com.huelpocket.app.data.prefs.daysUntilExam
import com.huelpocket.app.data.prefs.parseExamClock
import com.huelpocket.app.domain.Semester
import com.huelpocket.app.domain.SemesterCatalog
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.theme.UiTokens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 课表「···」右上角悬浮毛玻璃菜单（iOS 18 / OriginOS 5 风格）：
 * - 顶部 3 枚等宽快捷图标按钮（刷新 / 考试 / 导出），1 步直达高频动作；
 * - 中间轻度凹槽分组隔断；
 * - 下方左文字右线性图标清爽列表（学期与校历 / 调课记录 / 显示与作息），零重复入口、视觉轻盈不遮主屏。
 */
@Composable
internal fun ScheduleMorePopover(
    semesterName: String?,
    termHint: String?,
    hasNewEasTerm: Boolean,
    examCount: Int,
    refreshing: Boolean,
    canExport: Boolean,
    overrideCount: Int,
    onRefresh: () -> Unit,
    onOpenExams: () -> Unit,
    onExportIcs: () -> Unit,
    onOpenSemesters: () -> Unit,
    onOpenOverrides: () -> Unit,
    onOpenDisplaySettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(
            x = with(density) { 104.dp.roundToPx() },
            y = with(density) { 42.dp.roundToPx() },
        ),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(140)) + scaleIn(
                initialScale = 0.92f,
                transformOrigin = TransformOrigin(0.84f, 0f),
                animationSpec = spring(stiffness = 560f, dampingRatio = 0.86f),
            ),
        ) {
            Surface(
                modifier = Modifier.width(238.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                tonalElevation = 6.dp,
                shadowElevation = 18.dp,
                border = BorderStroke(
                    width = 0.75.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f),
                ),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    // 顶部 3 枚等宽快捷操作（刷新 / 考试 / 导出）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PopoverQuickAction(
                            icon = Icons.Rounded.Sync,
                            label = if (refreshing) "同步中" else "刷新",
                            tint = MaterialTheme.colorScheme.onSurface,
                            enabled = !refreshing,
                            loading = refreshing,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDismiss()
                                onRefresh()
                            },
                        )
                        Box(
                            Modifier
                                .width(0.5.dp)
                                .fillMaxHeight()
                                .padding(vertical = 12.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        )
                        PopoverQuickAction(
                            icon = Icons.Rounded.EventAvailable,
                            label = if (examCount > 0) "考试 $examCount" else "考试",
                            tint = if (examCount > 0) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDismiss()
                                onOpenExams()
                            },
                        )
                        Box(
                            Modifier
                                .width(0.5.dp)
                                .fillMaxHeight()
                                .padding(vertical = 12.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        )
                        PopoverQuickAction(
                            icon = Icons.Rounded.IosShare,
                            label = "导出",
                            tint = MaterialTheme.colorScheme.onSurface,
                            enabled = canExport,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDismiss()
                                onExportIcs()
                            },
                        )
                    }

                    // 轻度凹槽分组隔断（iOS 18 UIMenu 经典分层）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.65f)),
                    )

                    // 下方左文字右线性图标列表
                    val termSubtitle = when {
                        !termHint.isNullOrBlank() -> "$termHint · 切换与校历"
                        hasNewEasTerm -> "有新学期 · 点击切换"
                        else -> "切换学期与校历"
                    }
                    PopoverMenuRow(
                        title = semesterName ?: "选择学期",
                        subtitle = termSubtitle,
                        subtitleAccent = hasNewEasTerm,
                        icon = Icons.Rounded.DateRange,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDismiss()
                            onOpenSemesters()
                        },
                    )

                    if (overrideCount > 0) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                            thickness = 0.5.dp,
                        )
                        PopoverMenuRow(
                            title = "调课记录",
                            subtitle = "$overrideCount 条手动调整",
                            icon = Icons.Rounded.EditCalendar,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDismiss()
                                onOpenOverrides()
                            },
                        )
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                        thickness = 0.5.dp,
                    )
                    PopoverMenuRow(
                        title = "显示与作息",
                        subtitle = "节次时间与提醒",
                        icon = Icons.Rounded.Tune,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDismiss()
                            onOpenDisplaySettings()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PopoverQuickAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 13.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(19.dp),
                strokeWidth = 2.dp,
                color = tint,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 11.sp,
            color = tint.copy(alpha = 0.9f),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PopoverMenuRow(
    title: String,
    subtitle: String? = null,
    subtitleAccent: Boolean = false,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 11.sp,
                    color = if (subtitleAccent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * 学期管理底部面板（极简减负版）：
 * - 清晰展示当前启用学期、各学期已缓存课程门数与「教务新开放」状态；
 * - 内置本学期第 1 周周一快捷校准，一步完成。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SemesterManagerSheet(
    semesters: List<Semester>,
    currentSemester: Semester?,
    easRecommendedSemesterId: Int?,
    semesterCourseCounts: Map<Int, Int>,
    weekOneStart: LocalDate?,
    totalWeeks: Int,
    weekConfirmed: Boolean,
    onSelectSemester: (Semester) -> Unit,
    onCalibrateWeekStart: (LocalDate) -> Unit,
    onOpenFullSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showDatePicker by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "学期管理",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = {
                    onDismiss()
                    onOpenFullSettings()
                }) {
                    Text("作息与设置")
                }
            }

            if (semesters.isNotEmpty()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        semesters.forEachIndexed { idx, sem ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                )
                            }
                            val isActive = sem.id == currentSemester?.id
                            val isEasNew = sem.id == easRecommendedSemesterId && !isActive
                            val count = semesterCourseCounts[sem.id] ?: 0
                            val termKey = remember(sem.code, sem.schoolYear, sem.nameZh) {
                                SemesterCatalog.parseTermKey(sem.code, sem.schoolYear, sem.nameZh)
                            }
                            val sub = buildList {
                                if (isEasNew) add("教务新开放")
                                if (count > 0) add("已缓存 $count 门课") else add("暂无排课")
                                if (count == 0 && termKey != null) {
                                    add("预计 ${HuelSemester.defaultWeekOneStartFor(termKey)} 开学")
                                }
                            }.joinToString(" · ")

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectSemester(sem)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = sem.nameZh,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isActive) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isActive) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "当前启用",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Text(
                                        text = "切换",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (currentSemester != null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showDatePicker = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "本学期第 1 周周一",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = buildString {
                                    append(weekOneStart?.toString() ?: "未设置")
                                    append(" · 共 $totalWeeks 周")
                                    if (!weekConfirmed) append(" · 待确认")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "校准 ›",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = (weekOneStart ?: LocalDate.now())
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val selected = pickerState.selectedDateMillis?.let { ms ->
                        Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    if (selected != null) {
                        onCalibrateWeekStart(selected)
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

/**
 * 考试日程底部面板（双通道：教务自动同步防清空 + 手动新增/编辑/删除 + 考前 60 分钟提醒开关）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExamScheduleSheet(
    semester: Semester?,
    exams: List<ExamItem>,
    syncing: Boolean,
    syncHint: String?,
    onSync: () -> Unit,
    onSave: (ExamItem) -> Unit,
    onDelete: (String) -> Unit,
    onToggleRemind: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val today = remember { LocalDate.now() }
    var editingExam by remember { mutableStateOf<ExamItem?>(null) }
    var showForm by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "考试日程",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (semester != null) {
                        Text(
                            text = semester.nameZh,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = onSync, enabled = !syncing && semester != null) {
                        if (syncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Spacer(Modifier.size(4.dp))
                        Text("同步")
                    }
                    TextButton(
                        onClick = {
                            editingExam = null
                            showForm = !showForm
                        },
                        enabled = semester != null,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text("添加")
                    }
                }
            }

            if (!syncHint.isNullOrBlank()) {
                Text(
                    text = syncHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (showForm && semester != null) {
                ExamInlineEditor(
                    semesterId = semester.id,
                    initial = editingExam,
                    onCancel = {
                        showForm = false
                        editingExam = null
                    },
                    onSave = { saved ->
                        onSave(saved)
                        showForm = false
                        editingExam = null
                    },
                )
            }

            if (exams.isEmpty()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "暂无考试安排",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "可点右上角从教务同步，或手动添加随堂考与期末考试",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                val sorted = remember(exams) {
                    exams.sortedWith(compareBy({ it.examDate }, { it.startTime }, { it.courseName }))
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        sorted.forEachIndexed { idx, exam ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                )
                            }
                            val diff = daysUntilExam(exam, today)
                            val countdownLabel = when {
                                diff == null -> ""
                                diff < 0L -> "已结束"
                                diff == 0L -> "今天"
                                diff == 1L -> "明天"
                                else -> "${diff}天后"
                            }
                            val ended = diff != null && diff < 0L
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        editingExam = exam
                                        showForm = true
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = exam.courseName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (ended) {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (countdownLabel.isNotEmpty()) {
                                            Text(
                                                text = countdownLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (ended) {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                } else {
                                                    MaterialTheme.colorScheme.error
                                                },
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    val sub = buildList {
                                        val shortDate = exam.examDate.removePrefix("${today.year}-")
                                        add("$shortDate ${exam.startTime}-${exam.endTime}")
                                        exam.locationSummary().takeIf { it.isNotBlank() }?.let(::add)
                                    }.joinToString(" · ")
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                if (!ended) {
                                    IconButton(
                                        onClick = { onToggleRemind(exam.id, !exam.remindEnabled) },
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (exam.remindEnabled) {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                                },
                                            ),
                                    ) {
                                        Icon(
                                            imageVector = if (exam.remindEnabled) {
                                                Icons.Rounded.NotificationsActive
                                            } else {
                                                Icons.Rounded.NotificationsOff
                                            },
                                            contentDescription = if (exam.remindEnabled) "已开考前提醒" else "已关考前提醒",
                                            tint = if (exam.remindEnabled) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onDelete(exam.id) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "删除考试",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExamInlineEditor(
    semesterId: Int,
    initial: ExamItem?,
    onCancel: () -> Unit,
    onSave: (ExamItem) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.courseName.orEmpty()) }
    var examDate by remember(initial) {
        mutableStateOf(initial?.parsedDate() ?: LocalDate.now().plusDays(1))
    }
    var startTime by remember(initial) { mutableStateOf(initial?.startTime ?: "09:00") }
    var endTime by remember(initial) { mutableStateOf(initial?.endTime ?: "11:00") }
    var location by remember(initial) { mutableStateOf(initial?.location.orEmpty()) }
    var seatNo by remember(initial) { mutableStateOf(initial?.seatNo.orEmpty()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (initial == null) "添加考试" else "编辑考试",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; errorMsg = null },
                label = { Text("考试科目") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .clickable { showDatePicker = true }
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                ) {
                    Text(
                        text = "日期：$examDate",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                OutlinedTextField(
                    value = startTime,
                    onValueChange = { startTime = it; errorMsg = null },
                    label = { Text("开始") },
                    singleLine = true,
                    modifier = Modifier.weight(0.65f),
                )
                OutlinedTextField(
                    value = endTime,
                    onValueChange = { endTime = it; errorMsg = null },
                    label = { Text("结束") },
                    singleLine = true,
                    modifier = Modifier.weight(0.65f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("考场（选填）") },
                    singleLine = true,
                    modifier = Modifier.weight(1.3f),
                )
                OutlinedTextField(
                    value = seatNo,
                    onValueChange = { seatNo = it },
                    label = { Text("座位号") },
                    singleLine = true,
                    modifier = Modifier.weight(0.7f),
                )
            }
            if (!errorMsg.isNullOrBlank()) {
                Text(
                    text = errorMsg.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onCancel) { Text("取消") }
                TextButton(onClick = {
                    val cleanName = name.trim()
                    if (cleanName.isEmpty()) {
                        errorMsg = "请填写考试科目"
                        return@TextButton
                    }
                    val s = parseExamClock(startTime)
                    val e = parseExamClock(endTime)
                    if (s == null || e == null || !e.isAfter(s)) {
                        errorMsg = "请填写正确时间格式（如 09:00 与 11:00）"
                        return@TextButton
                    }
                    val normStart = "${s.hour.toString().padStart(2, '0')}:${s.minute.toString().padStart(2, '0')}"
                    val normEnd = "${e.hour.toString().padStart(2, '0')}:${e.minute.toString().padStart(2, '0')}"
                    onSave(
                        ExamItem(
                            id = initial?.id ?: ExamItem.newManualId(),
                            semesterId = semesterId,
                            courseName = cleanName,
                            examDate = examDate.toString(),
                            startTime = normStart,
                            endTime = normEnd,
                            location = location.trim(),
                            seatNo = seatNo.trim(),
                            source = initial?.source ?: ExamItem.SOURCE_MANUAL,
                            remindEnabled = initial?.remindEnabled ?: true,
                            remindLeadMinutes = initial?.remindLeadMinutes ?: ExamItem.DEFAULT_EXAM_LEAD_MINUTES,
                        ),
                    )
                }) { Text("保存") }
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = examDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { ms ->
                        examDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showDatePicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}
