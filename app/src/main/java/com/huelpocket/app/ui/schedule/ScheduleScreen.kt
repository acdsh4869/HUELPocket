package com.huelpocket.app.ui.schedule

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.content.FileProvider
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.CourseNoteStore
import com.huelpocket.app.data.prefs.ScheduleOverride
import com.huelpocket.app.data.prefs.ScheduleOverrideScope
import com.huelpocket.app.data.repo.ScheduleRepository
import com.huelpocket.app.domain.Plan
import com.huelpocket.app.domain.PlanKind
import com.huelpocket.app.domain.Session
import com.huelpocket.app.domain.WeekMode
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.glassui.GlassLevel
import com.huelpocket.glassui.GlassSurface
import com.huelpocket.glassui.GlassTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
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

/** 「+ 加课」/ 空白格点击时携带的预填信息 */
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
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(
    onOpenLogin: () -> Unit,
    onOpenOverview: (Int) -> Unit,
    onOpenDisplaySettings: () -> Unit,
    embedded: Boolean = false,
    vm: ScheduleViewModel = viewModel(),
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
    val canExport = semester != null && sessions.isNotEmpty() && !state.loading
    val maxUnit = periods.maxOfOrNull { it.indexNo } ?: 13
    val availableWeeks = semester?.weekIndices?.takeIf { it.isNotEmpty() } ?: (1..20).toList()

    // 学期切换 / 保存后重读自定义课程：编辑弹窗要拿到完整周次
    LaunchedEffect(semester?.id, sessions) {
        val target = semester ?: return@LaunchedEffect
        customPlans = runCatching { vm.customPlans(target.id) }.getOrDefault(emptyList())
    }

    /** 空白格 / 「+ 加课」：直接带出该格的星期、起始节与当前周 */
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
        if (targetSemester == null || sessions.isEmpty()) {
            exportHint = "当前学期暂无课表可导出"
            return
        }
        exportHint = null
        exportScope.launch {
            // 体检 #4：URI 构造与 startActivity 也可能炸（IllegalArgumentException/
            // ActivityNotFoundException），必须和 write() 在同一个 runCatching 里，
            // 否则 onFailure 的文案永远不会出现、异常直接冒到父 Job 闪退。
            runCatching {
                val result = CourseIcsExporter.write(
                    context = context,
                    semester = targetSemester,
                    sessions = sessions,
                    periods = periods,
                    weekOneStart = state.weekStatus?.weekOneStart,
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
                exportHint = if (result.skipped > 0) {
                    "已生成课程表文件，跳过 ${result.skipped} 条缺日期或时间"
                } else {
                    "已生成课程表文件"
                }
            }.onFailure {
                exportHint = "导出失败：" + (it.message ?: "未知错误")
            }
        }
    }

    // 体检 #4 次级：exportHint 之前只设不清，提示条会一直挂着；4 秒后自动消失
    LaunchedEffect(exportHint) {
        if (exportHint != null) {
            delay(4_000L)
            exportHint = null
        }
    }

    val content: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit = { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // 嵌入模式（课表 Tab）的紧凑顶栏：学期选择 + 刷新 + 设置
            if (embedded) {
                var semesterMenu by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        TextButton(onClick = { semesterMenu = true }) {
                            Text(
                                semester?.nameZh ?: "选择学期",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        androidx.compose.material3.DropdownMenu(
                            expanded = semesterMenu,
                            onDismissRequest = { semesterMenu = false },
                        ) {
                            state.semesters.forEach { semesterOption ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(semesterOption.nameZh) },
                                    onClick = {
                                        semesterMenu = false
                                        vm.selectSemesterById(semesterOption.id)
                                    },
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { openPlanEditor(1, 1, 2) },
                        enabled = semester != null,
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = "添加课程",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(
                        onClick = ::exportCourseTable,
                        enabled = canExport,
                    ) {
                        Icon(
                            Icons.Filled.Share,
                            contentDescription = "导出课程表",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(
                        onClick = { vm.refresh() },
                        enabled = !state.refreshing,
                    ) {
                        if (state.refreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        } else {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "刷新",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    IconButton(onClick = onOpenDisplaySettings) {
                        Icon(
                            Icons.Filled.Tune,
                            contentDescription = "设置",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // 缓存提示
            state.cacheNotice?.let { notice ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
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
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            // 新学期开学日期待确认
            if (state.weekStatus?.needsConfirmation == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "请确认本学期第一周周一，保证周次准确。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenDisplaySettings) { Text("去设置") }
                }
            }

            if (state.loading && sessions.isEmpty()) {
                // 首次加载
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = LocalDockClearance.current),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else if (!state.loggedIn && sessions.isEmpty()) {
                // 未登录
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
            } else if (sessions.isEmpty() && state.overrides.isEmpty()) {
                // 没有课表数据（且没有任何调课记录可恢复；有调课记录时保留周视图与「调课记录」入口防锁死）
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = LocalDockClearance.current),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("还没有课表数据", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.refresh() }) { Text("刷新") }
                            if (semester != null) {
                                TextButton(onClick = { openPlanEditor(1, 1, 2) }) {
                                    Text("添加课程")
                                }
                            }
                        }
                    }
                }
            } else {
                // 周次切换器：显示浏览中的周；「本周」标注 + 回到本周 + 边界提示
                WeekSwitcher(
                    week = state.currentWeek,
                    realWeek = state.realWeek,
                    totalWeeks = state.totalWeeks,
                    weekPhaseLabel = state.weekStatus?.label,
                    overridesCount = state.overrides.size,
                    onOpenOverrides = { showOverridesSheet = true },
                    onPrev = { vm.selectWeek(state.currentWeek - 1) },
                    onNext = { vm.selectWeek(state.currentWeek + 1) },
                    onBackToCurrent = { vm.backToCurrentWeek() },
                )

                // 课表网格
                ScheduleGrid(
                    sessions = sessions.filter { it.weekIndex == state.currentWeek },
                    periods = periods,
                    currentWeek = state.currentWeek,
                    realWeek = state.realWeek,
                    weekStartDate = state.weekStatus?.weekOneStart
                        ?.let { com.huelpocket.app.core.WeekMath.startOfWeek(it, com.huelpocket.app.core.WeekStartDay.MONDAY) }
                        ?.plusWeeks((state.currentWeek - 1).coerceAtLeast(0).toLong()),
                    notes = courseNotes,
                    onCourseClick = { clicked ->
                        selectedCourses = clicked.map { CourseDetailTarget.fromSession(it, periods) }
                    },
                    onEmptySlotClick = { weekday, unit -> openPlanEditor(weekday, unit) },
                )
            }
        }
    }

    if (embedded) {
        // 宿主 ScheduleTabScreen 已消费 statusBarsPadding，这里不再重复叠加顶部状态栏留白
        Box(Modifier.fillMaxSize()) {
            content(androidx.compose.foundation.layout.PaddingValues(0.dp))
        }
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("课表", style = MaterialTheme.typography.titleLarge)
                            semester?.let {
                                Text(
                                    it.nameZh,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            state.weekStatus?.let {
                                Text(
                                    it.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    },
                    actions = {
                        // 加课（临时单次 / 长期多周都从这里进）
                        IconButton(
                            onClick = { openPlanEditor(1, 1, 2) },
                            enabled = semester != null,
                        ) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = "添加课程",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        // 导出
                        IconButton(onClick = ::exportCourseTable, enabled = canExport) {
                            Icon(
                                Icons.Filled.Share,
                                contentDescription = "导出课程表",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        // 刷新
                        IconButton(onClick = { vm.refresh() }, enabled = !state.refreshing) {
                            if (state.refreshing) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            } else {
                                Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "刷新",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                            }
                        }
                        // 设置
                        IconButton(onClick = onOpenDisplaySettings) {
                            Icon(Icons.Filled.Tune, contentDescription = "设置")
                        }
                    },
                )
            },
        ) { padding ->
            content(padding)
        }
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
            onRestore = { session ->
                adjustRequest = null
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
 * 周次切换：左右箭头 + 浏览周显示。
 *
 * - 显示的是**当前浏览的周**（不再固定显示今天所在周，修复「卡死在第 8 周」）；
 * - 浏览周 == 今天所在周时标注「本周」；
 * - 范围钳制在 1..totalWeeks，越界给一次性提示；
 * - 浏览其他周时出现「回到本周」。
 */
@Composable
private fun WeekSwitcher(
    week: Int,
    realWeek: Int?,
    totalWeeks: Int,
    weekPhaseLabel: String?,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBackToCurrent: () -> Unit,
    /** 本学期手动调课记录条数；0 = 不显示入口 */
    overridesCount: Int = 0,
    onOpenOverrides: (() -> Unit)? = null,
) {
    var hint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hint) {
        if (hint != null) {
            kotlinx.coroutines.delay(2000)
            hint = null
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            IconButton(onClick = {
                if (week <= 1) hint = "已经是第一周" else onPrev()
            }) {
                Icon(
                    Icons.Filled.ChevronLeft,
                    contentDescription = "上一周",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp),
            ) {
                Text(
                    text = "第 $week 周",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (realWeek != null && week == realWeek) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "本周",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                RoundedCornerShape(6.dp),
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            IconButton(onClick = {
                if (week >= totalWeeks) {
                    hint = "已到本学期最后一周（共 $totalWeeks 周，假期中请到设置页更新开学日期）"
                } else {
                    onNext()
                }
            }) {
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = "下一周",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            // 非「本周」或假期等状态时，给一行小字说明今天真实处于哪一周
            if (realWeek != null && week != realWeek) {
                TextButton(onClick = onBackToCurrent) { Text("回到本周（第 $realWeek 周）") }
            } else if (weekPhaseLabel != null && weekPhaseLabel != "第 $week 周") {
                Text(
                    text = weekPhaseLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 调课记录入口：停课后卡片会从网格消失，这里是唯一能找回并恢复原样的地方
            if (overridesCount > 0 && onOpenOverrides != null) {
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onOpenOverrides) {
                    Text(
                        text = "调课记录（$overridesCount）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        hint?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    periods: List<com.huelpocket.app.domain.Period>,
    currentWeek: Int,
    realWeek: Int?,
    weekStartDate: LocalDate?,
    notes: Map<String, String>,
    onCourseClick: (List<Session>) -> Unit,
    /** 点空白格：参数为 (星期 1..7, 节次)。null = 不开启热区（旧调用方） */
    onEmptySlotClick: ((Int, Int) -> Unit)? = null,
) {
    val horizontalScroll = rememberScrollState()
    val verticalScroll = rememberScrollState()
    // 行轴唯一来源：DataStore 节次表（默认 13 行），并按当周课程**动态补齐**：
    // 作息表被删减 / 教务给了 11-12、13-14+ 这类晚课时，绝不被作息上限截断。
    val axis = remember(periods, sessions) { buildAxis(periods, sessions) }
    val rowCount = axis.size.coerceAtLeast(1)
    val gridHeight = ROW_HEIGHT * rowCount
    val today = LocalDate.now()
    val todayIndex = today.dayOfWeek.value - 1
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
                        val isToday = index == todayIndex && currentWeek == realWeek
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
                                    color = if (isToday) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                )
                                Text(
                                    date?.let { DATE_FMT.format(it) } ?: "—",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = if (dayColWidth < 50.dp) 9.sp else 10.sp,
                                    color = if (isToday) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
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
                        // 行分隔线：与时间列同一条水平线（同一 ROW_HEIGHT 推导）
                        Canvas(Modifier.fillMaxSize()) {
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

                        // 空白格点击热区（放在课程块**下层**）：点哪格就在哪格加课，
                        // 自动预填该格的星期与起始节次 + 当前周（临时单次）。
                        if (onEmptySlotClick != null) {
                            for (day in 1..7) {
                                axis.forEachIndexed { row, period ->
                                    Box(
                                        Modifier
                                            .offset(
                                                x = dayColWidth * (day - 1),
                                                y = ROW_HEIGHT * row,
                                            )
                                            .size(width = dayColWidth, height = ROW_HEIGHT)
                                            .clickable { onEmptySlotClick(day, period.indexNo) },
                                    )
                                }
                            }
                        }

                        // 课程块：只认节次，从起始节次行的行边界起占 (Y-X+1) 行
                        for (day in 1..7) {
                            sessions.filter { it.weekday == day }
                                .groupBy { rowForUnit(it.startUnit) }
                                .forEach { (row, group) ->
                                    val endRow = rowForUnit(group.maxOf { it.endUnit })
                                    val span = (endRow - row + 1).coerceAtLeast(1)
                                    val ordered = group.sortedBy { it.startUnit }
                                    val hasNote = ordered.any {
                                        !notes[CourseNoteStore.keyOf(it)].isNullOrBlank()
                                    }
                                    CourseBlock(
                                        sessions = ordered,
                                        span = span,
                                        hasNote = hasNote,
                                        onClick = { onCourseClick(ordered) },
                                        modifier = Modifier
                                            .offset(
                                                x = dayColWidth * (day - 1),
                                                y = ROW_HEIGHT * row,
                                            )
                                            .size(
                                                width = dayColWidth,
                                                height = ROW_HEIGHT * span,
                                            )
                                            .padding(1.dp),
                                    )
                                }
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
