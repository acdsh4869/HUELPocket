package com.huelpocket.app.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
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
import com.huelpocket.app.data.repo.ScheduleRepository
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.Session
import com.huelpocket.app.ui.schedule.CourseDetailTarget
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

/** 「今天」时间轴的界面状态 */
data class TodayTimelineUi(
    val loaded: Boolean = false,
    /** 当前是学期第几周（拿不到就是 null） */
    val week: Int? = null,
    /** 当前教学周状态文案：第 X 周 / 距开学还有 X 天 / 假期中 */
    val weekLabel: String = "",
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
    /** 今天一节课也没有时："明天 08:00《…》" —— 空态也能回答"那我下节课是啥" */
    val tomorrowHint: String? = null,
    /** 有课日子的脚注："明天 3 节 · 第一节 08:00《…》" */
    val tomorrowSummary: String? = null,
    /** 今天**自己加的**日程（课表里的自定义日程），单独列一张卡，不和教务课程混在一起 */
    val customEntries: List<TimelineEntry> = emptyList(),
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

        val courseEntries = sessions
            .mapNotNull { session -> courseEntry(session, periods, session.semesterId, focusByRef) }
            .sortedBy { it.startMin }
        cachedCourses = courseEntries
        val customEntries = sessions
            .filter { it.source == ScheduleRepository.SOURCE_CUSTOM }
            .mapNotNull { session -> courseEntry(session, periods, session.semesterId, focusByRef) }
            .sortedBy { it.startMin }
        val focusEntries = records
            .map { record -> focusEntry(record, naturalDayStart, naturalDayEnd) }
            .filter { it.endMin > it.startMin }
            .sortedBy { it.startMin }

        // 明天的课概览：没课的空态给"明天第一节"，有课的日子给"明天 N 节"脚注
        val tomorrowEntries = runCatchingCancellable(emptyList<TimelineEntry>()) {
            com.huelpocket.app.data.repo.TodayTimetable
                .sessionsOn(scheduleRepo, AppGraph.uiPrefsStore, today.plusDays(1))
                .mapNotNull { courseEntry(it, periods, null, emptyMap()) }
                .sortedBy { it.startMin }
        }
        val tomorrowHint = if (courseEntries.isEmpty()) {
            tomorrowEntries.firstOrNull()
                ?.let { "明天 ${TodayTimeline.clock(it.startMin)}《${it.title}》" }
        } else {
            null
        }
        val tomorrowSummary = if (courseEntries.isNotEmpty()) {
            tomorrowEntries.takeIf { it.isNotEmpty() }?.let { list ->
                "明天 ${list.size} 节 · 第一节 ${TodayTimeline.clock(list.first().startMin)}《${list.first().title}》"
            }
        } else {
            null
        }

        val weekStatus = com.huelpocket.app.data.repo.TodayTimetable
            .weekStatus(scheduleRepo, AppGraph.uiPrefsStore, today)
        currentCoroutineContext().ensureActive()
        _state.value = TodayTimelineUi(
            loaded = true,
            week = weekStatus.displayWeek,
            weekLabel = weekStatus.label,
            dateText = DATE_FMT.format(today),
            // 只画**真实发生的事**：课 / 自己加的日程 / 已完成的专注。
            //
            // 课与课之间的"空档"不再画（用户明确说「空档 30 分钟 / 可以塞一个专注」这类
            // 提示是噪音，今天页只该显示课和日程）。空档本身仍在 TodayTimeline.build 里算、
            // 也仍有单测 —— 以后要做"课间可用时间"直接取用即可，这里只是不渲染。
            entries = TodayTimeline.build(courseEntries, focusEntries)
                .filter { it.kind != TimelineKind.GAP },
            nowMin = nowMin,
            courseCount = sessions.size,
            focusSeconds = records.sumOf { it.actualSeconds },
            focusCount = records.count { it.completed },
            nextHint = nextHint(courseEntries, nowMin),
            tomorrowHint = tomorrowHint,
            tomorrowSummary = tomorrowSummary,
            customEntries = customEntries,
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
    // 嵌入模式（课表 Tab）下没有独立「今天」页可跳：整卡不可点、不渲染右侧箭头，
    // 避免暗示一个点了没反应的二级页面。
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.CalendarMonth,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "今天",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    softWrap = false,
                )
                // 学期状态不再挤在标题行：它与日期都是「可长可短」的文案，并排时
                // 任一侧变长就把另一侧挤成两行（真机「未设置开学日期 / 11 月 28 日 星期六」
                // 双双折行就是这么来的）。日期独占右端、只许一行，状态下沉成第二行小字。
                Spacer(Modifier.weight(1f))
                if (state.dateText.isNotEmpty()) {
                    Text(
                        text = state.dateText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onOpenSchedule != null) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                    )
                }
            }

            if (state.weekLabel.isNotEmpty()) {
                Text(
                    text = state.weekLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (state.focusSeconds > 0) {
                Text(
                    text = buildString {
                        append("今日专注 ${FocusStats.humanDuration(state.focusSeconds)}")
                        if (state.focusCount > 0) append(" · ${state.focusCount} 个番茄")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            state.nextHint?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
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
                state.tomorrowHint?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                HorizontalDivider(Modifier.padding(top = 2.dp))
                TimelineList(state = state, notes = notes, onCourseClick = onCourseClick)
                // 脚注：明天概览（空态的"明天第一节"已经给过了，这里只给有课的日子）
                state.tomorrowSummary?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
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
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        items.forEach { item ->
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
                        nowMin = state.nowMin,
                        note = note,
                        onClick = clickable,
                    )
                }
            }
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

/** 「现在 HH:mm」独立指示行（仅在非上课时段 / 课间空隙出现，保持竖轴不断裂）。 */
@Composable
private fun NowRow(item: TimelineRenderItem.NowIndicatorItem) {
    val bottomPad = if (item.connectBottom) {
        TodayTimeline.gapDpValue(item.gapAfterMinutes).dp
    } else {
        0.dp
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(
            modifier = Modifier.width(timeColWidth()).padding(top = 2.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                text = TodayTimeline.clock(item.nowMin),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.error,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.width(8.dp))
        TimelineRail(
            connectTop = item.connectTop,
            connectBottom = item.connectBottom,
            dotColor = MaterialTheme.colorScheme.error,
            dotRadiusDp = 4.dp,
            ongoing = false,
        )
        Spacer(Modifier.width(8.dp))
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(top = 1.dp, bottom = bottomPad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "现在",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(8.dp))
            HorizontalDivider(
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.45f),
            )
        }
    }
}

@Composable
private fun TimelineRow(
    item: TimelineRenderItem.EntryItem,
    nowMin: Int,
    note: String?,
    onClick: (() -> Unit)?,
) {
    val entry = item.entry
    val ongoing = item.ongoing
    val dotColor = when (entry.kind) {
        TimelineKind.COURSE -> MaterialTheme.colorScheme.primary
        TimelineKind.FOCUS -> MaterialTheme.colorScheme.tertiary
        TimelineKind.GAP -> MaterialTheme.colorScheme.surfaceVariant
    }
    val titleColor = when {
        ongoing -> MaterialTheme.colorScheme.primary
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
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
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
            dotRadiusDp = if (ongoing) 5.5.dp else 4.5.dp,
            ongoing = ongoing,
        )
        Spacer(Modifier.width(8.dp))
        // 右：内容（间距放在行内 bottom padding，使竖线自然跨越相邻节点的真实课间空隙）
        Column(
            modifier = Modifier.weight(1f).padding(bottom = bottomPad),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entryTitle(entry),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (entry.kind == TimelineKind.GAP) FontWeight.Normal else FontWeight.Medium,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (ongoing) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "进行中",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp),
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
            if (ongoing) {
                val remainMin = (entry.endMin - nowMin).coerceAtLeast(0)
                Text(
                    text = "现在 ${TodayTimeline.clock(nowMin)} · 剩余 ${TodayTimeline.duration(remainMin)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                LinearProgressIndicator(
                    progress = { item.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .height(3.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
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

private fun entryTitle(entry: TimelineEntry): String = entry.title
private fun entrySubtitle(entry: TimelineEntry): String? =
    entry.subtitle.takeIf { it.isNotBlank() }
