package com.huelpocket.app.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.core.ScheduleText
import com.huelpocket.app.data.prefs.CourseNoteStore
import com.huelpocket.app.data.prefs.ExamItem
import com.huelpocket.app.data.repo.ScheduleRepository
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.Session
import com.huelpocket.app.ui.schedule.CourseDetailTarget
import com.huelpocket.app.ui.theme.UiTokens
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 同 [runCatching]，但**不吞掉 [kotlinx.coroutines.CancellationException]**：
 * 协程取消必须向上传播，否则 `loadJob?.cancel()` 失效，旧的一轮会把新状态覆盖回去。
 */
private inline fun <T> runCatchingCancellable(fallback: T, block: () -> T): T = try {
    block()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Throwable) {
    fallback
}

/** 时间轴展示专注记录时的过滤规则：过滤时长不足 1 分钟（< 60s）且未完成（已中断）的误触/测试碎片。 */
internal fun shouldShowFocusOnTimeline(record: com.huelpocket.app.domain.FocusRecord): Boolean =
    record.completed || record.actualSeconds >= 60

/** 「今天」时间轴的界面状态 */
@androidx.compose.runtime.Immutable
data class TodayTimelineUi(
    val loaded: Boolean = false,
    /** 当前是学期第几周（拿不到就是 null） */
    val week: Int? = null,
    /** 当前教学周完整描述：第 X 周 / 距开学 X 天 / 假期中（供副标题行展示） */
    val weekLabel: String = "",
    /** 顶栏右侧胶囊专用短标签：第 X 周 / 未开学 / 假期中（永不挤压左侧日期） */
    val weekPillLabel: String = "",
    val weekPhase: com.huelpocket.app.core.HuelSemester.Phase = com.huelpocket.app.core.HuelSemester.Phase.UNKNOWN,
    val dateText: String = "",
    val entries: List<TimelineEntry> = emptyList(),
    /** 现在时刻（当天第几分钟），用来画"现在"那条线、并高亮进行中的一段 */
    val nowMin: Int = 0,
    val courseCount: Int = 0,
    /** 今天累计专注秒数（只算 FOCUS 段） */
    val focusSeconds: Int = 0,
    /** 今天完成的番茄数 */
    val focusCount: Int = 0,
    /** "下一节 14:00《…》· 40 分钟后" 这类提示 */
    val nextHint: String? = null,
    /** 明天的首节课（没有课就是 null）：顶栏 hero 卡片据此回答"那我下节课是啥" */
    val tomorrowFirstCourse: TimelineEntry? = null,
    /** 明天共有几节课（0 表示明天无课） */
    val tomorrowCourseCount: Int = 0,
    /** 今天**自己加的**日程（课表里的自定义日程），单独列一张卡，不和教务课程混在一起 */
    val customEntries: List<TimelineEntry> = emptyList(),
    /** 本学期近期即将到来的考试（含今天，供首页「近期考试」倒计时卡展示） */
    val upcomingExams: List<ExamItem> = emptyList(),
    /** 今天的考试场数 */
    val todayExamCount: Int = 0,
)

class TodayTimelineViewModel : ViewModel() {

    private val scheduleRepo: ScheduleRepository = AppGraph.scheduleRepository

    private val _state = MutableStateFlow(TodayTimelineUi())
    val state: StateFlow<TodayTimelineUi> = _state.asStateFlow()

    /** 最近一次加载出的当日课程列表，供前景整分 ticker 轻量刷新 nowMin / nextHint */
    private var cachedCourses: List<TimelineEntry> = emptyList()

    /** 正在跑的加载任务：reload() 频繁触发时先取消上一轮，避免并发查库互相覆盖状态 */
    private var loadJob: Job? = null

    init {
        reload()
    }

