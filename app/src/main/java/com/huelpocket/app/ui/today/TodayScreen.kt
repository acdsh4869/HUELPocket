package com.huelpocket.app.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.ExamItem
import com.huelpocket.app.data.prefs.HomeModule
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.data.prefs.daysUntilExam
import com.huelpocket.app.focus.PromptOwner
import com.huelpocket.app.focus.StartResult
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.focus.FocusViewModel
import com.huelpocket.app.ui.life.WashTimerStore
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.schedule.CourseDetailSheet
import com.huelpocket.app.ui.schedule.CourseDetailTarget
import com.huelpocket.app.ui.theme.UiTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime

/**
 * 「今天」课程时间轴。
 *
 * 一期收尾后不再是独立 Tab，而是嵌入「课表」的日视图：不持有自己的 Scaffold / 顶栏，
 * 由课表 Tab 统一排版（顶栏、日/周切换都在宿主那边）。
 */
@Composable
fun TodayScreen(
    onOpenLogin: () -> Unit,
    onOpenFocus: (() -> Unit)? = null,
    onOpenPrompt: () -> Unit = {},
    onOpenStudyBoard: () -> Unit = {},
    /** 打开「首页布局」弹窗；为 null 时不显示相关入口（旧调用方无需改动） */
    onOpenHomeLayout: (() -> Unit)? = null,
    /** 打开「考试日程」面板；为 null 时隐藏全部入口 */
    onOpenExams: (() -> Unit)? = null,
    vm: TodayViewModel = viewModel(),
    timelineVm: TodayTimelineViewModel = viewModel(),
    boardVm: StudyBoardViewModel = viewModel(),
    /** 专注引擎的宿主：番茄钟 / 随机提示音两张 Bento 卡直接用它的轻量态 */
    focusVm: FocusViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val timeline by timelineVm.state.collectAsStateWithLifecycle()
    val boardState by boardVm.state.collectAsStateWithLifecycle()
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
    /** 快捷开启提示音时撞上已有会话：非 null 就弹对话框让用户选 */
    var promptConflict by remember { mutableStateOf<StartResult.Conflict?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    // 「离下节课还有多久」只跟课程与当前分钟有关，不必每帧重算
    val minutesUntilNext = remember(timeline.entries, timeline.nowMin) {
        minutesUntilNextCourse(timeline.entries, timeline.nowMin)
    }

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
    LaunchedEffect(today) {
        timelineVm.reload()
        boardVm.refreshDay()
    }

    val dockClearance = LocalDockClearance.current
    // 按用户自定义的顺序渲染；隐藏项与「拿不到入口」的模块直接跳过。
    // 专注卡只有在能打开番茄钟时才有意义（旧调用方没传 onOpenFocus 时不算可见模块）。
    val renderable = remember(uiPrefs.visibleHomeModules, onOpenFocus) {
        uiPrefs.visibleHomeModules
            .filterNot { it == HomeModule.FOCUS && onOpenFocus == null }
    }
    val conditionalOnly = remember(renderable) {
        renderable.isNotEmpty() && renderable.all {
            it == HomeModule.CUSTOM_SCHEDULE ||
                it == HomeModule.LAUNDRY_TIMER ||
                it == HomeModule.UPCOMING_EXAMS
        }
    }
    val showConditionalHint = conditionalOnly && timeline.loaded &&
        !(renderable.contains(HomeModule.CUSTOM_SCHEDULE) && timeline.customEntries.isNotEmpty()) &&
        !(renderable.contains(HomeModule.LAUNDRY_TIMER) && laundryHasContent) &&
        !(renderable.contains(HomeModule.UPCOMING_EXAMS) && timeline.upcomingExams.isNotEmpty())

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = UiTokens.Spacing.Lg,
            end = UiTokens.Spacing.Lg,
            top = UiTokens.Spacing.Xs,
            bottom = dockClearance + UiTokens.Spacing.Xs,
        ),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
    ) {
        if (!state.loggedIn) {
            item(key = "login_prompt", contentType = "login_prompt") {
                LoginPromptCard(onOpenLogin)
            }
        }

        if (timeline.loaded) {
            item(key = "next_course_hero", contentType = "next_course_hero") {
                NextCourseHeroCard(
                    entries = timeline.entries,
                    nowMin = timeline.nowMin,
                    courseCount = timeline.courseCount + timeline.todayExamCount,
                    tomorrowFirstCourse = timeline.tomorrowFirstCourse,
                    tomorrowCourseCount = timeline.tomorrowCourseCount,
                    loggedIn = state.loggedIn,
                    onCourseClick = { entry ->
                        if (entry.isExam) {
                            onOpenExams?.invoke()
                        } else {
                            selectedCourse = CourseDetailTarget.fromTimelineEntry(entry)
                        }
                    },
                )
            }
        }

        if (renderable.isEmpty()) {
            // 五个模块全被隐藏：给一张空态卡，避免整页只剩登录提示/白屏
            item(key = "empty_layout", contentType = "empty_layout") {
                HomeLayoutEmptyCard(
                    onManageLayout = onOpenHomeLayout,
                    onResetLayout = {
                        layoutScope.launch { AppGraph.uiPrefsStore.resetHomeLayout() }
                    },
                )
            }
        } else {
            // 只留「条件卡」（今天的日程 / 洗衣倒计时）且当前都没内容时，卡片自身不渲染 ——
            // 补一张温和提示，别让首页看起来像白屏（时间轴加载完成后再判定）
            if (showConditionalHint) {
                item(key = "conditional_only_hint", contentType = "conditional_only_hint") {
                    ConditionalOnlyHintCard(
                        hasScheduleModule = renderable.contains(HomeModule.CUSTOM_SCHEDULE),
                        hasLaundryModule = renderable.contains(HomeModule.LAUNDRY_TIMER),
                        onManageLayout = onOpenHomeLayout,
                    )
                }
            }

            items(
                items = renderable,
                key = { it.name },
                contentType = { it.name },
            ) { module ->
                when (module) {
                    // 番茄钟从 Dock 移除后，入口固定在日视图顶部；
                    // 左「番茄钟」/ 右「随机提示音」对称双卡，点按进页、长按就地开停
                    HomeModule.FOCUS -> onOpenFocus?.let { openFocus ->
                        FocusBentoSlot(
                            focusVm = focusVm,
                            minutesUntilNextCourse = minutesUntilNext,
                            todayFocusSeconds = timeline.focusSeconds,
                            onOpenFocus = openFocus,
                            onOpenPrompt = onOpenPrompt,
                            onPromptConflict = { promptConflict = it },
                            onSessionEnded = { timelineVm.reload() },
                        )
                    }

                    // 学情热力图：默认紧跟专注卡下方 —— 刚专注完就能看到今日格子变深
                    HomeModule.STUDY_HEATMAP -> StudyHeatmapCard(
                        state = boardState,
                        onClick = onOpenStudyBoard,
                    )

                    // 今日安排时间轴：上课 / 考试 / 已完成的专注
                    HomeModule.TODAY_TIMELINE -> TodayTimelineCard(
                        state = timeline,
                        onOpenSchedule = null,
                        notes = courseNotes,
                        onCourseClick = { entry ->
                            if (entry.isExam) {
                                onOpenExams?.invoke()
                            } else {
                                selectedCourse = CourseDetailTarget.fromTimelineEntry(entry)
                            }
                        },
                    )

                    // 今天的日程：自己在课表里加的
                    HomeModule.CUSTOM_SCHEDULE -> TodayCustomScheduleCard(
                        entries = timeline.customEntries,
                        onOpenSchedule = null,
                    )

                    // 洗衣倒计时：纯全自动，没在洗衣服时完全不占位
                    HomeModule.LAUNDRY_TIMER -> LaundryTimerCard()

                    // 近期考试倒计时：有即将到来的考试时自动浮现，无考试完全不占位
                    HomeModule.UPCOMING_EXAMS -> UpcomingExamsCard(
                        exams = timeline.upcomingExams,
                        today = today,
                        onOpenAll = onOpenExams,
                    )
                }
            }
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

    promptConflict?.let { conflict ->
        val (title, message) = when (conflict.currentOwner) {
            PromptOwner.STANDALONE ->
                "已有提示会话在运行" to
                    "现在有一段独立提示音正在跑。替换会先结束它，已经专注过的时间仍然计入记录。"
            PromptOwner.POMODORO ->
                "已有提示会话在运行" to
                    "番茄钟正在使用提示音。替换会结束番茄钟这一段的提示计划，计时本身不受影响。"
        }
        AlertDialog(
            onDismissRequest = { promptConflict = null },
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = {
                TextButton(
                    onClick = {
                        promptConflict = null
                        focusVm.toggleQuickStandalonePrompt(replace = true)
                    },
                ) { Text("替换并开始") }
            },
            dismissButton = {
                TextButton(onClick = { promptConflict = null }) { Text("保持原样") }
            },
        )
    }
}

/** 今日课程已结束（或今日无课）时顶栏 hero 卡片的文案（纯数据，可单测）。 */
internal data class FinishedHeroCopy(
    val tag: String,
    val pill: String,
    val title: String,
    val meta: String,
)

internal fun finishedHeroCopy(
    todayCourseCount: Int,
    tomorrowFirstCourse: TimelineEntry?,
    tomorrowCourseCount: Int,
): FinishedHeroCopy {
    val hasTodayCourses = todayCourseCount > 0
    val title = if (hasTodayCourses) "今日安排已结束" else "今日无安排"
    val pill = when {
        tomorrowFirstCourse != null && tomorrowCourseCount > 0 -> "明日 $tomorrowCourseCount 项"
        tomorrowFirstCourse != null -> "明日有安排"
        hasTodayCourses -> "明日无安排"
        else -> "今日无安排"
    }
    val meta = if (tomorrowFirstCourse != null) {
        val label = if (tomorrowFirstCourse.isExam) "明天考试" else "明天首项"
        "$label ${TodayTimeline.clock(tomorrowFirstCourse.startMin)} · ${tomorrowFirstCourse.title}"
    } else {
        "明天无安排，好好休息"
    }
    return FinishedHeroCopy(
        tag = "今日安排",
        pill = pill,
        title = title,
        meta = meta,
    )
}

/**
 * 课程 hero 卡片的统一三行布局：进行中 / 下一节 / 今日已结束共用同一套留白、字号与行距。
 *
 * 只有进行中（[progress] 非 null）会在最下面多出一条 4dp 进度条，
 * 其余状态高度完全一致，避免顶栏卡片在不同状态之间"跳高"。
 */
@Composable
private fun CourseHeroCardLayout(
    tag: String,
    pill: String,
    title: String,
    meta: String,
    progress: Float?,
    onClick: (() -> Unit)?,
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UiTokens.Spacing.Lg),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tag,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = pill,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .padding(horizontal = UiTokens.Spacing.Sm, vertical = UiTokens.Spacing.Xs),
                )
            }
            Spacer(Modifier.height(UiTokens.Spacing.Sm))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(UiTokens.Spacing.Xs))
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (progress != null) {
                Spacer(Modifier.height(UiTokens.Spacing.Sm))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(UiTokens.Spacing.Xs)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                )
            }
        }
    }
}

