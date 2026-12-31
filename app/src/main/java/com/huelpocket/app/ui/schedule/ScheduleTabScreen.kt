package com.huelpocket.app.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.core.HuelSemester
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.today.HomeLayoutSheet
import com.huelpocket.app.ui.today.TodayScreen
import com.huelpocket.app.ui.today.TodayTimelineViewModel
import com.huelpocket.glassui.GlassSegmentedControl
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class ScheduleTabView { DAY, WEEK }

private val HEADER_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)

/**
 * 课表 Tab：日 / 周一体化入口（方案 A 极简零二行融合顶栏）。
 *
 * - 日视图：左侧清爽衬线日期（无多余胶囊），副标题安静呈现周次与今日概览，右侧「日 / 周」切换。
 * - 周视图：零二行单区融合——主标题即「第 X 周 ▾」（点开快捷选周），副行轻附「学期 · 考试」，
 *   右侧「···」与「日 / 周」一排收口，把首屏垂直空间全部留给课表网格。
 */
@Composable
fun ScheduleTabScreen(
    onOpenLogin: () -> Unit,
    onOpenDisplaySettings: () -> Unit,
    onOpenFocus: () -> Unit,
    onOpenPrompt: () -> Unit,
    onOpenStudyBoard: () -> Unit,
) {
    val defaultView = if (LocalDate.now().dayOfWeek.value in 1..5) {
        ScheduleTabView.DAY
    } else {
        ScheduleTabView.WEEK
    }
    var viewIndex by rememberSaveable {
        mutableIntStateOf(defaultView.ordinal)
    }
    var showHomeLayoutSheet by rememberSaveable { mutableStateOf(false) }
    var weekDrawerExpanded by rememberSaveable { mutableStateOf(false) }
    var showSemesterSheet by remember { mutableStateOf(false) }
    var showExamSheet by remember { mutableStateOf(false) }
    var examSyncHint by remember { mutableStateOf<String?>(null) }
    var showMorePopover by remember { mutableStateOf(false) }
    var overridesTrigger by remember { mutableIntStateOf(0) }
    var exportTrigger by remember { mutableIntStateOf(0) }

    val timelineVm: TodayTimelineViewModel = viewModel()
    val scheduleVm: ScheduleViewModel = viewModel()
    val timeline by timelineVm.state.collectAsStateWithLifecycle()
    val scheduleState by scheduleVm.state.collectAsStateWithLifecycle()
    val today by rememberToday()
    val dateHeaderText = remember(today) { HEADER_DATE_FMT.format(today) }

    // 首次进入同步预热 ScheduleViewModel，保证顶栏与考试/学期数据随时就绪
    LaunchedEffect(Unit) { scheduleVm.start() }

    // 当前启用学期或考试数据变化时，日视图时间轴同步刷新（彻底消除日/周割裂）
    LaunchedEffect(scheduleState.currentSemester?.id, scheduleState.exams.size) {
        timelineVm.reload()
    }

    val isWeekView = viewIndex == ScheduleTabView.WEEK.ordinal
    val semester = scheduleState.currentSemester
    val hasNewEasTerm = scheduleState.easRecommendedSemesterId != null &&
        semester != null &&
        scheduleState.easRecommendedSemesterId != semester.id &&
        scheduleState.semesters.any { it.id == scheduleState.easRecommendedSemesterId }
    val canExport = semester != null &&
        (scheduleState.sessions.isNotEmpty() || scheduleState.exams.isNotEmpty()) &&
        !scheduleState.loading

    val weekTitleText = remember(
        scheduleState.currentWeek,
        scheduleState.weekStatus,
        semester,
        dateHeaderText,
    ) {
        val status = scheduleState.weekStatus
        when {
            semester == null -> dateHeaderText
            status?.phase == HuelSemester.Phase.BEFORE_START && scheduleState.currentWeek <= 1 -> status.pillLabel
            status?.phase == HuelSemester.Phase.VACATION && scheduleState.currentWeek <= 1 -> status.pillLabel
            else -> "第 ${scheduleState.currentWeek} 周"
        }
    }
    val browsingNonCurrentWeek = isWeekView &&
        scheduleState.realWeek != null &&
        scheduleState.currentWeek != scheduleState.realWeek

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // 统一单区顶栏：日视图清爽日期；周视图「第 X 周 ▾ + 学期 · 考试」与右侧「··· + 日/周」一排融合
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!isWeekView) {
                    // 日视图：去掉周四旁多余胶囊，只保留纯粹衬线大标题
                    Text(
                        text = dateHeaderText,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (timeline.loaded) {
                        val baseSummary = when {
                            timeline.todayExamCount > 0 && timeline.courseCount > 0 ->
                                "今日 ${timeline.courseCount} 课 · ${timeline.todayExamCount} 场考试"
                            timeline.todayExamCount > 0 ->
                                "今日 ${timeline.todayExamCount} 场考试"
                            timeline.courseCount > 0 ->
                                "今日 ${timeline.courseCount} 项安排"
                            timeline.upcomingExams.isNotEmpty() ->
                                "今日无课 · 近期 ${timeline.upcomingExams.size} 场考试"
                            else -> "今日无安排"
                        }
                        val summary = when {
                            timeline.weekPhase == HuelSemester.Phase.BEFORE_START &&
                                timeline.weekLabel.isNotEmpty() -> {
                                if (timeline.courseCount == 0 && timeline.todayExamCount == 0 && timeline.upcomingExams.isEmpty()) {
                                    timeline.weekLabel
                                } else {
                                    "${timeline.weekLabel} · $baseSummary"
                                }
                            }
                            timeline.weekPillLabel.isNotEmpty() ->
                                "${timeline.weekPillLabel} · $baseSummary"
                            else -> baseSummary
                        }
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    // 周视图纯单行顶栏：只保留「第 X 周 ⌄」（消除下方重复的学期与考试行）
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .then(
                                if (semester != null) {
                                    Modifier.clickable { weekDrawerExpanded = !weekDrawerExpanded }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = weekTitleText,
                            style = MaterialTheme.typography.titleLarge,
                            color = if (browsingNonCurrentWeek) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            softWrap = false,
                        )
                        if (semester != null) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "展开选周",
                                tint = if (browsingNonCurrentWeek) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        if (scheduleState.refreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(start = 2.dp)
                                    .size(13.dp),
                                strokeWidth = 1.8.dp,
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isWeekView) {
                    Box {
                        IconButton(
                            onClick = { showMorePopover = !showMorePopover },
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .then(
                                    if (showMorePopover) {
                                        Modifier.background(
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                                        )
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreHoriz,
                                contentDescription = "更多课表操作",
                                tint = if (showMorePopover) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        if (showMorePopover) {
                            val preStartHint = scheduleState.weekStatus
                                ?.takeIf { it.phase == HuelSemester.Phase.BEFORE_START }
                                ?.label
                            ScheduleMorePopover(
                                semesterName = semester?.nameZh,
                                termHint = preStartHint,
                                hasNewEasTerm = hasNewEasTerm,
                                examCount = scheduleState.exams.size,
                                refreshing = scheduleState.refreshing,
                                canExport = canExport,
                                overrideCount = scheduleState.overrides.size,
                                onRefresh = { scheduleVm.refresh() },
                                onOpenExams = {
                                    examSyncHint = null
                                    showExamSheet = true
                                },
                                onExportIcs = { exportTrigger++ },
                                onOpenSemesters = { showSemesterSheet = true },
                                onOpenOverrides = { overridesTrigger++ },
                                onOpenDisplaySettings = onOpenDisplaySettings,
                                onDismiss = { showMorePopover = false },
                            )
                        }
                    }
                }

                GlassSegmentedControl(
                    options = listOf("日", "周"),
                    selectedIndex = viewIndex,
                    onSelectedChange = { next ->
                        viewIndex = next
                        if (next == ScheduleTabView.DAY.ordinal) {
                            weekDrawerExpanded = false
                        }
                    },
                    modifier = Modifier.width(100.dp),
                )
            }
        }

        Box(Modifier.weight(1f)) {
            when (viewIndex) {
                ScheduleTabView.DAY.ordinal -> TodayScreen(
                    onOpenLogin = onOpenLogin,
                    onOpenFocus = onOpenFocus,
                    onOpenPrompt = onOpenPrompt,
                    onOpenStudyBoard = onOpenStudyBoard,
                    onOpenHomeLayout = { showHomeLayoutSheet = true },
                    onOpenExams = {
                        examSyncHint = null
                        showExamSheet = true
                    },
                    timelineVm = timelineVm,
                )
                else -> ScheduleScreen(
                    onOpenLogin = onOpenLogin,
                    onOpenDisplaySettings = onOpenDisplaySettings,
                    vm = scheduleVm,
                    weekDrawerExpanded = weekDrawerExpanded,
                    onWeekDrawerExpandedChange = { weekDrawerExpanded = it },
                    onOpenSemesterSheet = { showSemesterSheet = true },
                    onOpenExamSheet = {
                        examSyncHint = null
                        showExamSheet = true
                    },
                    overridesTrigger = overridesTrigger,
                    exportTrigger = exportTrigger,
                )
            }
        }
    }

    if (showHomeLayoutSheet) {
        val uiPrefs by AppGraph.uiPrefsStore.flow
            .collectAsStateWithLifecycle(initialValue = UiPrefs())
        HomeLayoutSheet(
            uiPrefs = uiPrefs,
            onDismiss = { showHomeLayoutSheet = false },
        )
    }

    if (showSemesterSheet) {
        SemesterManagerSheet(
            semesters = scheduleState.semesters,
            currentSemester = semester,
            easRecommendedSemesterId = scheduleState.easRecommendedSemesterId,
            semesterCourseCounts = scheduleState.semesterCourseCounts,
            weekOneStart = scheduleState.weekStatus?.weekOneStart,
            totalWeeks = scheduleState.totalWeeks.coerceAtLeast(1),
            weekConfirmed = scheduleState.weekStatus?.needsConfirmation != true,
            onSelectSemester = { sem -> scheduleVm.selectSemester(sem) },
            onCalibrateWeekStart = { date -> scheduleVm.setCurrentSemesterWeekOneStart(date) },
            onOpenFullSettings = onOpenDisplaySettings,
            onDismiss = { showSemesterSheet = false },
        )
    }

    if (showExamSheet) {
        ExamScheduleSheet(
            semester = semester,
            exams = scheduleState.exams,
            syncing = scheduleState.syncingExams,
            syncHint = examSyncHint,
            onSync = { scheduleVm.syncExams { examSyncHint = it } },
            onSave = { item -> scheduleVm.saveExam(item) },
            onDelete = { id -> scheduleVm.deleteExam(id) },
            onToggleRemind = { id, on -> scheduleVm.toggleExamRemind(id, on) },
            onDismiss = { showExamSheet = false },
        )
    }
}