    /** 从课表/专注页切回来时调用 —— 时间轴是会变的 */
    fun reload() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch { load() }
    }

    /** 前景整分对齐刷新：仅更新当前分钟与下一节/进行中提示，不重复查库 */
    fun refreshNowTick() {
        val current = _state.value
        if (!current.loaded) return
        val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
        if (current.nowMin == nowMin) return
        _state.value = current.copy(
            nowMin = nowMin,
            nextHint = nextHint(cachedCourses, nowMin),
        )
    }

    private suspend fun load() {
        val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val naturalDayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val naturalDayEnd = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        // 本科 + 研究生统一口径：研究生账号没有学期行，也要能看到今天的课
        val sessions = runCatchingCancellable(emptyList<Session>()) {
            com.huelpocket.app.data.repo.TodayTimetable
                .sessionsOn(scheduleRepo, AppGraph.uiPrefsStore, today)
        }
        val periods = AppGraph.periodSettingsStore.periods()

        // 时间轴专注记录严格按自然日 [today 00:00, tomorrow 00:00) 截断，
        // 避免凌晨 00:00–03:59 把昨天的专注投影到今天时间轴上（保留跨零点延续到今天的尾部片段）。
        val queryFrom = naturalDayStart - 6 * 3_600_000L
        val records = runCatchingCancellable(emptyList<com.huelpocket.app.domain.FocusRecord>()) {
            AppGraph.focusRepository.recordsSince(queryFrom)
        }
            .filter { record ->
                // 正在进行中的会话（endedAt = 0）及 0 秒空记录不投影到时间轴，避免显示 1 分钟「— · 中断」假块
                if (record.phase != Phase.FOCUS || record.endedAt <= 0L || record.actualSeconds <= 0) {
                    return@filter false
                }
                val endMs = maxOf(record.endedAt, record.startedAt + record.actualSeconds * 1_000L)
                endMs > naturalDayStart && record.startedAt < naturalDayEnd
            }

        // 每门课今天已经专注了多少（番茄钟计时时会把课程写进 contextRef）
        val focusByRef = records.filter { it.contextRef.isNotBlank() }
            .groupBy { it.contextRef }
            .mapValues { (_, list) -> list.sumOf { it.actualSeconds } }

        val activeSemesterId = runCatchingCancellable(null as Int?) {
            scheduleRepo.currentSemester()?.id
        }
        val upcomingExams = runCatchingCancellable(emptyList<ExamItem>()) {
            AppGraph.examScheduleStore.upcoming(activeSemesterId, today)
        }
        val todayIso = today.toString()
        val todayExamEntries = upcomingExams
            .filter { it.examDate == todayIso }
            .mapNotNull(::examEntry)

        val courseEntries = (
            sessions.mapNotNull { session -> courseEntry(session, periods, session.semesterId, focusByRef) } +
                todayExamEntries
            ).sortedBy { it.startMin }
        cachedCourses = courseEntries
        val customEntries = sessions
            .filter { it.source == ScheduleRepository.SOURCE_CUSTOM }
            .mapNotNull { session -> courseEntry(session, periods, session.semesterId, focusByRef) }
            .sortedBy { it.startMin }
        val focusEntries = records
            .filter(::shouldShowFocusOnTimeline)
            .map { record -> focusEntry(record, naturalDayStart, naturalDayEnd) }
            .filter { it.endMin > it.startMin }
            .sortedBy { it.startMin }

        val tomorrowIso = today.plusDays(1).toString()
        val tomorrowExamEntries = upcomingExams
            .filter { it.examDate == tomorrowIso }
            .mapNotNull(::examEntry)
        val tomorrowEntries = (
            runCatchingCancellable(emptyList<TimelineEntry>()) {
                com.huelpocket.app.data.repo.TodayTimetable
                    .sessionsOn(scheduleRepo, AppGraph.uiPrefsStore, today.plusDays(1))
                    .mapNotNull { courseEntry(it, periods, null, emptyMap()) }
            } + tomorrowExamEntries
            ).sortedBy { it.startMin }

        val weekStatus = com.huelpocket.app.data.repo.TodayTimetable
            .weekStatus(
                repo = scheduleRepo,
                prefs = AppGraph.uiPrefsStore,
                date = today,
                examStore = AppGraph.examScheduleStore,
            )
        currentCoroutineContext().ensureActive()
        _state.value = TodayTimelineUi(
            loaded = true,
            week = weekStatus.displayWeek,
            weekLabel = weekStatus.label,
            weekPillLabel = weekStatus.pillLabel,
            weekPhase = weekStatus.phase,
            dateText = DATE_FMT.format(today),
            entries = TodayTimeline.build(courseEntries, focusEntries)
                .filter { it.kind != TimelineKind.GAP },
            nowMin = nowMin,
            courseCount = sessions.size,
            focusSeconds = records.sumOf { it.actualSeconds },
            focusCount = records.count { it.completed },
            nextHint = nextHint(courseEntries, nowMin),
            tomorrowFirstCourse = tomorrowEntries.firstOrNull(),
            tomorrowCourseCount = tomorrowEntries.size,
            customEntries = customEntries,
            upcomingExams = upcomingExams,
            todayExamCount = todayExamEntries.size,
        )
    }

    private fun examEntry(exam: ExamItem): TimelineEntry? {
        val start = exam.parsedStartTime() ?: return null
        val end = exam.parsedEndTime() ?: start.plusHours(2)
        val startMin = start.hour * 60 + start.minute
        val endMin = (end.hour * 60 + end.minute).coerceAtLeast(startMin + 30)
        val loc = exam.locationSummary()
        return TimelineEntry(
            kind = TimelineKind.COURSE,
            startMin = startMin,
            endMin = endMin,
            title = exam.courseName,
            subtitle = if (loc.isNotBlank()) "考试 · $loc" else "考试",
            fullRoom = loc.takeIf { it.isNotBlank() },
            timeDetail = "考试 · ${exam.startTime}-${exam.endTime}",
            isExam = true,
        )
    }

    private fun courseEntry(
        session: Session,
        periods: List<com.huelpocket.app.domain.Period>,
        semesterId: Int?,
        focusByRef: Map<String, Int>,
    ): TimelineEntry? {
        val startPeriod = periods.firstOrNull { it.indexNo == session.startUnit }
        val endPeriod = periods.firstOrNull { it.indexNo == session.endUnit }
        val start = TodayTimeline.minuteOfDay(startPeriod?.startText ?: session.startTime) ?: return null
        val end = TodayTimeline.minuteOfDay(endPeriod?.endText ?: session.endTime) ?: (start + 45)
        val ref = semesterId?.let {
            "course:${ScheduleRepository.courseKeyOf(it, session.courseCode)}"
        }
        return TimelineEntry(
            kind = TimelineKind.COURSE,
            startMin = start,
            endMin = end,
            title = session.courseName,
            // 老师不进时间轴（点开课程详情能看到）；地点统一规整成"南2 206"
            subtitle = ScheduleText.tidyPlace(session.roomText ?: session.campusText).orEmpty(),
            colorArgb = null,
            focusSeconds = ref?.let { focusByRef[it] } ?: 0,
            noteKey = CourseNoteStore.keyOf(session),
            fullRoom = CourseDetailTarget.fullRoomOf(session),
            timeDetail = CourseDetailTarget.timeLabelOf(session, periods),
            teacherName = session.teacherName?.takeIf { it.isNotBlank() },
        )
    }

    private fun focusEntry(
        record: com.huelpocket.app.domain.FocusRecord,
        dayStartMs: Long,
        dayEndMs: Long,
    ): TimelineEntry {
        val rawEndMs = maxOf(record.endedAt, record.startedAt + record.actualSeconds * 1_000L)
        val clippedStartMs = record.startedAt.coerceIn(dayStartMs, dayEndMs)
        val clippedEndMs = rawEndMs.coerceIn(clippedStartMs, dayEndMs)
        val start = ((clippedStartMs - dayStartMs) / 60_000L).toInt().coerceIn(0, 1439)
        val rawEnd = ((clippedEndMs - dayStartMs) / 60_000L).toInt().coerceIn(0, 1440)
        // 极短专注或取整相等时至少保留 1 分钟可视长度，并夹在 1440（次日 00:00）内
        val end = if (rawEnd <= start) minOf(1440, start + (record.actualSeconds / 60).coerceAtLeast(1)) else rawEnd
        return TimelineEntry(
            kind = TimelineKind.FOCUS,
            startMin = start,
            endMin = end,
            title = record.tagName.ifBlank { "专注" },
            subtitle = FocusStats.humanDuration(record.actualSeconds) +
                when {
                    record.completed -> ""
                    // 随机提示音本来就不是番茄，标"中断"会让用户以为自己搞砸了
                    record.contextRef == com.huelpocket.app.focus.PromptEngine.CONTEXT_REF_PROMPT -> ""
                    else -> " · 中断"
                },
        )
    }

    /** "正在上《…》· 还有 32 分钟下课" / "下一节 14:00《…》· 40 分钟后" */
    private fun nextHint(courses: List<TimelineEntry>, nowMin: Int): String? {
        courses.firstOrNull { it.covers(nowMin) }?.let { ongoing ->
            return "正在上《${ongoing.title}》· 还有 " +
                "${TodayTimeline.duration(ongoing.endMin - nowMin)}下课"
        }
        val next = courses.filter { it.startMin > nowMin }.minByOrNull { it.startMin }
        if (next != null) {
            val wait = next.startMin - nowMin
            val gapText = if (wait < 60) "$wait 分钟" else TodayTimeline.duration(wait)
            // 以前这里还会补一句「够一个番茄」——属于替用户做决定的多余提示，去掉
            return "下一节 ${TodayTimeline.clock(next.startMin)}《${next.title}》· ${gapText}后"
        }
        return if (courses.isEmpty()) null else "今天的课已上完"
    }

    private companion object {
        // 短格式「11/28 周六」：标题行右侧只有约 210dp（见下方注释），
        // 「11 月 28 日 星期六」在 1.3× 字号就要占 ~157dp、1.6× 逼近 194dp，
        // 再加箭头图标就会被挤成两行。短格式 1.0× 只有 ~70dp，任何字号都放得下。
        val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d EEE", Locale.CHINA)
    }
}

