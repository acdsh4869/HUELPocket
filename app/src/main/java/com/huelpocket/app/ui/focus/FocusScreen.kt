package com.huelpocket.app.ui.focus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.SingleWheelPickerSheet
import com.huelpocket.app.ui.components.WheelValueTile
import com.huelpocket.app.ui.components.rememberAlarmPermissionGate
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.data.prefs.TimerPreset
import com.huelpocket.app.focus.PROMPT_PRINCIPLES
import com.huelpocket.app.focus.PROMPT_USAGE_TEXT
import com.huelpocket.app.focus.FocusPromptSound
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.PomodoroClock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FocusScreen(
    onOpenStats: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val promptGuard by vm.promptGuard.collectAsStateWithLifecycle()

    var showSettings by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(false) }
    var showNewTag by remember { mutableStateOf(false) }
    var showManageTags by remember { mutableStateOf(false) }
    // 「开始专注」是唯一需要闹钟/通知权限的入口：缺权限就地弹场景化弹窗，
    // 暂停/继续/跳过/结束完全不受影响（它们不需要新闹钟）
    val alarmGate = rememberAlarmPermissionGate()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("专注") },
                actions = {
                    IconButton(onClick = onOpenStats) {
                        Icon(Icons.Filled.Insights, contentDescription = "专注数据")
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Filled.Tune, contentDescription = "计时设置")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                // 悬浮 dock 是覆盖层：垫出尾部余量，「今天」统计卡能完整滚出胶囊
                .padding(bottom = LocalDockClearance.current),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(2.dp))

            TimerDial(ui)

            Controls(
                ui = ui,
                vm = vm,
                onStart = { alarmGate.runWithPermission { vm.start() } },
            )

            TagSection(
                ui = ui,
                onToggle = vm::toggleTag,
                onNew = { showNewTag = true },
                onManage = { showManageTags = true },
            )

            TodayCard(ui, onManual = { showManual = true })

            TodayRecords(ui.todayRecords, onDelete = vm::deleteRecord)

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSettings) {
        TimerSettingsDialog(
            ui = ui,
            guard = promptGuard,
            onDismiss = { showSettings = false },
            onPreset = vm::applyPreset,
            onFollowPomodoro = vm::setPromptFollowPomodoro,
            onRandomPrompts = vm::saveRandomPrompts,
            onNoticeSeen = vm::markRandomPromptsNoticeSeen,
            onSave = { f, s, l, e, ab, af ->
                vm.saveDurations(f, s, l, e)
                vm.setAutoStart(ab, af)
                showSettings = false
            },
        )
    }

    if (showNewTag) {
        NewTagDialog(
            existing = ui.tags.map { it.name } + ui.courseCandidates,
            onDismiss = { showNewTag = false },
            onConfirm = { name ->
                vm.createTag(name)
                showNewTag = false
            },
        )
    }

    if (showManageTags) {
        TagManageDialog(
            tags = ui.tags,
            onRename = vm::renameTag,
            onDelete = vm::archiveTag,
            onDismiss = { showManageTags = false },
        )
    }

    if (showManual) {
        ManualRecordDialog(
            onDismiss = { showManual = false },
            onConfirm = { minutes, daysBack ->
                val now = System.currentTimeMillis()
                val backdated = now - daysBack * 24L * 3600_000L - minutes * 60_000L
                vm.addManualRecord(minutes = minutes, startedAt = backdated, note = "手动补录")
                showManual = false
            },
        )
    }
}

// ── 计时圆盘 ──────────────────────────────────────────────────────────────

