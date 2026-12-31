package com.huelpocket.app.ui.schedule

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.core.HuelSemester
import com.huelpocket.app.core.WeekMath
import com.huelpocket.app.core.WeekSettings
import com.huelpocket.app.core.WeekSource
import com.huelpocket.app.data.repo.TodayTimetable
import com.huelpocket.app.domain.Period
import com.huelpocket.app.domain.SemesterCatalog
import com.huelpocket.app.reminder.ClassReminderScheduler
import com.huelpocket.app.reminder.ExamReminderScheduler
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.widget.Widgets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// `@Immutable`：所有字段都是 val 且为不可变/稳定类型（Int/String?/LocalDate?/枚举/List<Period>）。
// 不加时 Compose 编译器会把 List 字段当不稳定，`WeekSettingsUi` 被标为 unstable，
// 导致 DisplaySettingsScreen 一收到新状态就整屏重组。
@Immutable
data class WeekSettingsUi(
    val semesterId: Int? = null,
    val weekStart: LocalDate? = null,
    val totalWeeks: Int = HuelSemester.DEFAULT_TOTAL_WEEKS,
    val status: HuelSemester.Status? = null,
    val periods: List<Period> = emptyList(),
    /** 「按当前周次校准」弹窗初始周次（null = 弹窗关闭） */
    val calibrateWeekDialogInitial: Int? = null,
)

class DisplaySettingsViewModel : ViewModel() {

    private val repo = AppGraph.scheduleRepository
    private val prefs = AppGraph.uiPrefsStore
    private val periodSettings = AppGraph.periodSettingsStore

    private val _state = MutableStateFlow(WeekSettingsUi())
    val state: StateFlow<WeekSettingsUi> = _state.asStateFlow()

    init {
        viewModelScope.launch { refreshWeek() }
        viewModelScope.launch {
            periodSettings.periodsFlow.collect { periods ->
                _state.update { it.copy(periods = periods) }
            }
        }
    }

    private suspend fun refreshWeek() {
        val semester = runCatching { repo.currentSemester() }.getOrNull()
        if (semester == null) {
            _state.update { it.copy(semesterId = null, weekStart = null, status = null) }
            return
        }
        val termKey = SemesterCatalog.parseTermKey(semester.code, semester.schoolYear, semester.nameZh)
        val settings = TodayTimetable.ensureWeekSettings(
            prefs = prefs,
            semesterId = semester.id,
            calendarStart = semester.startDate,
            termKey = termKey,
        )
        val status = TodayTimetable.weekStatus(
            repo = repo,
            prefs = prefs,
            date = LocalDate.now(),
            semesterOverride = semester,
            examStore = AppGraph.examScheduleStore,
        )
        _state.update {
            it.copy(
                semesterId = semester.id,
                weekStart = settings.weekOneStart,
                totalWeeks = settings.totalWeeks ?: HuelSemester.DEFAULT_TOTAL_WEEKS,
                status = status,
            )
        }
    }

    fun setWeekStart(date: LocalDate) {
        val semesterId = _state.value.semesterId ?: return
        viewModelScope.launch {
            val weekStart = WeekMath.startOfWeek(date, com.huelpocket.app.core.WeekStartDay.MONDAY)
            prefs.saveWeekSettings(
                semesterId,
                WeekSettings(
                    weekOneStart = weekStart,
                    startDay = com.huelpocket.app.core.WeekStartDay.MONDAY,
                    totalWeeks = _state.value.totalWeeks,
                    confirmed = true,
                    source = WeekSource.USER,
                ),
            )
            refreshWeek()
            refreshWidgets()
        }
    }

    fun updatePeriod(period: Period) {
        viewModelScope.launch {
            periodSettings.editPeriods { current ->
                current.filter { it.indexNo != period.indexNo } + period
            }
            refreshWidgets()
        }
    }

    fun addPeriod() {
        viewModelScope.launch {
            periodSettings.editPeriods { current ->
                val sorted = current.sortedBy { it.indexNo }
                val last = sorted.lastOrNull()
                val nextIndex = (last?.indexNo ?: 0) + 1
                // 默认顺延上一节结束时间 +10 分钟（一节 45 分钟），避免晚课新增第 14 节落到 08:00 造成时间倒挂
                val defaultStart = if (last != null) {
                    (last.endTime + 10).coerceAtMost(23 * 60 + 10)
                } else {
                    8 * 60
                }
                val defaultEnd = (defaultStart + 45).coerceAtMost(23 * 60 + 59)
                sorted + Period(
                    indexNo = nextIndex,
                    nameZh = "第${nextIndex}节",
                    startTime = defaultStart,
                    endTime = defaultEnd,
                    dayPart = if (nextIndex <= 5) "上午" else if (nextIndex <= 10) "下午" else "晚上",
                    segmentIndex = if (nextIndex <= 5) 1 else if (nextIndex <= 10) 2 else 3,
                )
            }
            refreshWidgets()
        }
    }