/**
 * 「今天」页的时间轴卡片：把**上课 / 已完成的专注**画在同一根轴上。点一下跳到课表。
 *
 * 刻意不画"课间空档"那一行（见 `load()` 里的说明）：今天页只该回答
 * "我今天有什么课、已经专注了什么"，不替用户安排空档怎么用。
 */
@Composable
fun TodayTimelineCard(
    state: TodayTimelineUi,
    onOpenSchedule: (() -> Unit)?,
    modifier: Modifier = Modifier,
    notes: Map<String, String> = emptyMap(),
    onCourseClick: ((TimelineEntry) -> Unit)? = null,
) {
    // 嵌入模式（课表 Tab）下没有独立「今天」页可跳：整卡不可点；
    // 右侧箭头改为打开完整时间轴抽屉，仍然是一个点了就有反应的入口。
    var showFullTimelineSheet by remember { mutableStateOf(false) }
    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onOpenSchedule != null) {
                    Modifier.clickable(onClick = onOpenSchedule)
                } else {
                    Modifier
                },
            ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val finishedCourseCount = remember(state.entries, state.nowMin) {
                state.entries.count { it.kind == TimelineKind.COURSE && it.endMin <= state.nowMin }
            }
            val totalScheduleCount = state.courseCount + state.todayExamCount
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.CalendarMonth,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(UiTokens.Size.IconSm),
                )
                Spacer(Modifier.width(UiTokens.Spacing.Sm))
                Text(
                    text = "今日安排",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.weight(1f))
                if (onOpenSchedule != null) {
                    if (totalScheduleCount > 0) {
                        Text(
                            text = "$finishedCourseCount / $totalScheduleCount 已结束",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(UiTokens.Size.IconSm),
                    )
                } else if (state.loaded && state.entries.isNotEmpty()) {
                    // 计数与箭头整体可点，嵌套圆角严格遵循外卡 24dp - 内边距 16dp = 8dp 同心圆角
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                            .clickable { showFullTimelineSheet = true }
                            .padding(horizontal = UiTokens.Spacing.Sm, vertical = UiTokens.Spacing.Xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                    ) {
                        if (totalScheduleCount > 0) {
                            Text(
                                text = "$finishedCourseCount / $totalScheduleCount 已结束",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "展开完整时间轴",
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(UiTokens.Size.IconSm),
                        )
                    }
                }
            }

            if (!state.loaded) {
                Text(
                    text = "读取中…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (state.entries.isEmpty()) {
                Text(
                    text = "今天没有课，也没有专注记录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                HorizontalDivider(Modifier.padding(top = UiTokens.Spacing.Xs))
                TimelineList(state = state, notes = notes, onCourseClick = onCourseClick)
            }
        }
    }

    if (showFullTimelineSheet) {
        FullTimelineSheet(
            state = state,
            notes = notes,
            onCourseClick = onCourseClick,
            onDismiss = { showFullTimelineSheet = false },
        )
    }
}