@Composable
private fun TimerDial(ui: FocusUiState) {
    val phase = ui.timer.phase
    val total = ui.displayTotalSeconds.coerceAtLeast(1)
    val remaining = if (ui.timer.idle) total else ui.timer.remainingSeconds
    val progress = if (ui.timer.idle) 0f else ui.timer.progress

    val ringColor = when (phase) {
        Phase.FOCUS -> MaterialTheme.colorScheme.primary
        Phase.SHORT_BREAK -> MaterialTheme.colorScheme.tertiary
        Phase.LONG_BREAK -> MaterialTheme.colorScheme.secondary
    }
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(232.dp)) {
            val strokeWidth = 14.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
            if (progress > 0f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = when {
                    ui.timer.idle -> "下一个：${phase.label}"
                    ui.timer.paused -> "${phase.label} · 已暂停"
                    else -> phase.label
                },
                style = MaterialTheme.typography.titleSmall,
                color = ringColor,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = PomodoroClock.format(remaining),
                // 槽位已是 Bold + tnum；不再覆盖 fontWeight，避免多一层字重解析
                style = MaterialTheme.typography.displaySmall,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = ui.tagName.ifBlank { "未分类" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (ui.timer.snapshot.focusRound > 0 && ui.prefs.longBreakEvery > 0) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "长休息前已专注 ${ui.timer.snapshot.focusRound % ui.prefs.longBreakEvery}" +
                        "/${ui.prefs.longBreakEvery} 个",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ── 控制按钮 ──────────────────────────────────────────────────────────────

@Composable
private fun Controls(
    ui: FocusUiState,
    vm: FocusViewModel,
    onStart: () -> Unit,
) {
    val idle = ui.timer.idle
    val label = when {
        idle && ui.timer.phase == Phase.FOCUS -> "开始专注"
        idle -> "开始${ui.timer.phase.label}"
        ui.timer.paused -> "继续"
        else -> "暂停"
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                when {
                    idle -> onStart()
                    ui.timer.paused -> vm.resume()
                    else -> vm.pause()
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Icon(
                if (ui.timer.running) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
            )
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = vm::skip,
                enabled = !idle,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.SkipNext, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("跳过")
            }
            OutlinedButton(
                onClick = { vm.extend(5) },
                enabled = !idle,
                modifier = Modifier.weight(1f),
            ) { Text("+5 分钟") }
            OutlinedButton(
                onClick = vm::stop,
                enabled = !idle,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.Stop, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("结束")
            }
        }
    }
}

// ── 标签 ──────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagSection(
    ui: FocusUiState,
    onToggle: (String) -> Unit,
    onNew: () -> Unit,
    onManage: () -> Unit,
) {
    val tags = ui.tags.map { it.name }
    // 课名候选默认收起：一次性铺 30 个芯片只会让人找不到重点
    var showCourseNames by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "标签",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onManage) { Text("管理") }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tags.forEach { name ->
                FilterChip(
                    selected = ui.tagName == name,
                    onClick = { onToggle(name) },
                    label = { Text(name) },
                )
            }
            // 选中的是课名（不在标签表里）时也画出来，否则看不出自己选了什么
            if (ui.tagName.isNotBlank() && ui.tagName !in tags) {
                FilterChip(
                    selected = true,
                    onClick = { onToggle(ui.tagName) },
                    label = { Text(ui.tagName) },
                )
            }
            FilterChip(
                selected = false,
                onClick = onNew,
                label = { Text("＋ 新建") },
                leadingIcon = {
                    Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(16.dp))
                },
            )
            if (ui.courseCandidates.isNotEmpty()) {
                FilterChip(
                    selected = showCourseNames,
                    onClick = { showCourseNames = !showCourseNames },
                    label = { Text(if (showCourseNames) "收起课名" else "从课表选") },
                )
            }
        }
        if (showCourseNames) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ui.courseCandidates.forEach { name ->
                    FilterChip(
                        selected = ui.tagName == name,
                        onClick = { onToggle(name) },
                        label = { Text(name) },
                    )
                }
            }
        }
        if (ui.tagName.isNotBlank()) {
            Text(
                text = "本次记录会记到「${ui.tagName}」",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = "不选就记到「${FocusStats.DEFAULT_SUBJECT}」",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 标签管理：改名 / 删除。删除是归档 —— 历史记录里的标签名照旧显示 */
@Composable
private fun TagManageDialog(
    tags: List<FocusTagEntity>,
    onRename: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var editingId by remember { mutableStateOf<Long?>(null) }
    var editingText by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<FocusTagEntity?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理标签") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (tags.isEmpty()) {
                    Text("还没有标签，先新建一个。", style = MaterialTheme.typography.bodyMedium)
                }
                tags.forEach { tag ->
                    if (editingId == tag.id) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedTextField(
                                value = editingText,
                                onValueChange = { editingText = it.take(16) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    onRename(tag.id, editingText)
                                    editingId = null
                                },
                                enabled = editingText.trim().isNotEmpty(),
                            ) { Text("保存") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = tag.name,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                editingId = tag.id
                                editingText = tag.name
                            }) { Text("改名") }
                            TextButton(onClick = { pendingDelete = tag }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )

    pendingDelete?.let { tag ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除标签「${tag.name}」？") },
            text = {
                Text(
                    text = "不影响已有专注记录。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(tag.id)
                    pendingDelete = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }
}

// ── 今日统计 ──────────────────────────────────────────────────────────────

@Composable
private fun TodayCard(ui: FocusUiState, onManual: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("今天", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onManual) {
                    Icon(Icons.Filled.EditNote, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("补录")
                }
            }
            Row(Modifier.fillMaxWidth()) {
                StatCell("专注时长", FocusStats.humanDuration(ui.summary.today.seconds), Modifier.weight(1f))
                StatCell("番茄", "${ui.summary.today.sessions} 个", Modifier.weight(1f))
                StatCell("本周", FocusStats.humanDuration(ui.summary.week.seconds), Modifier.weight(1f))
            }
            Text(
                text = "本月 ${FocusStats.humanDuration(ui.summary.month.seconds)} · " +
                    "本月番茄 ${ui.summary.month.sessions} 个",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "统计按凌晨 4 点划分一天：学到凌晨 1 点算前一天晚上。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.titleMedium)
    }
}

// ── 今天的记录 ────────────────────────────────────────────────────────────

@Composable
private fun TodayRecords(records: List<FocusRecord>, onDelete: (Long) -> Unit) {
    val focusRecords = records.filter { it.phase == Phase.FOCUS }
    if (focusRecords.isEmpty()) {
        Text(
            text = "今天还没有专注记录。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val zone = remember { ZoneId.systemDefault() }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "今天的记录",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        focusRecords.sortedByDescending { it.startedAt }.forEach { r ->
            // 稳定 key：删除/新增记录时只动受影响的行。
            // 父级是同向 verticalScroll，这里不能直接嵌 LazyColumn（会因无界高度崩），
            // 整屏 lazy 化留待阶段二评估。
            key(r.id) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = Instant.ofEpochMilli(r.startedAt).atZone(zone).format(fmt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(48.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = r.tagName.ifBlank { FocusStats.UNTAGGED },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = FocusStats.humanDuration(r.actualSeconds) +
                                if (r.completed) "" else " · 中断",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onDelete(r.id) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "删除这条记录",
                            Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

// ── 弹窗 ──────────────────────────────────────────────────────────────────

private enum class TimerWheelField { FOCUS, SHORT, LONG, EVERY }

@Composable
private fun TimerSettingsDialog(
    ui: FocusUiState,
    guard: PromptGuard,
    onDismiss: () -> Unit,
    onPreset: (TimerPreset) -> Unit,
    onFollowPomodoro: (Boolean) -> Unit,
    onRandomPrompts: (RandomPromptConfig) -> Unit,
    onNoticeSeen: () -> Unit,
    onSave: (Int, Int, Int, Int, Boolean, Boolean) -> Unit,
) {
    var focus by remember(ui.prefs.focusMinutes) { mutableIntStateOf(ui.prefs.focusMinutes) }
    var short by remember(ui.prefs.shortBreakMinutes) { mutableIntStateOf(ui.prefs.shortBreakMinutes) }
    var long by remember(ui.prefs.longBreakMinutes) { mutableIntStateOf(ui.prefs.longBreakMinutes) }
    var every by remember(ui.prefs.longBreakEvery) { mutableIntStateOf(ui.prefs.longBreakEvery) }
    var activeWheel by remember { mutableStateOf<TimerWheelField?>(null) }
    var autoBreak by remember(ui.prefs.autoStartBreak) { mutableStateOf(ui.prefs.autoStartBreak) }
    var autoFocus by remember(ui.prefs.autoStartFocus) { mutableStateOf(ui.prefs.autoStartFocus) }

    // 跟随番茄钟绑定到独立的 promptFollowPomodoro 字段，避免与独立提示音配置混淆
    var followPomodoro by remember(ui.prefs.promptFollowPomodoro) {
        mutableStateOf(ui.prefs.promptFollowPomodoro)
    }
    var helpOpen by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    // 首次开启时主动展开一次注意事项，之后可以手动再看
    LaunchedEffect(followPomodoro) {
        if (followPomodoro && !ui.prefs.randomPromptsNoticeSeen) {
            helpOpen = true
            onNoticeSeen()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("计时设置") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("预设", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    TimerPreset.entries.forEachIndexed { index, preset ->
                        SegmentedButton(
                            selected = ui.prefs.preset == preset,
                            onClick = { onPreset(preset) },
                            shape = SegmentedButtonDefaults.itemShape(index, TimerPreset.entries.size),
                        ) { Text(preset.label.substringBefore(' '), style = MaterialTheme.typography.labelSmall) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WheelValueTile(
                        label = "专注",
                        valueText = focus.toString(),
                        unitText = "分钟",
                        modifier = Modifier.weight(1f),
                        onClick = { activeWheel = TimerWheelField.FOCUS },
                    )
                    WheelValueTile(
                        label = "短休",
                        valueText = short.toString(),
                        unitText = "分钟",
                        modifier = Modifier.weight(1f),
                        onClick = { activeWheel = TimerWheelField.SHORT },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WheelValueTile(
                        label = "长休",
                        valueText = long.toString(),
                        unitText = "分钟",
                        modifier = Modifier.weight(1f),
                        onClick = { activeWheel = TimerWheelField.LONG },
                    )
                    WheelValueTile(
                        label = "长休间隔",
                        valueText = every.toString(),
                        unitText = "个",
                        modifier = Modifier.weight(1f),
                        onClick = { activeWheel = TimerWheelField.EVERY },
                    )
                }

                SwitchRow("专注结束自动开始休息", autoBreak) { autoBreak = it }
                SwitchRow("休息结束自动开始专注", autoFocus) { autoFocus = it }

                // ── 随机提示音：跟随模式（音源、间隔、试听都在独立页配）──
                Text(
                    "随机提示音 · 跟随番茄钟",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 10.dp),
                )
                SwitchRow("跟随番茄钟响（仅专注段）", followPomodoro) { followPomodoro = it }
                Text(
                    "专注期间随机提示微休息，可到总览配置。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // 保障状态只说真话：出错了就写原因
                Text(
                    text = when (guard) {
                        PromptGuard.PREPARING -> "状态：${guard.label}"
                        PromptGuard.RUNNING -> "状态：${guard.label}"
                        PromptGuard.PAUSED -> "状态：${guard.label}"
                        PromptGuard.DEGRADED -> "状态：${guard.label}，可能延迟几分钟"
                        PromptGuard.ERROR -> "状态：${guard.label}"
                        else -> "状态：${guard.label}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = when (guard) {
                        PromptGuard.DEGRADED, PromptGuard.ERROR -> MaterialTheme.colorScheme.error
                        PromptGuard.RUNNING -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )

                TextButton(onClick = { helpOpen = !helpOpen }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (helpOpen) "收起使用说明与原理" else "使用说明与原理")
                }
                AnimatedVisibility(visible = helpOpen) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "原理",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        PROMPT_PRINCIPLES.forEach { p ->
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                                        append("· ${p.name}：")
                                    }
                                    append(p.detail)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "使用方法",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        PROMPT_USAGE_TEXT.forEachIndexed { i, line ->
                            Text(
                                "${i + 1}. $line",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // 保存独立的跟随开关；开启时同步确保 randomPrompts.enabled = true
                onFollowPomodoro(followPomodoro)
                if (followPomodoro && !ui.prefs.randomPrompts.enabled) {
                    onRandomPrompts(ui.prefs.randomPrompts.copy(enabled = true))
                }
                onSave(
                    focus,
                    short,
                    long,
                    every,
                    autoBreak,
                    autoFocus,
                )
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )

    when (activeWheel) {
        TimerWheelField.FOCUS -> SingleWheelPickerSheet(
            title = "专注时长",
            initialValue = focus,
            min = 1,
            max = 240,
            unit = "分钟",
            presets = listOf(15, 25, 45, 50, 90),
            onDismiss = { activeWheel = null },
            onConfirm = { focus = it; activeWheel = null },
        )
        TimerWheelField.SHORT -> SingleWheelPickerSheet(
            title = "短休时长",
            initialValue = short,
            min = 1,
            max = 120,
            unit = "分钟",
            presets = listOf(3, 5, 10, 15),
            onDismiss = { activeWheel = null },
            onConfirm = { short = it; activeWheel = null },
        )
        TimerWheelField.LONG -> SingleWheelPickerSheet(
            title = "长休时长",
            initialValue = long,
            min = 1,
            max = 180,
            unit = "分钟",
            presets = listOf(10, 15, 20, 30),
            onDismiss = { activeWheel = null },
            onConfirm = { long = it; activeWheel = null },
        )
        TimerWheelField.EVERY -> SingleWheelPickerSheet(
            title = "长休间隔",
            subtitle = "每完成多少个番茄触发一次长休",
            initialValue = every,
            min = 1,
            max = 12,
            unit = "个",
            presets = listOf(2, 3, 4, 6),
            onDismiss = { activeWheel = null },
            onConfirm = { every = it; activeWheel = null },
        )
        null -> Unit
    }
}

// 随机提示的文案与来源链接集中在 focus/PromptCopy.kt，设置弹窗和「关于」页共用一份

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun NewTagDialog(
    existing: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val duplicate = name.trim().isNotEmpty() && existing.any { it.equals(name.trim(), ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建标签") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(16) },
                    label = { Text("标签名") },
                    singleLine = true,
                    isError = duplicate,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (duplicate) {
                    Text(
                        text = "已经有同名标签了，直接在上面选它就行。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.trim().isNotEmpty() && !duplicate,
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualRecordDialog(
    onDismiss: () -> Unit,
    onConfirm: (minutes: Int, daysBack: Int) -> Unit,
) {
    var minutes by remember { mutableIntStateOf(25) }
    var daysBack by remember { mutableIntStateOf(0) }
    var showMinuteWheel by remember { mutableStateOf(false) }
    val dayLabels = listOf("今天", "昨天", "前天")
    val presets = listOf(15, 25, 45, 60, 90)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("补录专注") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("哪一天", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    dayLabels.forEachIndexed { index, label ->
                        SegmentedButton(
                            selected = daysBack == index,
                            onClick = { daysBack = index },
                            shape = SegmentedButtonDefaults.itemShape(index, dayLabels.size),
                        ) { Text(label) }
                    }
                }

                Text("多久（分钟）", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { m ->
                        FilterChip(
                            selected = minutes == m,
                            onClick = { minutes = m },
                            label = { Text("$m") },
                        )
                    }
                }
                WheelValueTile(
                    label = "专注时长",
                    valueText = minutes.toString(),
                    unitText = "分钟",
                    supportingText = "点击滚动微调",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showMinuteWheel = true },
                )
                Text(
                    text = "按所选标签补记一条专注记录",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(minutes, daysBack) },
                enabled = minutes > 0,
            ) { Text("补录") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )

    if (showMinuteWheel) {
        SingleWheelPickerSheet(
            title = "补录时长",
            initialValue = minutes,
            min = 1,
            max = 360,
            unit = "分钟",
            presets = listOf(15, 25, 45, 60, 90, 120),
            onDismiss = { showMinuteWheel = false },
            onConfirm = { picked ->
                minutes = picked
                showMinuteWheel = false
            },
        )
    }
}
