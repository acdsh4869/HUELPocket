package com.huelpocket.app.ui.schedule

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.core.HuelSemester
import com.huelpocket.app.data.prefs.CourseNoteStore
import com.huelpocket.app.data.prefs.ExamItem
import com.huelpocket.app.data.prefs.ScheduleOverride
import com.huelpocket.app.data.prefs.ScheduleOverrideScope
import com.huelpocket.app.data.prefs.examWeekIndex
import com.huelpocket.app.data.prefs.examWeekday
import com.huelpocket.app.data.prefs.mapExamToUnitRange
import com.huelpocket.app.data.repo.ScheduleRepository
import com.huelpocket.app.domain.Plan
import com.huelpocket.app.domain.PlanKind
import com.huelpocket.app.domain.Session
import com.huelpocket.app.domain.WeekMode
import com.huelpocket.app.ui.components.PaperFoldLoadingIndicator
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.glassui.GlassLevel
import com.huelpocket.glassui.GlassSurface
import com.huelpocket.glassui.GlassTheme
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val WEEKDAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val DATE_FMT = DateTimeFormatter.ofPattern("M/d", Locale.getDefault())

/** 全网格唯一行高常量：左侧时间格、课程块、分隔线、调试线全部由它推导 */
private val ROW_HEIGHT = 68.dp

/**
 * 左侧时间列宽：**由 54dp 收到 40dp**。
 *
 * 旧值 54dp + 每天 60dp 时 7 列总宽 474dp，而主流手机（360~412dp）可用宽度只有
 * 360~412dp —— 首屏把「周日」整列裁到屏幕右侧之外且没有任何提示。
 * 40dp 足够放下 `08:00` / `21:25`（字号 9sp + maxLines = 1）。
 */
private val UNIT_COL_WIDTH = 40.dp

/** 每天列的**最小**宽度：低于它就只能靠横滑，不再挤压变形 */
private val DAY_COL_MIN_WIDTH = 46.dp

private val HEADER_HEIGHT = 44.dp

/** 空白格 / 「添加课程」弹窗携带的预填信息 */
private data class PlanEditorRequest(
    val initial: Plan? = null,
    val weekday: Int = 1,
    val startUnit: Int = 1,
    val endUnit: Int = 2,
    val currentWeek: Int = 1,
    /** 新建时默认「临时单次（仅当前周）」 */
    val onlyCurrentWeek: Boolean = true,
)

/** 调课弹窗的请求（singleWeek = 仅本次 / false = 长期） */
private data class AdjustRequest(
    val session: Session,
    val singleWeek: Boolean,
)


/**
 * 课表页：周课表网格 + 周次切换。
 *
 * HUEL 版本：简化实现。左右箭头切周，网格按星期×节次展示课程。
 * 固定嵌在「课表」Tab 的周视图里，不自带 Scaffold / 顶栏。
 */