@Composable
private fun TimelineList(
    state: TodayTimelineUi,
    notes: Map<String, String>,
    onCourseClick: ((TimelineEntry) -> Unit)?,
) {
    val items = remember(state.entries, state.nowMin) {
        TodayTimeline.buildRenderItems(state.entries, state.nowMin)
    }
    // 首页只露固定 3 条（锚在「现在」附近），不再内滑：
    // 想回看整天就点右上角 › 打开完整抽屉，滚动只发生在抽屉里。
    val visibleItems = remember(items) { TodayTimeline.compactSlice(items) }
    val hasOngoingCourse = items.any {
        it is TimelineRenderItem.EntryItem && it.entry.kind == TimelineKind.COURSE && it.ongoing
    }
    val nextCourseEntry = if (hasOngoingCourse) {
        null
    } else {
        items.asSequence()
            .filterIsInstance<TimelineRenderItem.EntryItem>()
            .map { it.entry }
            .firstOrNull { it.kind == TimelineKind.COURSE && it.startMin > state.nowMin }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = UiTokens.Spacing.Sm),
    ) {
        visibleItems.forEach { item ->
            TimelineItemNode(
                item = item,
                nowMin = state.nowMin,
                nextCourseEntry = nextCourseEntry,
                notes = notes,
                onCourseClick = onCourseClick,
            )
        }
    }
}

