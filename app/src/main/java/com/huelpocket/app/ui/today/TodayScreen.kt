package com.huelpocket.app.ui.today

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.StandaloneUiFactory
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.focus.PromptStatusViewModel
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.schedule.CourseDetailSheet
import com.huelpocket.app.ui.schedule.CourseDetailTarget
import kotlinx.coroutines.delay
import java.time.LocalTime

/**
 * 「今天」课程时间轴。
 *
 * 一期收尾后不再是独立 Tab，而是嵌入「课表」的日视图；
 * [embedded] 为 true 时去掉自己的 Scaffold 和顶栏，由课表 Tab 统一排版。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    onOpenLogin: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenFocus: (() -> Unit)? = null,
    onOpenPrompt: () -> Unit = {},
    onOpenStudyBoard: () -> Unit = {},
    embedded: Boolean = false,
    vm: TodayViewModel = viewModel(),
    timelineVm: TodayTimelineViewModel = viewModel(),
    promptVm: PromptStatusViewModel = viewModel(),
    boardVm: StudyBoardViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val timeline by timelineVm.state.collectAsStateWithLifecycle()
    val prompt by promptVm.ui.collectAsStateWithLifecycle()
    val boardRecords by boardVm.records.collectAsStateWithLifecycle()
    val boardTags by boardVm.tags.collectAsStateWithLifecycle()
    val courseNotes by AppGraph.courseNoteStore.notesState
        .collectAsStateWithLifecycle()
    var selectedCourse by remember { mutableStateOf<CourseDetailTarget?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.onResume()
        timelineVm.reload()
    }

    // 前景整分对齐 ticker：亮屏停留在今天页时，每到整分自动推进「现在」指示线、进行中进度与 nextHint
    LaunchedEffect(lifecycleOwner, timelineVm) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = LocalTime.now()
                val waitMs = ((60 - now.second) * 1_000L - now.nano / 1_000_000L)
                    .coerceIn(200L, 60_000L)
                delay(waitMs)
                timelineVm.refreshNowTick()
            }
        }
    }

    // 跨零点也要重载：时间轴的「今天」「现在那条线」「今日专注」都是按当天算的，
    // 而 ON_RESUME 只在真正切回前台时才发 —— App 一直开着熬夜到零点，卡片就会停在昨天。
    // rememberToday() 在零点自动推进，跟着它 reload 一次即可。
    //
    // 必须用 `by` 解包成 LocalDate：直接拿 State 对象当 key 永远不相等（同一实例），
    // effect 只会跑一次，跨零点依旧不会刷新。
    val today by rememberToday()
    LaunchedEffect(today) { timelineVm.reload() }

    val content: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit = { padding ->
        val dockClearance = LocalDockClearance.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = dockClearance),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            if (!state.loggedIn) {
                LoginPromptCard(onOpenLogin)
            }

            // 番茄钟从 Dock 移除后，入口固定在日视图顶部
            onOpenFocus?.let { openFocus ->
                FocusEntryCard(
                    focusSeconds = timeline.focusSeconds,
                    focusCount = timeline.focusCount,
                    onOpenFocus = openFocus,
                    onOpenPrompt = onOpenPrompt,
                    prompt = prompt,
                    onPausePrompt = promptVm::pause,
                    onResumePrompt = promptVm::resume,
                    onStopPrompt = promptVm::stop,
                )
            }

            // 学情热力图：紧跟专注卡下方 —— 刚专注完就能看到今日格子变深
            StudyHeatmapCard(
                records = boardRecords,
                tags = boardTags,
                onClick = onOpenStudyBoard,
            )

            // 今天的时间轴：上课 / 已完成的专注
            TodayTimelineCard(
                state = timeline,
                onOpenSchedule = if (embedded) null else onOpenSchedule,
                notes = courseNotes,
                onCourseClick = { entry ->
                    selectedCourse = CourseDetailTarget.fromTimelineEntry(entry)
                },
            )

            // 今天的日程：自己在课表里加的
            TodayCustomScheduleCard(
                entries = timeline.customEntries,
                onOpenSchedule = if (embedded) null else onOpenSchedule,
            )

            Spacer(Modifier.height(4.dp))
        }
    }

    if (embedded) {
        content(androidx.compose.foundation.layout.PaddingValues(0.dp))
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("今天") },
                    actions = {
                        androidx.compose.material3.IconButton(onClick = onOpenDiagnostics) {
                            Icon(Icons.Filled.MoreHoriz, contentDescription = "登录状态")
                        }
                    },
                )
            },
        ) { padding ->
            content(padding)
        }
    }

    selectedCourse?.let { target ->
        CourseDetailSheet(
            targets = listOf(target),
            notes = courseNotes,
            onSaveNote = { key, note ->
                AppGraph.courseNoteStore.saveNoteAsync(key, note)
            },
            onDismiss = { selectedCourse = null },
        )
    }
}

@Composable
private fun FocusEntryCard(
    focusSeconds: Int,
    focusCount: Int,
    onOpenFocus: () -> Unit,
    onOpenPrompt: () -> Unit,
    prompt: StandaloneUi,
    onPausePrompt: () -> Unit,
    onResumePrompt: () -> Unit,
    onStopPrompt: () -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Filled.Timer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text("专注", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                text = if (focusSeconds > 0) {
                    "今日 ${FocusStats.humanDuration(focusSeconds)} · $focusCount 个番茄"
                } else {
                    "开始一段不受打扰的学习时间"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
            )
            if (prompt.active) {
                // 运行态：入口按钮让位给剩余时间 + 暂停/停止，掌控感回到主页
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = StandaloneUiFactory.formatHms(prompt.remainingSeconds),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = if (prompt.paused) onResumePrompt else onPausePrompt) {
                        Icon(
                            if (prompt.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = if (prompt.paused) "继续" else "暂停",
                        )
                    }
                    IconButton(onClick = onStopPrompt) {
                        Icon(Icons.Filled.Stop, contentDescription = "停止")
                    }
                }
                Text(
                    text = prompt.nextPromptInSeconds?.let {
                        "随机提示音运行中 · 距离下次约 ${(it + 59) / 60} 分钟"
                    } ?: "随机提示音运行中 · 本段已无待播放提示",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                // 两个并列入口：番茄钟（计时/统计）与随机提示音（独立提醒），底层共用提示引擎
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenFocus, modifier = Modifier.weight(1f)) {
                        Text("番茄钟")
                    }
                    OutlinedButton(onClick = onOpenPrompt, modifier = Modifier.weight(1f)) {
                        Text("随机提示音")
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginPromptCard(onOpenLogin: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("未登录", style = MaterialTheme.typography.titleMedium)
            Text("登录后可以查看课表与自定义日程。", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onOpenLogin) {
                Icon(Icons.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("登录")
            }
        }
    }
}