@Composable
fun ScheduleScreen(
    onOpenLogin: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenDisplaySettings: () -> Unit,
    vm: ScheduleViewModel = viewModel(),
    weekDrawerExpanded: Boolean = false,
    onWeekDrawerExpandedChange: (Boolean) -> Unit = {},
    onOpenSemesterSheet: () -> Unit = {},
    onOpenExamSheet: () -> Unit = {},
    overridesTrigger: Int = 0,
    exportTrigger: Int = 0,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    // 首次进入自动加载
    LaunchedEffect(Unit) { vm.start() }

    // 从登录页 / 设置页 / 后台返回时，重新按今天对准教学周
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.realignToCurrentWeek()
    }

    val semester = state.currentSemester
    val sessions = state.sessions
    val periods = state.periods
    val exams = state.exams

    val context = LocalContext.current
    val exportScope = rememberCoroutineScope()
    val editScope = rememberCoroutineScope()
    var exportHint by remember { mutableStateOf<String?>(null) }
    val courseNotes by AppGraph.courseNoteStore.notesState
        .collectAsStateWithLifecycle()
    var selectedCourses by remember { mutableStateOf<List<CourseDetailTarget>?>(null) }
    var planRequest by remember { mutableStateOf<PlanEditorRequest?>(null) }
    var adjustRequest by remember { mutableStateOf<AdjustRequest?>(null) }
    var showOverridesSheet by remember { mutableStateOf(false) }
    var pendingDeletePlan by remember { mutableStateOf<Plan?>(null) }
    // 自定义课程 / 日程的完整记录（编辑要带原周次，Session 只有单独一周）
    var customPlans by remember { mutableStateOf<List<Plan>>(emptyList()) }
    val maxUnit = periods.maxOfOrNull { it.indexNo } ?: 13
    val totalWeeks = state.totalWeeks.coerceAtLeast(1)
    val availableWeeks = remember(semester?.weekIndices, totalWeeks) {
        val base = semester?.weekIndices?.takeIf { it.isNotEmpty() } ?: (1..totalWeeks).toList()
        if (base.size < totalWeeks) (1..totalWeeks).toList() else base
    }
    val weekOneMonday = remember(state.weekStatus?.weekOneStart) {
        state.weekStatus?.weekOneStart?.let {
            com.huelpocket.app.core.WeekMath.startOfWeek(it, com.huelpocket.app.core.WeekStartDay.MONDAY)
        }
    }
    val examWeeksSet = remember(exams, weekOneMonday) {
        exams.mapNotNull { examWeekIndex(it, weekOneMonday) }.toSet()
    }

    // 学期切换 / 保存后重读自定义课程：编辑弹窗要拿到完整周次
    LaunchedEffect(semester?.id, sessions) {
        val target = semester ?: return@LaunchedEffect
        customPlans = runCatching { vm.customPlans(target.id) }.getOrDefault(emptyList())
    }

    /** 空白格点击 / 空白态「添加课程」：直接带出该格的星期、起始节与当前周 */
    fun openPlanEditor(weekday: Int, startUnit: Int, endUnit: Int = startUnit) {
        val clampedStart = startUnit.coerceIn(1, maxUnit)
        planRequest = PlanEditorRequest(
            weekday = weekday.coerceIn(1, 7),
            startUnit = clampedStart,
            endUnit = endUnit.coerceIn(clampedStart, maxUnit),
            currentWeek = state.currentWeek,
            onlyCurrentWeek = true,
        )
    }

    fun exportCourseTable() {
        val targetSemester = semester
        if (targetSemester == null || (sessions.isEmpty() && exams.isEmpty())) {
            exportHint = "当前学期暂无课表或考试可导出"
            return
        }
        exportHint = null
        exportScope.launch {
            runCatching {
                val result = CourseIcsExporter.write(
                    context = context,
                    semester = targetSemester,
                    sessions = sessions,
                    periods = periods,
                    weekOneStart = state.weekStatus?.weekOneStart,
                    exams = exams,
                )
                val uri = FileProvider.getUriForFile(
                    context,
                    context.packageName + ".fileprovider",
                    result.file,
                )
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/calendar"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(send, "导出课程表"))
                result
            }.onSuccess { result ->
                val examSuffix = if (exams.isNotEmpty()) "（含 ${exams.size} 场考试）" else ""
                exportHint = if (result.skipped > 0) {
                    "已生成日历文件$examSuffix，跳过 ${result.skipped} 条缺日期项"
                } else {
                    "已生成日历文件$examSuffix"
                }
            }.onFailure {
                exportHint = "导出失败：" + (it.message ?: "未知错误")
            }
        }
    }

    LaunchedEffect(overridesTrigger) {
        if (overridesTrigger > 0) showOverridesSheet = true
    }
    LaunchedEffect(exportTrigger) {
        if (exportTrigger > 0) exportCourseTable()
    }

    LaunchedEffect(exportHint) {
        if (exportHint != null) {
            delay(4_000L)
            exportHint = null
        }
    }

    val content: @Composable (PaddingValues) -> Unit = { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // 按需展开的快捷选周抽屉（默认收起 0dp，点顶栏「第 X 周 ▾」才展开，选完自动收回）
            AnimatedVisibility(
                visible = weekDrawerExpanded && semester != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                QuickWeekDrawer(
                    currentWeek = state.currentWeek,
                    realWeek = state.realWeek,
                    totalWeeks = totalWeeks,
                    examWeeks = examWeeksSet,
                    onSelectWeek = { wk ->
                        vm.selectWeek(wk)
                        onWeekDrawerExpandedChange(false)
                    },
                    onBackToCurrent = {
                        vm.backToCurrentWeek()
                        onWeekDrawerExpandedChange(false)
                    },
                )
            }

            // 缓存/导出/开学待确认提示（仅异常或需要操作时轻量浮现）
            state.cacheNotice?.let { notice ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.cacheNoticeNeedsLogin) {
                        TextButton(onClick = onOpenLogin) { Text("去登录") }
                    }
                }
            }

            exportHint?.let { hint ->
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            if (state.weekStatus?.needsConfirmation == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "请确认本学期第 1 周周一，保证周次准确",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenSemesterSheet) { Text("校准") }
                }
            }

            if (state.loading && semester == null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = LocalDockClearance.current),
                    contentAlignment = Alignment.Center,
                ) {
                    PaperFoldLoadingIndicator(size = 64.dp)
                }
            } else if (!state.loggedIn && semester == null && sessions.isEmpty() && exams.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = LocalDockClearance.current),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("登录后查看课表", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onOpenLogin) { Text("去登录") }
                    }
                }
            } else {
                // 左右滑动切周（无课周/空学期直接干净显示空白网格，不堆多余空态横幅）
                val pagerState = rememberPagerState(
                    initialPage = (state.currentWeek - 1).coerceIn(0, totalWeeks - 1),
                    pageCount = { totalWeeks },
                )
                LaunchedEffect(state.currentWeek, totalWeeks) {
                    val targetPage = (state.currentWeek - 1).coerceIn(0, totalWeeks - 1)
                    if (pagerState.currentPage != targetPage) {
                        pagerState.scrollToPage(targetPage)
                    }
                }
                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.settledPage }
                        .distinctUntilChanged()
                        .collect { page ->
                            val targetWeek = page + 1
                            if (targetWeek != state.currentWeek) {
                                vm.selectWeek(targetWeek)
                            }
                        }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                ) { page ->
                    val pageWeek = page + 1
                    val weekSessions = remember(sessions, pageWeek) {
                        sessions.filter { it.weekIndex == pageWeek }
                    }
                    val weekExams = remember(exams, weekOneMonday, pageWeek) {
                        exams.filter { examWeekIndex(it, weekOneMonday) == pageWeek }
                    }
                    val weekStartDate = remember(weekOneMonday, pageWeek) {
                        weekOneMonday?.plusWeeks((pageWeek - 1).coerceAtLeast(0).toLong())
                    }
                    ScheduleGrid(
                        sessions = weekSessions,
                        ghostSessions = emptyList(),
                        exams = weekExams,
                        periods = periods,
                        currentWeek = pageWeek,
                        realWeek = state.realWeek,
                        weekPhase = state.weekStatus?.phase,
                        weekStartDate = weekStartDate,
                        notes = courseNotes,
                        onCourseClick = { clicked ->
                            selectedCourses = clicked.map { CourseDetailTarget.fromSession(it, periods) }
                        },
                        onExamClick = { onOpenExamSheet() },
                        onEmptySlotClick = { weekday, unit -> openPlanEditor(weekday, unit) },
                    )
                }
            }
        }
    }

    // 宿主 ScheduleTabScreen 已消费 statusBarsPadding，这里不再重复叠加顶部状态栏留白
    Box(Modifier.fillMaxSize()) {
        content(androidx.compose.foundation.layout.PaddingValues(0.dp))
    }

    selectedCourses?.let { targets ->
        CourseDetailSheet(
            targets = targets,
            notes = courseNotes,
            onSaveNote = { key, note ->
                AppGraph.courseNoteStore.saveNoteAsync(key, note)
            },
            onDismiss = { selectedCourses = null },
            onEditCustomPlan = { session ->
                // 自定义课程/日程：用完整 Plan（带整学期周次）打开编辑器；缓存未就绪时即时补查，消除竞态
                selectedCourses = null
                val cached = customPlans.firstOrNull {
                    it.code == session.courseCode && it.semesterId == session.semesterId
                }
                if (cached != null) {
                    planRequest = PlanEditorRequest(
                        initial = cached,
                        weekday = cached.weekday,
                        startUnit = cached.startUnit,
                        endUnit = cached.endUnit,
                        currentWeek = state.currentWeek,
                        onlyCurrentWeek = false,
                    )
                } else {
                    editScope.launch {
                        val loaded = runCatching { vm.customPlans(session.semesterId) }
                            .getOrDefault(emptyList())
                            .firstOrNull { it.code == session.courseCode }
                        if (loaded != null) {
                            planRequest = PlanEditorRequest(
                                initial = loaded,
                                weekday = loaded.weekday,
                                startUnit = loaded.startUnit,
                                endUnit = loaded.endUnit,
                                currentWeek = state.currentWeek,
                                onlyCurrentWeek = false,
                            )
                        }
                    }
                }
            },
            onDeleteCustomPlan = { session ->
                selectedCourses = null
                val cached = customPlans.firstOrNull {
                    it.code == session.courseCode && it.semesterId == session.semesterId
                }
                if (cached != null) {
                    pendingDeletePlan = cached
                } else {
                    editScope.launch {
                        val loaded = runCatching { vm.customPlans(session.semesterId) }
                            .getOrDefault(emptyList())
                            .firstOrNull { it.code == session.courseCode }
                        if (loaded != null) pendingDeletePlan = loaded
                    }
                }
            },
            onAdjustSingleWeek = { session ->
                selectedCourses = null
                adjustRequest = AdjustRequest(session, singleWeek = true)
            },
            onAdjustLongTerm = { session ->
                selectedCourses = null
                adjustRequest = AdjustRequest(session, singleWeek = false)
            },
            onRestoreOriginal = { session ->
                selectedCourses = null
                editScope.launch {
                    vm.clearSlotOverrides(
                        semesterId = session.semesterId,
                        courseCode = session.courseCode,
                        origWeekday = session.origWeekday,
                        origStartUnit = session.origStartUnit,
                    )
                }
            },
        )
    }

    // ── 加课 / 编辑自定义课程 ────────────────────────────────────────
    planRequest?.let { request ->
        val targetSemester = semester
        if (targetSemester == null) {
            planRequest = null
        } else {
            PlanEditDialog(
                initial = request.initial,
                availableWeeks = availableWeeks,
                maxUnit = maxUnit,
                canStartFocus = false,
                currentWeek = request.currentWeek,
                onDismiss = { planRequest = null },
                onSave = { spec ->
                    planRequest = null
                    editScope.launch {
                        runCatching { vm.savePlan(spec) }
                            .onFailure { exportHint = "保存失败：" + (it.message ?: "未知错误") }
                    }
                },
                onDelete = { plan ->
                    planRequest = null
                    pendingDeletePlan = plan
                },
                semesterId = targetSemester.id,
                defaultKind = PlanKind.COURSE,
                defaultWeekday = request.weekday,
                defaultStartUnit = request.startUnit,
                defaultEndUnit = request.endUnit,
                defaultOnlyCurrentWeek = request.onlyCurrentWeek,
            )
        }
    }

    // ── 删除自定义课程 / 日程 ──────────────────────────────────────
    pendingDeletePlan?.let { plan ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDeletePlan = null },
            title = { Text("删除「${plan.name}」？") },
            text = { Text("删掉后它就不再出现在课表、今天和桌面小组件里。") },
            confirmButton = {
                TextButton(onClick = {
                    val target = plan
                    pendingDeletePlan = null
                    editScope.launch { runCatching { vm.deletePlan(target.semesterId, target.code) } }
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePlan = null }) { Text("取消") }
            },
        )
    }

    // ── 调课 / 停课（单次 or 长期）──────────────────────────────────
    adjustRequest?.let { request ->
        val existingLong = state.overrides.firstOrNull {
            it.scope == ScheduleOverrideScope.LONG_TERM &&
                it.semesterId == request.session.semesterId &&
                it.courseCode == request.session.courseCode &&
                it.origWeekday == request.session.origWeekday &&
                it.origStartUnit == request.session.origStartUnit
        }
        CourseAdjustDialog(
            session = request.session,
            semesterId = request.session.semesterId,
            defaultWeek = request.session.weekIndex,
            availableWeeks = availableWeeks,
            maxUnit = maxUnit,
            singleWeek = request.singleWeek,
            existingLongOverride = existingLong,
            onDismiss = { adjustRequest = null },
            onSave = { override ->
                adjustRequest = null
                editScope.launch { runCatching { vm.saveScheduleOverride(override) } }
            },
        )
    }

    // ── 调课记录 ──────────────────────────────────────────────────
    if (showOverridesSheet) {
        val targetSemester = semester
        ScheduleOverridesSheet(
            overrides = state.overrides,
            onDismiss = { showOverridesSheet = false },
            onRemove = { override: ScheduleOverride ->
                editScope.launch { runCatching { vm.removeScheduleOverride(override.id) } }
            },
            onRestoreAll = {
                val id = targetSemester?.id
                showOverridesSheet = false
                if (id != null) {
                    editScope.launch { runCatching { vm.clearSemesterOverrides(id) } }
                }
            },
        )
    }
}