/**
 * 完整时间轴抽屉：卡片内只露出「现在」附近几条，想回看整天就来这里。
 *
 * 点课程会先关抽屉再回调，避免两个 ModalBottomSheet 叠在一起。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullTimelineSheet(
    state: TodayTimelineUi,
    notes: Map<String, String>,
    onCourseClick: ((TimelineEntry) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val items = remember(state.entries, state.nowMin) {
        TodayTimeline.buildRenderItems(state.entries, state.nowMin)
    }
    val finishedCourseCount = remember(state.entries, state.nowMin) {
        state.entries.count { it.kind == TimelineKind.COURSE && it.endMin <= state.nowMin }
    }
    val hasOngoingCourse = items.any {
        it is TimelineRenderItem.EntryItem && it.entry.kind == TimelineKind.COURSE && it.ongoing
    }
    val nextCourseEntry = if (hasOngoingCourse) {
        null
    } else {
        items.asSequence()
            .filterIsInstance<TimelineRenderItem.EntryItem>()
            .map { it.entry }
            .firstOrNull { it.kind == TimelineKind.COURSE && it.startMin > state.nowMin }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.CalendarMonth,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(UiTokens.Size.IconSm),
            )
            Spacer(Modifier.width(UiTokens.Spacing.Sm))
            Text(
                text = "今日安排",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                if (state.dateText.isNotBlank()) {
                    Text(
                        text = state.dateText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                val totalSheetCount = state.courseCount + state.todayExamCount
                if (totalSheetCount > 0) {
                    Text(
                        text = "$finishedCourseCount / $totalSheetCount 已结束",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        HorizontalDivider(
            Modifier.padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Md),
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = UiTokens.Spacing.Lg,
                end = UiTokens.Spacing.Lg,
                top = UiTokens.Spacing.Xs,
                bottom = UiTokens.Spacing.Xl,
            ),
        ) {
            itemsIndexed(
                items = items,
                key = { index, item ->
                    when (item) {
                        is TimelineRenderItem.NowIndicatorItem -> "now"
                        is TimelineRenderItem.EntryItem ->
                            "${item.entry.kind.name}_${item.entry.startMin}_${item.entry.endMin}_${item.entry.title}_$index"
                    }
                },
                contentType = { _, item ->
                    when (item) {
                        is TimelineRenderItem.NowIndicatorItem -> "now"
                        is TimelineRenderItem.EntryItem -> item.entry.kind.name
                    }
                },
            ) { _, item ->
                TimelineItemNode(
                    item = item,
                    nowMin = state.nowMin,
                    nextCourseEntry = nextCourseEntry,
                    notes = notes,
                    onCourseClick = if (onCourseClick == null) {
                        null
                    } else {
                        { entry ->
                            onDismiss()
                            onCourseClick(entry)
                        }
                    },
                )
            }
        }
    }
}

/** 单个时间轴节点：卡片内与完整抽屉共用同一套渲染逻辑。 */
@Composable
private fun TimelineItemNode(
    item: TimelineRenderItem,
    nowMin: Int,
    nextCourseEntry: TimelineEntry?,
    notes: Map<String, String>,
    onCourseClick: ((TimelineEntry) -> Unit)?,
) {
    when (item) {
        is TimelineRenderItem.NowIndicatorItem -> NowRow(item)
        is TimelineRenderItem.EntryItem -> {
            val note = item.entry.noteKey?.let { notes[it] }
            val clickable = if (item.entry.kind == TimelineKind.COURSE && onCourseClick != null) {
                { onCourseClick(item.entry) }
            } else {
                null
            }
            TimelineRow(
                item = item,
                nowMin = nowMin,
                isNextCourse = nextCourseEntry === item.entry,
                note = note,
                onClick = clickable,
            )
        }
    }
}