    fun deletePeriod(period: Period) {
        viewModelScope.launch {
            periodSettings.editPeriods { current ->
                // 至少保留 1 节，避免删空全部节次导致整张课表网格消失
                if (current.size <= 1) current else current.filter { it.indexNo != period.indexNo }
            }
            refreshWidgets()
        }
    }

    fun restoreDefaultPeriods() {
        viewModelScope.launch {
            periodSettings.restoreDefault()
            refreshWidgets()
        }
    }

    /** 打开「按当前周次校准」弹窗：选定本周是第几周，直接反推第 1 周周一 */
    fun openWeekCalibrate() {
        val current = _state.value
        if (current.semesterId == null) return
        val maxWeek = current.totalWeeks.coerceAtLeast(1)
        val initial = (current.status?.displayWeek ?: 1).coerceIn(1, maxWeek)
        _state.update { it.copy(calibrateWeekDialogInitial = initial) }
    }

    fun dismissAutoCalibrate() {
        _state.update { it.copy(calibrateWeekDialogInitial = null) }
    }

    private suspend fun refreshWidgets() {
        AppGraph.appContextOrNull()?.let { context ->
            runCatching { Widgets.refreshAll(context) }
            // 上课提醒的时刻完全由「节次时间 + 开学日期」决定：
            // 改其中任何一个都必须重排闹钟，否则提醒会按旧作息响（学生最容易觉得“提醒坏了”）
            runCatching { ClassReminderScheduler.reschedule(context) }
            runCatching { ExamReminderScheduler.reschedule(context) }
        }
    }
}