/**
 * 极简按需展开的快捷选周抽屉（默认收起 0dp；含考试周橙色小圆点与「回到本周」按钮）。
 */
@Composable
private fun QuickWeekDrawer(
    currentWeek: Int,
    realWeek: Int?,
    totalWeeks: Int,
    examWeeks: Set<Int>,
    onSelectWeek: (Int) -> Unit,
    onBackToCurrent: () -> Unit,
) {
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        level = GlassLevel.Regular,
        shadow = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (examWeeks.isNotEmpty()) "点选周次（红点为考试周）" else "点选跳转周次",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (realWeek != null && currentWeek != realWeek) {
                    Text(
                        text = "回到第 $realWeek 周",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onBackToCurrent)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            val rows = remember(totalWeeks) { (1..totalWeeks).chunked(10) }
            rows.forEach { rowWeeks ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rowWeeks.forEach { week ->
                        val selected = week == currentWeek
                        val isReal = week == realWeek
                        val hasExam = week in examWeeks
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    when {
                                        selected -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
                                    },
                                )
                                .then(
                                    if (isReal && !selected) {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = RoundedCornerShape(8.dp),
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { onSelectWeek(week) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = week.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = when {
                                        selected -> MaterialTheme.colorScheme.onPrimary
                                        isReal -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                )
                                if (hasExam) {
                                    Box(
                                        modifier = Modifier
                                            .size(4.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (selected) {
                                                    MaterialTheme.colorScheme.onPrimary
                                                } else {
                                                    MaterialTheme.colorScheme.error
                                                },
                                            ),
                                    )
                                }
                            }
                        }
                    }
                    repeat((10 - rowWeeks.size).coerceAtLeast(0)) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * 构建课表行轴：作息表为底，课程节次超出时自动补齐。
 *
 * 为什么不能直接用作息表：用户可能删减过节次、或作息表还没同步；一旦课程有第 14 节
 * （晚课 / 周末集中排课）而轴只到第 13 节，`rowForUnit` 会把它**吸附到最后一行**，
 * 与第 13 节的课叠在一起 → 看上去“周日那节课又不见了”。这里按「45 分钟一节、
 * 课间 10 分钟」继续往后推，补齐缺失节次，保证任何节次都有真实可点击的行。
 *
 * @return 按 indexNo 升序、indexNo 连续的节次列表；`periods` 为空且无课次时返回空表
 *   （由调用方用 `coerceAtLeast(1)` 保证至少一行）。
 */
internal fun buildAxis(
    periods: List<com.huelpocket.app.domain.Period>,
    sessions: List<Session>,
): List<com.huelpocket.app.domain.Period> {
    val sorted = periods.sortedBy { it.indexNo }
    val maxSessionUnit = sessions.maxOfOrNull { it.endUnit } ?: 0
    val maxPeriodUnit = sorted.maxOfOrNull { it.indexNo } ?: 0
    if (sorted.isEmpty() || maxSessionUnit <= maxPeriodUnit) return sorted

    val byIndex = sorted.associateBy { it.indexNo }
    val tail = sorted.last()
    val out = ArrayList<com.huelpocket.app.domain.Period>(maxSessionUnit)
    for (i in 1..maxSessionUnit) {
        val existing = byIndex[i]
        if (existing != null) {
            out += existing
            continue
        }
        // 缺失节次：紧接上一个已知节次，45 分钟一节 + 10 分钟课间
        val prev = out.lastOrNull() ?: tail
        val start = prev.endTime + 10
        val dayPart = when {
            start < 12 * 60 -> "上午"
            start < 18 * 60 -> "下午"
            else -> "晚上"
        }
        out += com.huelpocket.app.domain.Period(
            indexNo = i,
            nameZh = "第${i}节",
            startTime = start,
            endTime = start + 45,
            dayPart = dayPart,
            segmentIndex = prev.segmentIndex,
        )
    }
    return out
}

/**
 * 课程块的**已算好位置**（纯数据，不含 @Composable）。
 *
 * 之前每次重组都要 `for (day in 1..7) sessions.filter{...}.groupBy{...}.sortedBy{...}`，
 * 91 个空白格 + 课程块叠在一起会让滚动时反复分配几十个 List/Map。
 * 现在只依赖 `(sessions, axis)` 用 `remember` 算一次。
 */
private data class GridCoursePlacement(
    val day: Int,
    val row: Int,
    val span: Int,
    val ordered: List<Session>,
)

/**
 * 把网格内的点击坐标换算成「星期 + 行号」。纯函数，方便单测。
 *
 * @param tapX 相对课程层左上角的 x（px）
 * @param tapY 相对课程层左上角的 y（px）
 * @return `(day 1..7, rowIndex 0 until rowCount)`；越界返回 null
 */
internal fun resolveEmptySlotTap(
    tapX: Float,
    tapY: Float,
    dayColWidthPx: Float,
    rowHeightPx: Float,
    rowCount: Int,
): Pair<Int, Int>? {
    if (tapX < 0f || tapY < 0f) return null
    if (dayColWidthPx <= 0f || rowHeightPx <= 0f || rowCount <= 0) return null
    val day = (tapX / dayColWidthPx).toInt() + 1
    val row = (tapY / rowHeightPx).toInt()
    if (day !in 1..7) return null
    if (row !in 0 until rowCount) return null
    return day to row
}

/**
 * 课表网格（超级课程表式布局）：
 *
 * - 行高唯一来源 [ROW_HEIGHT]：左侧时间格与课程层放在**同一个**垂直滚动 Row 里，
 *   时间格逐个固定 ROW_HEIGHT，课程层总高 = 行数 × ROW_HEIGHT，按构造保证对齐；
 * - 课程块只认节次：startUnit/endUnit → 行索引，块高 = (Y-X+1) × ROW_HEIGHT，
 *   从第 X 节的行边界起绝对定位，严禁任何"按开始时间反推行号"；
 * - 行分隔线与调试线基于同一 ROW_HEIGHT 绘制，左右贯通；
 * - **列宽按可用宽度动态算**（[BoxWithConstraints]）：`dayColWidth = (maxWidth - unitCol) / 7`，
 *   保证主流 360~412dp 手机上**周一到周日 7 列一屏完整可见**，周日不会再被挤出屏幕右侧；
 *   极窄屏（< 362dp）下 dayColWidth 会撞到 [DAY_COL_MIN_WIDTH] 下限，此时由
 *   `horizontalScroll` 接管（表头与课程层共用同一个 scrollState，不会错位）。
 */
@Composable
private fun ScheduleGrid(
    sessions: List<Session>,
    ghostSessions: List<Session>,
    exams: List<ExamItem>,
    periods: List<com.huelpocket.app.domain.Period>,
    currentWeek: Int,
    realWeek: Int?,
    weekPhase: HuelSemester.Phase?,
    weekStartDate: LocalDate?,
    notes: Map<String, String>,
    onCourseClick: (List<Session>) -> Unit,
    onExamClick: (ExamItem) -> Unit,
    /** 点空白格：参数为 (星期 1..7, 节次)。null = 不开启热区（旧调用方） */
    onEmptySlotClick: ((Int, Int) -> Unit)? = null,
) {
    val horizontalScroll = rememberScrollState()
    val verticalScroll = rememberScrollState()
    // 行轴唯一来源：DataStore 节次表（默认 13 行），并按当周课程**动态补齐**：
    // 作息表被删减 / 教务给了 11-12、13-14+ 这类晚课时，绝不被作息上限截断。
    val axis = remember(periods, sessions, ghostSessions) { buildAxis(periods, sessions + ghostSessions) }
    val rowCount = axis.size.coerceAtLeast(1)
    val gridHeight = ROW_HEIGHT * rowCount
    // 跨零点自动推进的「今天」与前台整分刷新「当前分钟」，用于实时暗淡已上完的课程
    val today by rememberToday()
    val todayWeekday = today.dayOfWeek.value
    val todayIndex = todayWeekday - 1
    var nowMin by remember {
        mutableIntStateOf(LocalTime.now().let { it.hour * 60 + it.minute })
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = LocalTime.now()
                nowMin = now.hour * 60 + now.minute
                val waitMs = ((60 - now.second) * 1_000L - now.nano / 1_000_000L)
                    .coerceIn(500L, 60_000L)
                delay(waitMs)
            }
        }
    }
    val lineColor = MaterialTheme.colorScheme.outlineVariant

    /** 节次 → 行索引。只认节次号；节次被删除/超出时吸附到最近行（保证课程不丢） */
    fun rowForUnit(unit: Int): Int {
        axis.indexOfFirst { it.indexNo == unit }.takeIf { it >= 0 }?.let { return it }
        if (axis.isEmpty()) return 0
        return when {
            unit <= axis.first().indexNo -> 0
            unit >= axis.last().indexNo -> axis.lastIndex
            else -> axis.indexOfFirst { it.indexNo > unit }.coerceAtLeast(0)
        }
    }

    // 课程块位置只在 (sessions, axis) 变化时算一次
    val placements = remember(sessions, axis) {
        buildList<GridCoursePlacement> {
            for (day in 1..7) {
                sessions.filter { it.weekday == day }
                    .groupBy { rowForUnit(it.startUnit) }
                    .forEach { (row, group) ->
                        val endRow = rowForUnit(group.maxOf { it.endUnit })
                        add(
                            GridCoursePlacement(
                                day = day,
                                row = row,
                                span = (endRow - row + 1).coerceAtLeast(1),
                                ordered = group.sortedBy { it.startUnit },
                            ),
                        )
                    }
            }
        }
    }
    val ghostPlacements = remember(ghostSessions, axis) {
        buildList<GridCoursePlacement> {
            for (day in 1..7) {
                ghostSessions.filter { it.weekday == day }
                    .groupBy { rowForUnit(it.startUnit) }
                    .forEach { (row, group) ->
                        val endRow = rowForUnit(group.maxOf { it.endUnit })
                        add(
                            GridCoursePlacement(
                                day = day,
                                row = row,
                                span = (endRow - row + 1).coerceAtLeast(1),
                                ordered = group.sortedBy { it.startUnit },
                            ),
                        )
                    }
            }
        }
    }
    val examPlacements = remember(exams, axis) {
        exams.mapNotNull { exam ->
            val day = examWeekday(exam) ?: return@mapNotNull null
            val (sUnit, eUnit) = mapExamToUnitRange(exam, axis)
            val row = rowForUnit(sUnit)
            val endRow = rowForUnit(eUnit)
            Triple(exam, day, row to (endRow - row + 1).coerceAtLeast(1))
        }
    }

    // 手势处理器只在 key 变化时重建，所以回调/轴必须取最新一份
    val currentOnEmptySlotClick by rememberUpdatedState(onEmptySlotClick)
    val currentAxis by rememberUpdatedState(axis)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 时间列固定 40dp；剩下 7 等分给周一~周日，下限 46dp（再窄就横滑，不挤压变形）
        val unitColWidth = UNIT_COL_WIDTH
        val availableForDays = (maxWidth - unitColWidth).coerceAtLeast(0.dp)
        val dayColWidth = (availableForDays / 7f).coerceAtLeast(DAY_COL_MIN_WIDTH)
        val gridWidth = dayColWidth * 7
        // 表头时间格与课程层都按同一宽度算，左右严格对齐
        Column(Modifier.fillMaxSize()) {
            // sticky 表头：周几 + 日期，今天高亮；横向滚动与课程区同步
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(HEADER_HEIGHT)
                    .padding(bottom = 2.dp),
            ) {
                Box(Modifier.width(unitColWidth))
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(horizontalScroll),
                ) {
                    WEEKDAY_NAMES.forEachIndexed { index, weekday ->
                        val date = weekStartDate?.plusDays(index.toLong())
                        // 体检 #6：「今天」高亮只在浏览周=今天真实所在周时生效，
                        // 翻到第 3 周的周一不能再高亮
                        val isToday = index == todayIndex &&
                            currentWeek == realWeek &&
                            weekPhase == HuelSemester.Phase.IN_TERM
                        val isPastDay = isWeekdayPast(
                            week = currentWeek,
                            weekday = index + 1,
                            realWeek = realWeek,
                            todayWeekday = todayWeekday,
                            weekPhase = weekPhase,
                        )
                        Box(
                            modifier = Modifier
                                .width(dayColWidth)
                                .height(HEADER_HEIGHT)
                                .padding(horizontal = 1.dp)
                                .then(
                                    if (isToday) {
                                        Modifier.background(
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                                            RoundedCornerShape(8.dp),
                                        )
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    weekday,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = if (dayColWidth < 50.dp) 10.sp else 11.sp,
                                    color = when {
                                        isToday -> MaterialTheme.colorScheme.primary
                                        isPastDay -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                )
                                Text(
                                    date?.let { DATE_FMT.format(it) } ?: "—",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = if (dayColWidth < 50.dp) 9.sp else 10.sp,
                                    color = when {
                                        isToday -> MaterialTheme.colorScheme.primary
                                        isPastDay -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // 主体：左侧时间列与课程层在同一个 Row 里，共用 ROW_HEIGHT；
            // 底部 dock 余量放在 verticalScroll 内部，避免固定裁剪底部节次（如第 6 节）并保证滚到底可完整露出。
            Row(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(verticalScroll)
                    .padding(bottom = LocalDockClearance.current),
            ) {
                // 左侧时间列：节次号 / 开始 / 结束 三行竖排，整格垂直居中
                // （40dp 内字号收到 9sp~11sp 且 maxLines = 1，保证 08:00 / 21:25 不折行）
                Column {
                    axis.forEach { period ->
                        Box(
                            modifier = Modifier
                                .width(unitColWidth)
                                .height(ROW_HEIGHT),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    period.indexNo.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Text(
                                    period.startText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    lineHeight = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Text(
                                    period.endText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    lineHeight = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                // 课程层：总高固定 = 行数 × ROW_HEIGHT（不 wrapContent），课程块绝对定位
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(horizontalScroll),
                ) {
                    Box(
                        Modifier
                            .width(gridWidth)
                            .height(gridHeight),
                    ) {
                        // 行分隔线 + 空白格点击热区：与原来 91 个 `Box(...clickable)` 完全等价，
                        // 但只用一个 Canvas + 一个 pointerInput —— 去掉 91 个可点击节点（每格都要
                        // 一个 semantics + indication + 手势识别器），滚动时不再有 91 份重组开销。
                        // 层级仍在 CourseBlock **下层**：点到课程块时由 CourseBlock 消费，
                        // 点到空处才落到这个 Canvas。
                        Canvas(
                            Modifier
                                .fillMaxSize()
                                .pointerInput(dayColWidth, rowCount) {
                                    detectTapGestures { offset ->
                                        val onClick = currentOnEmptySlotClick ?: return@detectTapGestures
                                        val hit = resolveEmptySlotTap(
                                            tapX = offset.x,
                                            tapY = offset.y,
                                            dayColWidthPx = dayColWidth.toPx(),
                                            rowHeightPx = ROW_HEIGHT.toPx(),
                                            rowCount = currentAxis.size,
                                        ) ?: return@detectTapGestures
                                        val period = currentAxis.getOrNull(hit.second) ?: return@detectTapGestures
                                        onClick(hit.first, period.indexNo)
                                    }
                                },
                        ) {
                            val stroke = 0.5.dp.toPx()
                            for (i in 0..rowCount) {
                                val y = ROW_HEIGHT.toPx() * i
                                drawLine(lineColor, Offset(0f, y), Offset(size.width, y), stroke)
                            }
                            for (d in 0..7) {
                                val x = dayColWidth.toPx() * d
                                drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), stroke)
                            }
                        }

                        // 非本周课程（可选开启）：极轻无边框淡灰显示，不喧宾夺主
                        ghostPlacements.forEach { placement ->
                            val ordered = placement.ordered
                            CourseBlock(
                                sessions = ordered,
                                span = placement.span,
                                hasNote = false,
                                onClick = { onCourseClick(ordered) },
                                modifier = Modifier
                                    .offset(
                                        x = dayColWidth * (placement.day - 1),
                                        y = ROW_HEIGHT * placement.row,
                                    )
                                    .size(
                                        width = dayColWidth,
                                        height = ROW_HEIGHT * placement.span,
                                    )
                                    .padding(1.dp)
                                    .alpha(0.36f),
                            )
                        }

                        // 本周课程块：保持原有无边框现代玻璃卡设计；已上完的课程自动暗淡
                        placements.forEach { placement ->
                            val ordered = placement.ordered
                            val hasNote = ordered.any {
                                !notes[CourseNoteStore.keyOf(it)].isNullOrBlank()
                            }
                            val endPeriod = axis.getOrNull(placement.row + placement.span - 1)
                            val sessionEndMin: Int = ordered.mapNotNull { session ->
                                session.endTime?.let { com.huelpocket.app.data.prefs.parseExamClock(it) }
                                    ?.let { t -> t.hour * 60 + t.minute }
                            }.maxOrNull()
                                ?: endPeriod?.endTime
                                ?: (23 * 60 + 59)
                            val isPast = isCourseSessionPast(
                                sessionWeek = currentWeek,
                                sessionWeekday = placement.day,
                                sessionEndMin = sessionEndMin,
                                realWeek = realWeek,
                                todayWeekday = todayWeekday,
                                nowMin = nowMin,
                                weekPhase = weekPhase,
                            )
                            CourseBlock(
                                sessions = ordered,
                                span = placement.span,
                                hasNote = hasNote,
                                onClick = { onCourseClick(ordered) },
                                modifier = Modifier
                                    .offset(
                                        x = dayColWidth * (placement.day - 1),
                                        y = ROW_HEIGHT * placement.row,
                                    )
                                    .size(
                                        width = dayColWidth,
                                        height = ROW_HEIGHT * placement.span,
                                    )
                                    .padding(1.dp)
                                    .then(if (isPast) Modifier.alpha(0.42f) else Modifier),
                            )
                        }

                        // 本周考试块：无边框浅暖底 + 左侧 3dp 细竖条，已考完的考试同样自动暗淡
                        examPlacements.forEach { (exam, day, rowAndSpan) ->
                            val (row, span) = rowAndSpan
                            val isPast = isExamPast(exam, today, nowMin)
                            ExamGridBlock(
                                exam = exam,
                                onClick = { onExamClick(exam) },
                                modifier = Modifier
                                    .offset(
                                        x = dayColWidth * (day - 1),
                                        y = ROW_HEIGHT * row,
                                    )
                                    .size(
                                        width = dayColWidth,
                                        height = ROW_HEIGHT * span,
                                    )
                                    .padding(1.dp)
                                    .then(if (isPast) Modifier.alpha(0.45f) else Modifier),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 课程块：灰色玻璃卡；按所占节次 [span] 合理分配课程名与教室行数，避免教室过早截断或被挤出格子。
 * 点击打开 [CourseDetailSheet] 查看完整教室与编辑备注，有备注时右上角显示轻量角标。
 */
@Composable
private fun CourseBlock(
    sessions: List<Session>,
    span: Int,
    hasNote: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val singleSession = sessions.size == 1
    val isAdjusted = sessions.any { it.isAdjusted }
    val isCustom = sessions.any { it.source == ScheduleRepository.SOURCE_CUSTOM }
    val cornerTag = when {
        isAdjusted -> "调"
        isCustom -> "自"
        else -> null
    }
    val topEndReserve = (if (hasNote) 12.dp else 0.dp) + (if (cornerTag != null) 14.dp else 0.dp)
    val nameMaxLines = when {
        !singleSession -> 1
        span >= 3 -> 3
        else -> 2
    }
    val roomMaxLines = when {
        !singleSession -> if (span >= 2) 2 else 1
        span >= 2 -> 3
        else -> 2
    }

    GlassSurface(
        modifier = modifier
            .clip(GlassTheme.shapes.compact)
            .clickable(onClick = onClick),
        shape = GlassTheme.shapes.compact,
        level = GlassLevel.Regular,
        shadow = false,
        contentColor = GlassTheme.colors.textPrimary,
        contentAlignment = Alignment.TopStart,
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                sessions.forEachIndexed { index, session ->
                    Text(
                        text = session.courseName,
                        style = MaterialTheme.typography.labelSmall,
                        color = GlassTheme.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                        lineHeight = 13.5.sp,
                        maxLines = nameMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (topEndReserve > 0.dp && index == 0) {
                            Modifier.padding(end = topEndReserve)
                        } else {
                            Modifier
                        },
                    )
                    val roomDisplay = session.roomText?.trim()?.takeIf { it.isNotEmpty() }
                        ?: session.campusText?.trim()?.takeIf { it.isNotEmpty() }
                    if (roomDisplay != null) {
                        Text(
                            text = roomDisplay,
                            style = MaterialTheme.typography.labelSmall,
                            color = GlassTheme.colors.textSecondary,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            maxLines = roomMaxLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!session.teacherName.isNullOrBlank()) {
                        Text(
                            text = session.teacherName,
                            style = MaterialTheme.typography.labelSmall,
                            color = GlassTheme.colors.textTertiary,
                            fontSize = 9.5.sp,
                            lineHeight = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (hasNote || cornerTag != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (cornerTag != null) {
                        val badgeColor = if (isAdjusted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        }
                        Text(
                            text = cornerTag,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 8.sp,
                            lineHeight = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            modifier = Modifier
                                .background(
                                    badgeColor.copy(alpha = 0.14f),
                                    RoundedCornerShape(3.dp),
                                )
                                .padding(horizontal = 2.dp),
                        )
                    }
                    if (hasNote) {
                        Icon(
                            imageVector = Icons.Filled.EditNote,
                            contentDescription = "已有备注",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 周课表网格里的考试块：延续无边框现代风格，用克制的左侧 3dp 强调细竖条 + 柔和底色
 * 在课程块中一眼辨识，点击直达考试日程面板。
 */
@Composable
private fun ExamGridBlock(
    exam: ExamItem,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val accent = MaterialTheme.colorScheme.error
    val container = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
    val content = MaterialTheme.colorScheme.onErrorContainer

    Box(
        modifier = modifier
            .clip(GlassTheme.shapes.compact)
            .background(container)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .padding(vertical = 5.dp)
                .width(3.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(accent),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "考试",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    maxLines = 1,
                )
                Text(
                    text = exam.courseName,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = content,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val sub = exam.locationSummary().ifBlank { exam.startTime }
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 8.5.sp,
                    lineHeight = 10.sp,
                    color = content.copy(alpha = 0.82f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 判定周课表某一天列是否已完全过去（纯函数，可单测）。 */
internal fun isWeekdayPast(
    week: Int,
    weekday: Int,
    realWeek: Int?,
    todayWeekday: Int,
    weekPhase: HuelSemester.Phase?,
): Boolean {
    if (weekPhase == HuelSemester.Phase.BEFORE_START) return false
    if (weekPhase == HuelSemester.Phase.VACATION) return true
    val rw = realWeek ?: return false
    return when {
        week < rw -> true
        week > rw -> false
        else -> weekday < todayWeekday
    }
}

/**
 * 判定周课表里的一节课是否已经上完（纯函数，可单测）：
 * - 开学前学期永远为 false；假期中学期已全部结束为 true；
 * - 过去周次 / 本周已过去星期 / 今天已过下课时间的课均为 true（暗淡展示）。
 */
internal fun isCourseSessionPast(
    sessionWeek: Int,
    sessionWeekday: Int,
    sessionEndMin: Int,
    realWeek: Int?,
    todayWeekday: Int,
    nowMin: Int,
    weekPhase: HuelSemester.Phase?,
): Boolean {
    if (weekPhase == HuelSemester.Phase.BEFORE_START) return false
    if (weekPhase == HuelSemester.Phase.VACATION) return true
    val rw = realWeek ?: return false
    return when {
        sessionWeek < rw -> true
        sessionWeek > rw -> false
        sessionWeekday < todayWeekday -> true
        sessionWeekday > todayWeekday -> false
        else -> sessionEndMin <= nowMin
    }
}

/** 判定一场考试是否已结束（纯函数，可单测）。 */
internal fun isExamPast(
    exam: ExamItem,
    today: LocalDate,
    nowMin: Int,
): Boolean {
    val date = exam.parsedDate() ?: return false
    return when {
        date.isBefore(today) -> true
        date.isAfter(today) -> false
        else -> {
            val end = exam.parsedEndTime() ?: exam.parsedStartTime()?.plusHours(2) ?: return false
            (end.hour * 60 + end.minute) <= nowMin
        }
    }
}