@Composable
private fun NextCourseHeroCard(
    entries: List<TimelineEntry>,
    nowMin: Int,
    courseCount: Int,
    tomorrowFirstCourse: TimelineEntry?,
    tomorrowCourseCount: Int,
    loggedIn: Boolean,
    onCourseClick: (TimelineEntry) -> Unit,
) {
    val courses = remember(entries) {
        entries.filter { it.kind == TimelineKind.COURSE }.sortedBy { it.startMin }
    }
    val ongoing = courses.firstOrNull { it.covers(nowMin) }
    val target = ongoing ?: courses.firstOrNull { it.startMin > nowMin }
    if (target == null) {
        // 未登录且今天/明天都没课：不在 LoginPromptCard 下面再挂一张空卡
        if (!loggedIn && courseCount == 0 && tomorrowFirstCourse == null) return
        val copy = finishedHeroCopy(courseCount, tomorrowFirstCourse, tomorrowCourseCount)
        CourseHeroCardLayout(
            tag = copy.tag,
            pill = copy.pill,
            title = copy.title,
            meta = copy.meta,
            progress = null,
            onClick = tomorrowFirstCourse?.let { next -> { onCourseClick(next) } },
        )
        return
    }
    val isOngoing = ongoing != null
    val remainMin = (target.endMin - nowMin).coerceAtLeast(0)
    val waitMin = (target.startMin - nowMin).coerceAtLeast(0)
    val metaLine = buildString {
        append("${TodayTimeline.clock(target.startMin)}–${TodayTimeline.clock(target.endMin)}")
        if (target.subtitle.isNotBlank()) append(" · ${target.subtitle}")
    }
    val progress = if (isOngoing) {
        ((nowMin - target.startMin).toFloat() / target.minutes.coerceAtLeast(1)).coerceIn(0f, 1f)
    } else {
        null
    }

    CourseHeroCardLayout(
        tag = when {
            target.isExam && isOngoing -> "正在考试"
            target.isExam -> "下一场考试"
            isOngoing -> "正在上课"
            else -> "下一项安排"
        },
        pill = when {
            target.isExam && isOngoing -> "还有 ${TodayTimeline.duration(remainMin)}结束"
            target.isExam -> "${TodayTimeline.duration(waitMin)}后开考"
            isOngoing -> "还有 ${TodayTimeline.duration(remainMin)}下课"
            else -> "${TodayTimeline.duration(waitMin)}后开始"
        },
        title = target.title,
        meta = metaLine,
        progress = progress,
        onClick = { onCourseClick(target) },
    )
}