/**
 * 左栏宽度：容纳 "19:24–19:25" 11 个字符（labelSmall 12sp → 84dp）。
 *
 * ⚠️ 不能写成常量：时间栏是**每行各自一个** Row 里的固定宽度，用来让各行时间右对齐。
 * 字体放大到 1.3× 后 11 个字符就不止 84dp 了，会被直接裁成 "08:22–09:5"。
 * 按字号等比缩放（12sp → 84dp 即 7×）才能在任何字号下都不截断。
 */
@Composable
private fun timeColWidth(): Dp = with(LocalDensity.current) {
    (MaterialTheme.typography.labelSmall.fontSize.toDp() * 7f).coerceAtLeast(84.dp)
}

/** 节点圆心距行顶偏移量：与右侧首行标题垂直中心对齐，确保首尾连线严丝合缝且不出头 */
private val DOT_CENTER_Y = 10.5.dp

/** 公共时间轴轨道：按 connectTop / connectBottom 精确连接圆心到上下边界。 */
@Composable
private fun TimelineRail(
    connectTop: Boolean,
    connectBottom: Boolean,
    dotColor: Color,
    dotRadiusDp: Dp,
    ongoing: Boolean,
    hollow: Boolean = false,
) {
    val railColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    val surfaceColor = MaterialTheme.colorScheme.surface
    Canvas(Modifier.width(16.dp).fillMaxHeight()) {
        val centerX = size.width / 2f
        val dotCenterY = DOT_CENTER_Y.toPx().coerceAtMost(size.height / 2f)
        val strokeWidth = 2.dp.toPx()
        if (connectTop) {
            drawLine(
                color = railColor,
                start = Offset(centerX, 0f),
                end = Offset(centerX, dotCenterY),
                strokeWidth = strokeWidth,
            )
        }
        if (connectBottom) {
            drawLine(
                color = railColor,
                start = Offset(centerX, dotCenterY),
                end = Offset(centerX, size.height),
                strokeWidth = strokeWidth,
            )
        }
        val radiusPx = dotRadiusDp.toPx()
        if (ongoing) {
            drawCircle(
                color = dotColor.copy(alpha = 0.20f),
                radius = radiusPx + 3.dp.toPx(),
                center = Offset(centerX, dotCenterY),
            )
        }
        if (hollow) {
            // 已结束节点：镂空圆环，区分已完成与未发生日程
            drawCircle(
                color = surfaceColor,
                radius = radiusPx,
                center = Offset(centerX, dotCenterY),
            )
            drawCircle(
                color = dotColor.copy(alpha = 0.72f),
                radius = radiusPx,
                center = Offset(centerX, dotCenterY),
                style = Stroke(width = 2.dp.toPx()),
            )
        } else {
            drawCircle(
                color = dotColor,
                radius = radiusPx,
                center = Offset(centerX, dotCenterY),
            )
            drawCircle(
                color = surfaceColor,
                radius = radiusPx + 0.75.dp.toPx(),
                center = Offset(centerX, dotCenterY),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
    }
}

/**
 * RGB → HSL（`h` 在 0f..360f，`s`/`l` 在 0f..1f）。
 *
 * 纯 Kotlin/Compose Color 数学，不依赖 Android Context，也不引入 OKLCH：
 * 「现在」节点的强调色只需要一个可预测、可单测的色相旋转，HSL 足够且可读。
 */
private fun rgbToHsl(color: Color): Triple<Float, Float, Float> {
    val r = color.red
    val g = color.green
    val b = color.blue
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    val light = (maxC + minC) / 2f
    if (delta <= 1e-6f) return Triple(0f, 0f, light)
    val denom = if (light > 0.5f) (2f - maxC - minC) else (maxC + minC)
    val sat = if (denom <= 1e-6f) 0f else (delta / denom).coerceIn(0f, 1f)
    val rawHue = when (maxC) {
        r -> 60f * (((g - b) / delta) % 6f)
        g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    return Triple(((rawHue % 360f) + 360f) % 360f, sat, light.coerceIn(0f, 1f))
}

/** HSL → [Color]（alpha 恒为 1）。 */
private fun hslToColor(hue: Float, sat: Float, light: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    val s = sat.coerceIn(0f, 1f)
    val l = light.coerceIn(0f, 1f)
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
    val m = l - c / 2f
    val rgb = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(rgb.first + m, rgb.second + m, rgb.third + m, 1f)
}

/** WCAG 相对对比度（1f..21f）。 */
private fun contrastRatio(a: Color, b: Color): Float {
    val l1 = max(a.luminance(), b.luminance())
    val l2 = min(a.luminance(), b.luminance())
    return (l1 + 0.05f) / (l2 + 0.05f)
}

/**
 * 解出「现在」节点/文字用的强调色：
 * 1. 优先用 [tertiary]（当它和 [primary] 色相拉开足够远时）；
 * 2. 否则把 [primary] 色相旋转 150°（避免旋转到正红区），得到明显可辨的邻近色；
 * 3. 主色为无彩色（如中性灰主题）时用琥珀赭石；
 * 4. 最后只调节明度，保证与 [surface] 的 WCAG AA 对比度 ≥ 4.5:1。
 */
internal fun resolveNowAccentColor(primary: Color, tertiary: Color, surface: Color): Color {
    val (pHue, pSat, _) = rgbToHsl(primary)
    val (tHue, tSat, tLight) = rgbToHsl(tertiary)
    val isDark = surface.luminance() < 0.5f

    var hue: Float
    var sat: Float
    var light: Float
    if (pSat < 0.08f) {
        if (tSat >= 0.12f) {
            hue = tHue
            sat = tSat
            light = tLight
        } else {
            hue = 28f
            sat = 0.56f
            light = if (isDark) 0.68f else 0.38f
        }
    } else {
        val hueDiff = min(abs(tHue - pHue), 360f - abs(tHue - pHue))
        if (tSat >= 0.12f && hueDiff >= 45f) {
            hue = tHue
            sat = tSat
            light = tLight
        } else {
            val rawShift = (pHue + 150f) % 360f
            hue = if (rawShift >= 340f || rawShift < 18f) 32f else rawShift
            sat = pSat.coerceIn(0.42f, 0.62f)
            light = if (isDark) 0.70f else 0.38f
        }
    }

    var color = hslToColor(hue, sat, light)
    while (contrastRatio(color, surface) < 4.5f) {
        if (isDark) {
            if (light >= 0.90f) break
            light = (light + 0.01f).coerceAtMost(0.90f)
        } else {
            if (light <= 0.12f) break
            light = (light - 0.01f).coerceAtLeast(0.12f)
        }
        color = hslToColor(hue, sat, light)
    }
    return color
}

/** 「现在 HH:mm」独立指示行（仅在非上课时段 / 课间空隙出现，保持竖轴不断裂）。 */
@Composable
private fun NowRow(item: TimelineRenderItem.NowIndicatorItem) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val surface = MaterialTheme.colorScheme.surface
    val accentColor = remember(primary, tertiary, surface) {
        resolveNowAccentColor(primary, tertiary, surface)
    }
    val bottomPad = if (item.connectBottom) {
        TodayTimeline.gapDpValue(item.gapAfterMinutes).dp
    } else {
        2.dp
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(
            modifier = Modifier.width(timeColWidth()).padding(top = 2.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                text = TodayTimeline.clock(item.nowMin),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = accentColor,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.width(8.dp))
        TimelineRail(
            connectTop = item.connectTop,
            connectBottom = item.connectBottom,
            dotColor = accentColor,
            dotRadiusDp = 4.5.dp,
            ongoing = true,
        )
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = bottomPad),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = "现在",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(accentColor.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun TimelineRow(
    item: TimelineRenderItem.EntryItem,
    nowMin: Int,
    isNextCourse: Boolean,
    note: String?,
    onClick: (() -> Unit)?,
) {
    val entry = item.entry
    val ongoing = item.ongoing
    val finished = !ongoing && entry.endMin <= nowMin
    val highlighted = ongoing || isNextCourse
    val dotColor = when {
        finished -> MaterialTheme.colorScheme.outline
        entry.kind == TimelineKind.COURSE -> MaterialTheme.colorScheme.primary
        entry.kind == TimelineKind.FOCUS -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val titleColor = when {
        highlighted -> MaterialTheme.colorScheme.primary
        entry.kind == TimelineKind.GAP -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    val bottomPad = if (item.connectBottom) {
        (TodayTimeline.durationExtraDpValue(entry.minutes) + TodayTimeline.gapDpValue(item.gapAfterMinutes)).dp
    } else {
        2.dp
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .alpha(if (finished) 0.62f else 1f)
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
    ) {
        // 左：时间栏（一行区间，比上下两行省一半高度；1 分钟事件不再比 30 分钟事件更占地方）
        Column(
            modifier = Modifier.width(timeColWidth()).padding(top = 2.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                // en dash U+2013：等宽数字下 '-' 太窄，会和两侧时间粘成一片
                text = "${TodayTimeline.clock(entry.startMin)}–${TodayTimeline.clock(entry.endMin)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.width(8.dp))
        // 中：竖轴 + 圆点（fillMaxHeight 与 Row IntrinsicSize.Min 配合保证竖线严丝合缝）
        TimelineRail(
            connectTop = item.connectTop,
            connectBottom = item.connectBottom,
            dotColor = dotColor,
            dotRadiusDp = if (highlighted) 5.5.dp else 4.5.dp,
            ongoing = highlighted,
            hollow = finished,
        )
        Spacer(Modifier.width(8.dp))
        // 右：内容（进行中 / 下一节加浅底高亮框与左侧主色竖条，其余节点维持紧凑排布）
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = bottomPad),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (highlighted) {
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        } else {
                            Modifier
                        },
                    )
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (highlighted) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = entryTitle(entry),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = when {
                                highlighted -> FontWeight.SemiBold
                                entry.kind == TimelineKind.GAP -> FontWeight.Normal
                                else -> FontWeight.Medium
                            },
                            textDecoration = if (finished) TextDecoration.LineThrough else null,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (ongoing || isNextCourse) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (ongoing) "进行中" else "下一节",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .background(
                                        MaterialTheme.colorScheme.primaryContainer,
                                        RoundedCornerShape(999.dp),
                                    )
                                    .padding(horizontal = 7.dp, vertical = 1.dp),
                            )
                        }
                    }
                    entrySubtitle(entry)?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (entry.kind == TimelineKind.COURSE && entry.focusSeconds > 0) {
                        Text(
                            text = "已专注 ${FocusStats.humanDuration(entry.focusSeconds)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    if (!note.isNullOrBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.EditNote,
                                contentDescription = "课程备注",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = note,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun entryTitle(entry: TimelineEntry): String = entry.title
private fun entrySubtitle(entry: TimelineEntry): String? =
    entry.subtitle.takeIf { it.isNotBlank() }
