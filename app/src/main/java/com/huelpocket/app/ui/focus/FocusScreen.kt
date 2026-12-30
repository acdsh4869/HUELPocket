package com.huelpocket.app.ui.focus

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.SingleWheelPickerSheet
import com.huelpocket.app.ui.components.WheelValueTile
import com.huelpocket.app.ui.components.rememberAlarmPermissionGate
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.data.db.FocusTagEntity
import com.huelpocket.app.data.prefs.FocusPrefs
import com.huelpocket.app.data.prefs.PomodoroClockStyle
import com.huelpocket.app.data.prefs.TimerPreset
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.TimerUi
import com.huelpocket.app.domain.FocusRecord
import com.huelpocket.app.domain.FocusSummary
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.PomodoroClock
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FocusScreen(
    onOpenStats: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    // 只订阅静态偏好/标签/今日汇总，把 500ms 高频 tick 严格隔离在 TimerDial 内，
    // 避免 TopAppBar / Controls / TagSection / TodayCard / TodayRecords 每秒重组两次。
    val ui by vm.staticState.collectAsStateWithLifecycle()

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
                    ClockStyleSwitchPill(
                        label = ui.prefs.pomodoroClockStyle.label,
                        onClick = { vm.setPomodoroClockStyle(ui.prefs.pomodoroClockStyle.toggle()) },
                        modifier = Modifier.padding(end = UiTokens.Spacing.Xs),
                    )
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
                .padding(horizontal = UiTokens.Spacing.Lg)
                // 悬浮 dock 是覆盖层：垫出尾部余量，「今天」统计卡能完整滚出胶囊
                .padding(bottom = LocalDockClearance.current),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            Spacer(Modifier.height(UiTokens.Spacing.Xs))

            TimerDial(
                timerFlow = vm.timer,
                prefs = ui.prefs,
                tagName = ui.tagName,
            )

            Controls(
                timerFlow = vm.timer,
                vm = vm,
                onStart = { alarmGate.runWithPermission { vm.start() } },
            )

            TagSection(
                tags = ui.tags,
                tagName = ui.tagName,
                courseCandidates = ui.courseCandidates,
                onToggle = vm::toggleTag,
                onNew = { showNewTag = true },
                onManage = { showManageTags = true },
            )

            TodayCard(
                longBreakEvery = ui.prefs.longBreakEvery,
                summary = ui.summary,
                todayRecords = ui.todayRecords,
                onManual = { showManual = true },
            )

            TodayRecords(ui.todayRecords, onDelete = vm::deleteRecord)

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSettings) {
        val promptGuard by vm.promptGuard.collectAsStateWithLifecycle()
        TimerSettingsDialog(
            prefs = ui.prefs,
            guard = promptGuard,
            onDismiss = { showSettings = false },
            onPreset = vm::applyPreset,
            onFollowPomodoro = vm::setPromptFollowPomodoro,
            onRandomPrompts = vm::saveRandomPrompts,
            onHapticIntensity = vm::setHapticIntensity,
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
            existing = remember(ui.tags, ui.courseCandidates) {
                ui.tags.map { it.name } + ui.courseCandidates
            },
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

// ── 计时圆盘（独立订阅 500ms timer 流，把高频跳秒重组隔离在圆盘内部） ────────

@Composable
private fun TimerDial(
    timerFlow: StateFlow<TimerUi>,
    prefs: FocusPrefs,
    tagName: String,
) {
    val timer by timerFlow.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val phase = timer.phase
    val total = (if (timer.idle) prefs.plannedSeconds(phase) else timer.snapshot.plannedSeconds)
        .coerceAtLeast(1)
    val remaining = if (timer.idle) total else timer.remainingSeconds
    val progress = if (timer.idle) 0f else timer.progress

    val accentColor = when (phase) {
        Phase.FOCUS -> cs.primary
        Phase.SHORT_BREAK -> cs.tertiary
        Phase.LONG_BREAK -> cs.secondary
    }
    val statusLabel = when {
        timer.idle -> "下一个 · ${phase.label}"
        timer.paused -> "${phase.label} · 已暂停"
        else -> "${phase.label}中"
    }
    val tagPart = tagName.ifBlank { "未分类" }
    val roundPart = if (timer.snapshot.focusRound > 0 && prefs.longBreakEvery > 0) {
        " · ${timer.snapshot.focusRound % prefs.longBreakEvery}/${prefs.longBreakEvery}"
    } else {
        ""
    }
    val nowMs = System.currentTimeMillis()
    val endTimeLabel = remember(nowMs / 15_000L, remaining, timer.paused) {
        formatEstimatedEndTime(nowMs, remaining, timer.paused)
    }

    val timeText = PomodoroClock.format(remaining)
    val subtitleText = "$tagPart$roundPart"

    AnimatedContent(
        targetState = prefs.pomodoroClockStyle,
        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
        label = "pomodoroClockStyle",
    ) { style ->
        when (style) {
            PomodoroClockStyle.PIXEL_PETAL -> PixelPetalTimerDial(
                timeText = timeText,
                statusLabel = statusLabel,
                progress = progress,
                idle = timer.idle,
                paused = timer.paused,
                accentColor = accentColor,
                endTimeLabel = endTimeLabel,
                subtitle = subtitleText,
            )
            PomodoroClockStyle.FLIP_DECK -> FlipDeckTimerDial(
                timeText = timeText,
                statusLabel = statusLabel,
                progress = progress,
                idle = timer.idle,
                paused = timer.paused,
                accentColor = accentColor,
                endTimeLabel = endTimeLabel,
                subtitle = subtitleText,
            )
        }
    }
}

private data class ControlsTimerState(
    val idle: Boolean,
    val running: Boolean,
    val paused: Boolean,
    val phase: Phase,
)

// ── 控制按钮（左 × 结束 / 中大圆 ▶·⏸ / 右 +5m，运行中底部轻量跳过） ────────

@Composable
private fun Controls(
    timerFlow: StateFlow<TimerUi>,
    vm: FocusViewModel,
    onStart: () -> Unit,
) {
    // 仅订阅启停/阶段布尔态，彻底免疫 500ms 倒计时 tick 重组
    val initial = remember(timerFlow) {
        timerFlow.value.let { ControlsTimerState(it.idle, it.running, it.paused, it.phase) }
    }
    val ctl by remember(timerFlow) {
        timerFlow.map { ControlsTimerState(it.idle, it.running, it.paused, it.phase) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = initial)

    val cs = MaterialTheme.colorScheme
    val idle = ctl.idle
    val accentColor = when (ctl.phase) {
        Phase.FOCUS -> cs.primary
        Phase.SHORT_BREAK -> cs.tertiary
        Phase.LONG_BREAK -> cs.secondary
    }
    val contentColor = when (ctl.phase) {
        Phase.FOCUS -> cs.onPrimary
        Phase.SHORT_BREAK -> cs.onTertiary
        Phase.LONG_BREAK -> cs.onSecondary
    }
    val heroDesc = when {
        idle && ctl.phase == Phase.FOCUS -> "开始专注"
        idle -> "开始${ctl.phase.label}"
        ctl.paused -> "继续"
        else -> "暂停"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xl),
        ) {
            TempoSideCircleButton(
                enabled = !idle,
                onClick = vm::stop,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "结束",
                    tint = cs.onSurface,
                    modifier = Modifier.size(UiTokens.Size.IconMd),
                )
            }

            TempoHeroPlayButton(
                running = ctl.running,
                accentColor = accentColor,
                contentColor = contentColor,
                contentDescription = heroDesc,
                onClick = {
                    when {
                        idle -> onStart()
                        ctl.paused -> vm.resume()
                        else -> vm.pause()
                    }
                },
            )

            TempoSideCircleButton(
                enabled = !idle,
                onClick = { vm.extend(5) },
            ) {
                Text(
                    text = "+5m",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = cs.onSurface,
                )
            }
        }

        AnimatedVisibility(visible = !idle) {
            TextButton(onClick = vm::skip) {
                Text(
                    text = "跳过本阶段 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

// ── 标签（紧凑单行横向柔角条，与随机提示音选科抽屉同源） ───────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagSection(
    tags: List<FocusTagEntity>,
    tagName: String,
    courseCandidates: List<String>,
    onToggle: (String) -> Unit,
    onNew: () -> Unit,
    onManage: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val tagNames = remember(tags) { tags.map { it.name } }
    var showCourseNames by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm)) {
        // 顶行极简分组头：左「科目」+ 右轻量「课表 / 管理」入口，零冗长说明文字
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UiTokens.Spacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (tagName.isNotBlank()) "科目 · $tagName" else "科目",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (tagName.isNotBlank()) cs.primary else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (courseCandidates.isNotEmpty()) {
                Text(
                    text = if (showCourseNames) "收起课表" else "从课表选",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (showCourseNames) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { showCourseNames = !showCourseNames }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Text(
                text = "管理",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onManage)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        // 单行横向柔角标签条（10dp 无描边），不占垂直空间
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tagNames.forEach { name ->
                TonalChip(
                    label = name,
                    selected = tagName == name,
                    onClick = { onToggle(name) },
                )
            }
            // 当前选中的是课表课名时也露出在常用栏里
            if (tagName.isNotBlank() && tagName !in tagNames) {
                TonalChip(
                    label = tagName,
                    selected = true,
                    onClick = { onToggle(tagName) },
                )
            }
            TonalChip(
                label = "新建",
                selected = false,
                onClick = onNew,
                leading = {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                },
            )
        }

        AnimatedVisibility(
            visible = showCourseNames && courseCandidates.isNotEmpty(),
            enter = expandVertically(tween(200)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(120)),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                courseCandidates.forEach { name ->
                    TonalChip(
                        label = name,
                        selected = tagName == name,
                        onClick = {
                            onToggle(name)
                            showCourseNames = false
                        },
                    )
                }
            }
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

// ── 今日统计（融合版：圆环 + 04:00 节律条 + 今天/本周/本月/总计） ─────────

/** 今日节律条上的一段专注区间（归一化到 0f..1f，对应 04:00 → 次日 04:00）。 */
internal data class RhythmSegment(
    val startFraction: Float,
    val endFraction: Float,
    val completed: Boolean,
)

internal data class CycleRingProgress(
    val inCycle: Int,
    val completedCycles: Int,
    val fraction: Float,
)

/**
 * 将今日专注记录投影到 `[dayStartMs, dayEndMs]`（04:00 → 次日 04:00）的 0..1 区间。
 * 番茄钟、独立随机提示音与手动补录的 `Phase.FOCUS` 记录全部纳入展示。
 */
internal fun buildTodayRhythmSegments(
    records: List<FocusRecord>,
    dayStartMs: Long,
    dayEndMs: Long,
): List<RhythmSegment> {
    val span = (dayEndMs - dayStartMs).coerceAtLeast(1L).toDouble()
    return records.asSequence()
        .filter { it.phase == Phase.FOCUS && it.actualSeconds > 0 }
        .sortedBy { it.startedAt }
        .map { r ->
            val start = ((r.startedAt - dayStartMs) / span).toFloat().coerceIn(0f, 1f)
            val effectiveEndMs = maxOf(r.endedAt, r.startedAt + r.actualSeconds * 1_000L)
            val end = ((effectiveEndMs - dayStartMs) / span).toFloat().coerceIn(start, 1f)
            RhythmSegment(startFraction = start, endFraction = end, completed = r.completed)
        }
        .toList()
}

/** 计算今日已完成番茄在当前长休息周期内的圆环进度。 */
internal fun todayCycleProgress(sessions: Int, cycleSize: Int): CycleRingProgress {
    val safeCycle = cycleSize.coerceAtLeast(1)
    val safeSessions = sessions.coerceAtLeast(0)
    val inCycle = if (safeSessions == 0) 0 else ((safeSessions - 1) % safeCycle) + 1
    val completedCycles = safeSessions / safeCycle
    return CycleRingProgress(
        inCycle = inCycle,
        completedCycles = completedCycles,
        fraction = (inCycle.toFloat() / safeCycle.toFloat()).coerceIn(0f, 1f),
    )
}

/** 底部三联微槽用的紧凑时长文案，避免窄屏折行。 */
internal fun compactFocusDuration(seconds: Int): String {
    if (seconds <= 0) return "—"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return when {
        h > 0 && m > 0 -> "${h}小时${m}分"
        h > 0 -> "${h}小时"
        m > 0 -> "${m}分钟"
        else -> "不到1分"
    }
}

@Composable
private fun TodayCard(
    longBreakEvery: Int,
    summary: FocusSummary,
    todayRecords: List<FocusRecord>,
    onManual: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var showDayTip by remember { mutableStateOf(false) }

    val cycleSize = longBreakEvery.coerceAtLeast(1)
    val todayPomos = summary.today.sessions
    val todaySeconds = summary.today.seconds
    val ringInfo = remember(todayPomos, cycleSize) {
        todayCycleProgress(todayPomos, cycleSize)
    }
    val animatedRingState = animateFloatAsState(
        targetValue = ringInfo.fraction,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "todayRingProgress",
    )

    // 04:00 → 次日 04:00 节律条数据与当前时刻指针
    val nowMs = System.currentTimeMillis()
    val dayKey = remember(nowMs / 60_000L) { FocusStats.dayKey(nowMs) }
    val dayStartMs = remember(dayKey) { FocusStats.dayStart(dayKey) }
    val dayEndMs = remember(dayKey) { FocusStats.dayEnd(dayKey) }
    val segments = remember(todayRecords, dayStartMs, dayEndMs) {
        buildTodayRhythmSegments(todayRecords, dayStartMs, dayEndMs)
    }
    val nowFraction = ((nowMs - dayStartMs).toDouble() / (dayEndMs - dayStartMs).coerceAtLeast(1L))
        .toFloat()
        .coerceIn(0f, 1f)

    val cycleBadge = when {
        todayPomos <= 0 -> "待开启"
        ringInfo.inCycle == cycleSize -> "已满 ${ringInfo.completedCycles} 轮"
        else -> "第 ${ringInfo.completedCycles + 1} 轮"
    }
    val heroHint = when {
        todayPomos <= 0 && todaySeconds <= 0 -> "开启第一个番茄，点亮今日圆环"
        todayPomos <= 0 -> "已记录专注时长，完成一轮点亮番茄"
        ringInfo.inCycle < cycleSize -> "再完成 ${cycleSize - ringInfo.inCycle} 个番茄进入长休息"
        else -> "本轮番茄已完成，注意适度放松"
    }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(UiTokens.Spacing.Lg),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            // 顶部栏：今日专注 + i 换日说明按钮 + 轻量「＋ 补录」胶囊
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                ) {
                    Text(
                        text = "今日专注",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                    )
                    Box(
                        modifier = Modifier
                            .size(UiTokens.Size.IconMd)
                            .clip(CircleShape)
                            .background(
                                if (showDayTip) cs.primary.copy(alpha = 0.16f)
                                else cs.onSurface.copy(alpha = 0.07f),
                            )
                            .clickable { showDayTip = !showDayTip },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "i",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (showDayTip) cs.primary else cs.onSurfaceVariant,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(cs.surfaceContainerLow)
                        .clickable(role = Role.Button, onClick = onManual)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "补录",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                    )
                }
            }

            AnimatedVisibility(visible = showDayTip) {
                Text(
                    text = "按凌晨 4 点换日：熬夜学到凌晨 1 点仍计入前一天晚上，下方节律条即对应 04:00 → 次日 04:00（含番茄钟与随机提示音记录）。",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                        .background(cs.primary.copy(alpha = 0.06f))
                        .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Sm),
                )
            }

            // 第一层：左环右数（方案三圆环 + 今日大号时长）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier.size(86.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val trackColor = cs.primary.copy(alpha = 0.14f)
                    val arcPrimary = cs.primary
                    val arcSecondary = cs.primary.copy(alpha = 0.72f)
                    Spacer(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val strokePx = 7.5.dp.toPx()
                                val inset = strokePx / 2f
                                val topLeft = Offset(inset, inset)
                                val arcSize = Size(size.width - strokePx, size.height - strokePx)
                                val ringStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                                val arcBrush = Brush.linearGradient(listOf(arcPrimary, arcSecondary))
                                onDrawBehind {
                                    drawArc(
                                        color = trackColor,
                                        startAngle = -90f,
                                        sweepAngle = 360f,
                                        useCenter = false,
                                        topLeft = topLeft,
                                        size = arcSize,
                                        style = ringStroke,
                                    )
                                    val ringFraction = animatedRingState.value
                                    if (ringFraction > 0.001f) {
                                        drawArc(
                                            brush = arcBrush,
                                            startAngle = -90f,
                                            sweepAngle = 360f * ringFraction,
                                            useCenter = false,
                                            topLeft = topLeft,
                                            size = arcSize,
                                            style = ringStroke,
                                        )
                                    }
                                }
                            },
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = todayPomos.toString(),
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontFeatureSettings = "tnum",
                                fontWeight = FontWeight.Bold,
                            ),
                            color = cs.onSurface,
                        )
                        Text(
                            text = "番茄 · ${ringInfo.inCycle}/$cycleSize",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "今天",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                        Text(
                            text = cycleBadge,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(cs.primary.copy(alpha = 0.12f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }

                    TodayHeroDurationText(seconds = todaySeconds)

                    Text(
                        text = heroHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 第二层：04:00 → 次日 04:00 今日专注节律条（方案四）
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "今日专注节律",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RhythmLegendDot(color = cs.primary, label = "完成")
                        RhythmLegendDot(color = cs.tertiary.copy(alpha = 0.80f), label = "中断/提示音")
                    }
                }

                val trackBg = cs.primary.copy(alpha = 0.13f)
                val segComplete = cs.primary
                val segOther = cs.tertiary.copy(alpha = 0.78f)
                val nowColor = cs.onSurface.copy(alpha = 0.42f)
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .drawWithCache {
                            val trackTop = 1.dp.toPx()
                            val trackHeight = size.height - 2.dp.toPx()
                            val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
                            val minSegW = 5.dp.toPx()
                            val segTop = trackTop + 1.dp.toPx()
                            val segH = (trackHeight - 2.dp.toPx()).coerceAtLeast(2f)
                            val segRadius = CornerRadius(segH / 2f, segH / 2f)
                            val nowClampPad = 1.dp.toPx()
                            val nowStrokeW = 1.8.dp.toPx()
                            onDrawBehind {
                                drawRoundRect(
                                    color = trackBg,
                                    topLeft = Offset(0f, trackTop),
                                    size = Size(size.width, trackHeight),
                                    cornerRadius = radius,
                                )
                                segments.forEach { seg ->
                                    val left = (seg.startFraction * size.width).coerceIn(0f, (size.width - minSegW).coerceAtLeast(0f))
                                    val rawW = (seg.endFraction - seg.startFraction) * size.width
                                    val segW = rawW.coerceAtLeast(minSegW).coerceAtMost(size.width - left)
                                    drawRoundRect(
                                        color = if (seg.completed) segComplete else segOther,
                                        topLeft = Offset(left, segTop),
                                        size = Size(segW, segH),
                                        cornerRadius = segRadius,
                                    )
                                }
                                // 当前时刻游标
                                val nowX = (nowFraction * size.width).coerceIn(nowClampPad, size.width - nowClampPad)
                                drawLine(
                                    color = nowColor,
                                    start = Offset(nowX, 0f),
                                    end = Offset(nowX, size.height),
                                    strokeWidth = nowStrokeW,
                                    cap = StrokeCap.Round,
                                )
                            }
                        },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    listOf("04:00", "10:00", "16:00", "22:00", "次日04").forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = cs.onSurfaceVariant.copy(alpha = 0.78f),
                        )
                    }
                }
            }

            // 第三层：本周 / 本月 / 总计 三联柔底微槽
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SummaryMiniTile(
                    label = "本周",
                    duration = compactFocusDuration(summary.week.seconds),
                    pomos = "${summary.week.sessions} 番茄",
                    modifier = Modifier.weight(1f),
                )
                SummaryMiniTile(
                    label = "本月",
                    duration = compactFocusDuration(summary.month.seconds),
                    pomos = "${summary.month.sessions} 番茄",
                    modifier = Modifier.weight(1f),
                )
                SummaryMiniTile(
                    label = "总计",
                    duration = compactFocusDuration(summary.allTime.seconds),
                    pomos = "${summary.allTime.sessions} 番茄",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TodayHeroDurationText(seconds: Int) {
    val cs = MaterialTheme.colorScheme
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    if (seconds <= 0) {
        Text(
            text = "0 分钟",
            style = MaterialTheme.typography.headlineSmall.copy(
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Bold,
            ),
            color = cs.onSurface,
        )
    } else if (h == 0 && m == 0) {
        Text(
            text = "不到 1 分钟",
            style = MaterialTheme.typography.titleLarge.copy(
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Bold,
            ),
            color = cs.onSurface,
        )
    } else {
        Text(
            text = buildAnnotatedString {
                if (h > 0) {
                    withStyle(
                        SpanStyle(
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface,
                        ),
                    ) { append(h.toString()) }
                    withStyle(
                        SpanStyle(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurfaceVariant,
                        ),
                    ) { append(" 小时 ") }
                }
                if (m > 0 || h == 0) {
                    withStyle(
                        SpanStyle(
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface,
                        ),
                    ) { append(m.toString()) }
                    withStyle(
                        SpanStyle(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurfaceVariant,
                        ),
                    ) { append(" 分钟") }
                }
            },
            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RhythmLegendDot(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SummaryMiniTile(
    label: String,
    duration: String,
    pomos: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
            .background(cs.surfaceContainerLow)
            .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Sm),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = duration,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.Bold,
            ),
            color = cs.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = pomos,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontFeatureSettings = "tnum",
            ),
            color = cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ── 今天的记录（默认收起在单行 GlassCard 内，绝不把页面无限拖长） ────────────

@Composable
private fun TodayRecords(records: List<FocusRecord>, onDelete: (Long) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val focusRecords = remember(records) {
        records.filter { it.phase == Phase.FOCUS }.sortedByDescending { it.startedAt }
    }
    val totalSeconds = remember(focusRecords) { focusRecords.sumOf { it.actualSeconds } }
    var expanded by remember { mutableStateOf(false) }

    val chevronRot by animateFloatAsState(
        targetValue = if (expanded && focusRecords.isNotEmpty()) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "todayRecordsChevron",
    )

    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val zone = remember { ZoneId.systemDefault() }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = UiTokens.Spacing.Lg)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        enabled = focusRecords.isNotEmpty(),
                        role = Role.Button,
                    ) { expanded = !expanded }
                    .padding(vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "今日记录",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )

                if (focusRecords.isEmpty()) {
                    Text(
                        text = "暂无",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${focusRecords.size} 条 · ${compactFocusDuration(totalSeconds)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary,
                        )
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = if (expanded) "收起今日记录" else "展开今日记录",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .graphicsLayer { rotationZ = chevronRot },
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded && focusRecords.isNotEmpty(),
                enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(140)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = UiTokens.Spacing.Sm),
                ) {
                    focusRecords.forEachIndexed { idx, r ->
                        key(r.id) {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = Instant.ofEpochMilli(r.startedAt).atZone(zone).format(fmt),
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.width(46.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = r.tagName.ifBlank { FocusStats.UNTAGGED },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = FocusStats.humanDuration(r.actualSeconds) +
                                            if (r.completed) "" else " · 中断",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onDelete(r.id) },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "删除这条记录",
                                        modifier = Modifier.size(UiTokens.Size.IconSm),
                                        tint = cs.onSurfaceVariant.copy(alpha = 0.78f),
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

// ── 弹窗 ──────────────────────────────────────────────────────────────────

private enum class TimerWheelField { FOCUS, SHORT, LONG, EVERY }

@Composable
private fun TimerSettingsDialog(
    prefs: FocusPrefs,
    guard: PromptGuard,
    onDismiss: () -> Unit,
    onPreset: (TimerPreset) -> Unit,
    onFollowPomodoro: (Boolean) -> Unit,
    onRandomPrompts: (RandomPromptConfig) -> Unit,
    onHapticIntensity: (Int) -> Unit,
    onNoticeSeen: () -> Unit,
    onSave: (Int, Int, Int, Int, Boolean, Boolean) -> Unit,
) {
    var focus by remember(prefs.focusMinutes) { mutableIntStateOf(prefs.focusMinutes) }
    var short by remember(prefs.shortBreakMinutes) { mutableIntStateOf(prefs.shortBreakMinutes) }
    var long by remember(prefs.longBreakMinutes) { mutableIntStateOf(prefs.longBreakMinutes) }
    var every by remember(prefs.longBreakEvery) { mutableIntStateOf(prefs.longBreakEvery) }
    var activeWheel by remember { mutableStateOf<TimerWheelField?>(null) }
    var autoBreak by remember(prefs.autoStartBreak) { mutableStateOf(prefs.autoStartBreak) }
    var autoFocus by remember(prefs.autoStartFocus) { mutableStateOf(prefs.autoStartFocus) }

    // 跟随番茄钟绑定到独立的 promptFollowPomodoro 字段，避免与独立提示音配置混淆
    var followPomodoro by remember(prefs.promptFollowPomodoro) {
        mutableStateOf(prefs.promptFollowPomodoro)
    }

    LaunchedEffect(followPomodoro) {
        if (followPomodoro && !prefs.randomPromptsNoticeSeen) {
            onNoticeSeen()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("计时设置") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TonalSegmentedBar(
                    labels = TimerPreset.entries.map { it.label.substringBefore(' ') },
                    selectedIndex = TimerPreset.entries.indexOf(prefs.preset),
                    onSelect = { idx -> onPreset(TimerPreset.entries[idx]) },
                    fillWidth = true,
                    modifier = Modifier.fillMaxWidth(),
                )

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

                Column(Modifier.fillMaxWidth()) {
                    SwitchRow("专注结束自动休息", autoBreak) { autoBreak = it }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f))
                    SwitchRow("休息结束自动专注", autoFocus) { autoFocus = it }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f))
                    SwitchRow("随机提示音跟随专注", followPomodoro) { followPomodoro = it }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.36f))

                    // 默认收起的 H2 10 格步进触感轻震行（与随机提示音实时同步）
                    CollapsibleHapticRow(
                        intensity = prefs.hapticIntensity,
                        onIntensityChange = onHapticIntensity,
                    )
                }

                if (guard == PromptGuard.RUNNING || guard == PromptGuard.DEGRADED || guard == PromptGuard.ERROR) {
                    Text(
                        text = when (guard) {
                            PromptGuard.DEGRADED -> "${guard.label}，可能延迟几分钟"
                            else -> guard.label
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when (guard) {
                            PromptGuard.DEGRADED, PromptGuard.ERROR -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // 保存独立的跟随开关；开启时同步确保 randomPrompts.enabled = true
                onFollowPomodoro(followPomodoro)
                if (followPomodoro && !prefs.randomPrompts.enabled) {
                    onRandomPrompts(prefs.randomPrompts.copy(enabled = true))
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
                TonalSegmentedBar(
                    labels = dayLabels,
                    selectedIndex = daysBack,
                    onSelect = { daysBack = it },
                    fillWidth = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("多久（分钟）", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                ) {
                    presets.forEach { m ->
                        TonalChip(
                            label = "$m 分",
                            selected = minutes == m,
                            onClick = { minutes = m },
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