/**
 * 首页极简「近期考试」倒计时卡片（最多展示最近 2 场，无考试时完全隐藏不占位）。
 */
@Composable
private fun UpcomingExamsCard(
    exams: List<ExamItem>,
    today: java.time.LocalDate,
    onOpenAll: (() -> Unit)?,
) {
    if (exams.isEmpty()) return
    val topExams = remember(exams) { exams.take(2) }
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpenAll,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(UiTokens.Spacing.Lg),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "近期考试",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (onOpenAll != null) {
                    Text(
                        text = if (exams.size > 2) "全部 ${exams.size} 场 ›" else "管理 ›",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            topExams.forEachIndexed { idx, exam ->
                if (idx > 0) {
                    androidx.compose.material3.HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                }
                val diff = daysUntilExam(exam, today) ?: 0L
                val countdown = when {
                    diff <= 0L -> "今天"
                    diff == 1L -> "明天"
                    else -> "${diff}天"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                ) {
                    Text(
                        text = countdown,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = exam.courseName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = buildList {
                            val shortDate = exam.examDate.removePrefix("${today.year}-")
                            add("$shortDate ${exam.startTime}-${exam.endTime}")
                            exam.locationSummary().takeIf { it.isNotBlank() }?.let(::add)
                        }.joinToString(" · ")
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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
        Column(
            Modifier.padding(UiTokens.Spacing.Lg),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Text("已隐藏全部首页模块", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "你可以重新开启需要的卡片，或一键恢复默认布局",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm)) {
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
        Column(
            Modifier.padding(UiTokens.Spacing.Lg),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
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
        shape = RoundedCornerShape(UiTokens.Radius.CardOuter),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(UiTokens.Spacing.Lg),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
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
