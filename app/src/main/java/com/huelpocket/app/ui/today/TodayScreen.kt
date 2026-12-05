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
import androidx.compose.material.icons.automirrored.filled.Login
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.HomeModule
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.StandaloneUiFactory
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.focus.PromptStatusViewModel
import com.huelpocket.app.ui.life.WashTimerStore
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.schedule.CourseDetailSheet
import com.huelpocket.app.ui.schedule.CourseDetailTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    /** 打开「首页布局」弹窗；为 null 时不显示相关入口（旧调用方无需改动） */
    onOpenHomeLayout: (() -> Unit)? = null,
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
    // 首页布局（模块顺序 + 显示/隐藏）：跟着 DataStore 实时生效
    val uiPrefs by AppGraph.uiPrefsStore.flow
        .collectAsStateWithLifecycle(initialValue = UiPrefs())
    // 条件卡（今天的日程 / 洗衣倒计时）自身没有内容时不渲染，空态兜底要先知道它们有没有东西
    val appContext = LocalContext.current
    val washChangeVersion by WashTimerStore.changes.collectAsStateWithLifecycle()
    val laundryHasContent = remember(washChangeVersion) {
        val nowMs = System.currentTimeMillis()
        WashTimerStore.read(appContext).any { it.abnormal || it.endAt() > nowMs }
    }
    val layoutScope = rememberCoroutineScope()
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

            // 按用户自定义的顺序渲染；隐藏项与「拿不到入口」的模块直接跳过。
            // 专注卡只有在能打开番茄钟时才有意义（旧调用方没传 onOpenFocus 时不算可见模块）。
            val renderable = uiPrefs.visibleHomeModules
                .filterNot { it == HomeModule.FOCUS && onOpenFocus == null }

            if (renderable.isEmpty()) {
                // 五个模块全被隐藏：给一张空态卡，避免整页只剩登录提示/白屏
                HomeLayoutEmptyCard(
                    onManageLayout = onOpenHomeLayout,
                    onResetLayout = {
                        layoutScope.launch { AppGraph.uiPrefsStore.resetHomeLayout() }
                    },
                )
            } else {
                // 只留「条件卡」（今天的日程 / 洗衣倒计时）且当前都没内容时，卡片自身不渲染 ——
                // 补一张温和提示，别让首页看起来像白屏（时间轴加载完成后再判定）
                val conditionalOnly = renderable.all {
                    it == HomeModule.CUSTOM_SCHEDULE || it == HomeModule.LAUNDRY_TIMER
                }
                val hasSchedule = renderable.contains(HomeModule.CUSTOM_SCHEDULE) &&
                    timeline.customEntries.isNotEmpty()
                val hasLaundry = renderable.contains(HomeModule.LAUNDRY_TIMER) && laundryHasContent
                if (conditionalOnly && timeline.loaded && !hasSchedule && !hasLaundry) {
                    ConditionalOnlyHintCard(
                        hasScheduleModule = renderable.contains(HomeModule.CUSTOM_SCHEDULE),
                        hasLaundryModule = renderable.contains(HomeModule.LAUNDRY_TIMER),
                        onManageLayout = onOpenHomeLayout,
                    )
                }

                renderable.forEach { module ->
                    key(module) {
                        when (module) {
                            // 番茄钟从 Dock 移除后，入口固定在日视图顶部
                            HomeModule.FOCUS -> onOpenFocus?.let { openFocus ->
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

                            // 学情热力图：默认紧跟专注卡下方 —— 刚专注完就能看到今日格子变深
                            HomeModule.STUDY_HEATMAP -> StudyHeatmapCard(
                                records = boardRecords,
                                tags = boardTags,
                                onClick = onOpenStudyBoard,
                            )

                            // 今天的时间轴：上课 / 已完成的专注
                            HomeModule.TODAY_TIMELINE -> TodayTimelineCard(
                                state = timeline,
                                onOpenSchedule = if (embedded) null else onOpenSchedule,
                                notes = courseNotes,
                                onCourseClick = { entry ->
                                    selectedCourse = CourseDetailTarget.fromTimelineEntry(entry)
                                },
                            )

                            // 今天的日程：自己在课表里加的
                            HomeModule.CUSTOM_SCHEDULE -> TodayCustomScheduleCard(
                                entries = timeline.customEntries,
                                onOpenSchedule = if (embedded) null else onOpenSchedule,
                            )

                            // 洗衣倒计时：纯全自动，没在洗衣服时完全不占位
                            HomeModule.LAUNDRY_TIMER -> LaundryTimerCard()
                        }
                    }
                }
            }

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
            if (focusSeconds > 0) {
                Text(
                    text = "今日 ${FocusStats.humanDuration(focusSeconds)} · $focusCount 个番茄",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
            }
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

/**
 * 首页空态：五个业务模块全被隐藏时的兜底卡片。
 *
 * 只隐藏了卡片、没有别的入口可走时，页面会看起来像「白屏坏了」；
 * 所以这里直接给出「管理首页布局」与「恢复默认」两条出路。
 */
@Composable
private fun HomeLayoutEmptyCard(
    onManageLayout: (() -> Unit)?,
    onResetLayout: () -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("已隐藏全部首页模块", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "你可以重新开启需要的卡片，或一键恢复默认布局",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onManageLayout != null) {
                    OutlinedButton(onClick = onManageLayout) { Text("管理首页布局") }
                }
                Button(onClick = onResetLayout) { Text("恢复默认") }
            }
        }
    }
}

/**
 * 只开启「条件卡」（今天的日程 / 洗衣倒计时）且当前都没有内容时的温和提示。
 *
 * 这两张卡都是「有内容才浮出」的语义，同时开启又同时为空时首页会一片空白；
 * 这里按实际开启的模块组合给一句准确说明，并留一个去管理布局的出口。
 */
@Composable
private fun ConditionalOnlyHintCard(
    hasScheduleModule: Boolean,
    hasLaundryModule: Boolean,
    onManageLayout: (() -> Unit)?,
) {
    val title = when {
        hasScheduleModule && hasLaundryModule -> "暂无日程或运行中的洗衣机"
        hasLaundryModule -> "暂无运行中的洗衣机"
        else -> "今日暂无日程"
    }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (onManageLayout != null) {
                OutlinedButton(onClick = onManageLayout) { Text("管理首页布局") }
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
                Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("登录")
            }
        }
    }
}