/**
 * 课表设置页。
 *
 * 节次时间（手风琴式紧凑列表）与教学周起点共用同一数据入口；
 * 保存后课表 / 今天 / 小组件同步。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisplaySettingsScreen(
    onBack: () -> Unit,
    onOpenOverview: (Int) -> Unit,
    vm: DisplaySettingsViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // 提醒设置与课表设置同一页，直接订阅偏好流（与 CampusScreen 共用同一份 UiPrefs 口径）
    val uiPrefs by AppGraph.uiPrefsStore.flow
        .collectAsStateWithLifecycle(initialValue = com.huelpocket.app.data.prefs.UiPrefs())
    var showDatePicker by remember { mutableStateOf(false) }
    // 手风琴：同时只允许一行展开（存节次号；null = 全部收起）
    var expandedPeriod by remember { mutableStateOf<Int?>(null) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    // 体检 #3：节次时间弹窗状态必须 remember 在组合内。原实现是文件顶层
    // mutableStateOf（进程级单例）：返回本页再进会自动弹出上次弹窗、持旧快照、多实例共享。
    var editingPeriod by remember { mutableStateOf<Period?>(null) }
    var editingStart by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("课表设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(UiTokens.Spacing.Lg)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            Spacer(Modifier.height(UiTokens.Spacing.Xs))

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(UiTokens.Spacing.Lg)) {
                    Text("教学周", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(UiTokens.Spacing.Xs))
                    Text(
                        "今天是 ${state.status?.label ?: "未设置开学日期"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(UiTokens.Spacing.Sm))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                            .clickable { showDatePicker = true }
                            .padding(vertical = UiTokens.Spacing.Md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "本学期第一周周一",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                if (state.status?.needsConfirmation == true) {
                                    "使用默认日期，点击确认或修改"
                                } else {
                                    "点击修改"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(state.weekStart?.toString() ?: "未设置")
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.semesterId != null) {
                            TextButton(onClick = { state.semesterId?.let(onOpenOverview) }) {
                                Text("课程总览")
                            }
                        }
                        TextButton(onClick = vm::openWeekCalibrate) { Text("按当前周次校准") }
                    }
                }
            }

            // ── 上课提醒：开关 + 提前分钟数（与「课表设置」同一份核心内容）──
            ClassReminderCard(uiPrefs = uiPrefs)

            // ── 节次时间：手风琴式紧凑列表 ─────────────────────────────────
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .padding(vertical = UiTokens.Spacing.Sm)
                        .animateContentSize(),
                ) {
                    Text(
                        "节次时间",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Sm),
                    )

                    val sorted = state.periods.sortedBy { it.indexNo }
                    val canDeletePeriod = sorted.size > 1
                    sorted.forEach { period ->
                        val expanded = expandedPeriod == period.indexNo
                        PeriodAccordionRow(
                            period = period,
                            expanded = expanded,
                            canDelete = canDeletePeriod,
                            onClick = {
                                expandedPeriod = if (expanded) null else period.indexNo
                            },
                            onStartEdit = {
                                editingPeriod = period
                                editingStart = true
                            },
                            onEndEdit = {
                                editingPeriod = period
                                editingStart = false
                            },
                            onDelete = {
                                vm.deletePeriod(period)
                                if (expandedPeriod == period.indexNo) expandedPeriod = null
                            },
                        )
                    }

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = vm::addPeriod) { Text("新增节次") }
                        TextButton(onClick = { showRestoreConfirm = true }) {
                            Text("恢复默认（财大作息）")
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showDatePicker) {
        val initial = state.weekStart
            ?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            vm.setWeekStart(picked)
                        }
                        showDatePicker = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = pickerState, title = null)
        }
    }

    state.calibrateWeekDialogInitial?.let { initialWeek ->
        val maxWeek = state.totalWeeks.coerceAtLeast(1)
        var pickedWeek by remember(initialWeek) { mutableIntStateOf(initialWeek.coerceIn(1, maxWeek)) }
        val thisMonday = remember { WeekMath.startOfWeek(LocalDate.now(), com.huelpocket.app.core.WeekStartDay.MONDAY) }
        val candidate = thisMonday.minusWeeks((pickedWeek - 1).toLong())
        AlertDialog(
            onDismissRequest = { vm.dismissAutoCalibrate() },
            title = { Text("按当前周次校准") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("选择本周实际是第几周，将自动反推本学期第一周周一：")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            enabled = pickedWeek > 1,
                            onClick = { pickedWeek = (pickedWeek - 1).coerceAtLeast(1) },
                        ) { Text("−1 周") }
                        Text("第 $pickedWeek 周", style = MaterialTheme.typography.titleMedium)
                        TextButton(
                            enabled = pickedWeek < maxWeek,
                            onClick = { pickedWeek = (pickedWeek + 1).coerceAtMost(maxWeek) },
                        ) { Text("+1 周") }
                    }
                    Text(
                        "推算第一周周一：$candidate",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setWeekStart(candidate)
                    vm.dismissAutoCalibrate()
                }) { Text("确认") }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissAutoCalibrate() }) { Text("取消") }
            },
        )
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text("恢复默认作息") },
            text = { Text("将重置全部节次为财大默认作息（13 节），自定义时间会丢失。确定继续？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.restoreDefaultPeriods()
                        expandedPeriod = null
                        showRestoreConfirm = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) { Text("取消") }
            },
        )
    }

    // 节次时间选择器（由手风琴行触发）
    editingPeriod?.let { period ->
        val hour = if (editingStart) period.startTime / 60 else period.endTime / 60
        val minute = if (editingStart) period.startTime % 60 else period.endTime % 60
        val pickerState = rememberTimePickerState(
            initialHour = hour,
            initialMinute = minute,
            is24Hour = true,
        )
        // 体检 #3 次级：校验失败（开始 ≥ 结束）不再无条件关窗，就地提示
        var invalidRange by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { editingPeriod = null },
            title = { Text("修改${period.nameZh}${if (editingStart) "开始" else "结束"}时间") },
            text = {
                Column {
                    TimePicker(state = pickerState)
                    if (invalidRange) {
                        Text(
                            "开始时间必须早于结束时间",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val minuteOfDay = pickerState.hour * 60 + pickerState.minute
                        val updated = if (editingStart) {
                            period.copy(startTime = minuteOfDay)
                        } else {
                            period.copy(endTime = minuteOfDay)
                        }
                        if (updated.startTime < updated.endTime) {
                            vm.updatePeriod(updated)
                            editingPeriod = null
                        } else {
                            invalidRange = true
                        }
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingPeriod = null }) { Text("取消") }
            },
        )
    }
}

/**
 * 节次手风琴行：
 * 收起 = 单行（节次号加粗 + 时间段右对齐），整行可点；
 * 展开 = 仅该行向下展开编辑入口 + 删除，再点收起。
 * 高度动画用 animateContentSize（外层 Column 已挂）。
 */
@Composable
private fun PeriodAccordionRow(
    period: Period,
    expanded: Boolean,
    canDelete: Boolean,
    onClick: () -> Unit,
    onStartEdit: () -> Unit,
    onEndEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val rowColor = if (expanded) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = UiTokens.Spacing.Md, vertical = 2.dp)
            .animateContentSize()
            .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(rowColor, RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                period.nameZh,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${period.startText} - ${period.endText}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(UiTokens.Size.IconSm),
            )
        }

        if (expanded) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Xs),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onStartEdit) {
                    Text("开始 ${period.startText}")
                }
                TextButton(onClick = onEndEdit) {
                    Text("结束 ${period.endText}")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDelete, enabled = canDelete) { Text("删除") }
                TextButton(onClick = onClick) { Text("完成") }
            }
        }
    }
}
