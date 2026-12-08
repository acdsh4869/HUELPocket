package com.huelpocket.app.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.core.ScheduleText
import com.huelpocket.app.data.repo.ScheduleRepository
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.Session
import com.huelpocket.bentoui.BentoCard
import com.huelpocket.bentoui.BentoPill
import com.huelpocket.bentoui.BentoPillTone
import com.huelpocket.bentoui.BentoTheme
import com.huelpocket.bentoui.PaperFoldLoader
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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

    init {
        viewModelScope.launch { load() }
    }

    /** 从课表/专注页切回来时调用 —— 时间轴是会变的 */
    fun reload() {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val now = System.currentTimeMillis()
        val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
        val today = LocalDate.now()

        val sessions = runCatching {
            com.huelpocket.app.data.repo.TodayTimetable
                .sessionsOn(scheduleRepo, AppGraph.uiPrefsStore, today)
        }.getOrDefault(emptyList())
        val periods = AppGraph.periodSettingsStore.periods()

        val dayStart = FocusStats.dayStart(FocusStats.dayKey(now))
        val records = runCatching { AppGraph.focusRepository.recordsSince(dayStart) }
            .getOrDefault(emptyList())
            .filter { it.phase == Phase.FOCUS }

        val focusByRef = records.filter { it.contextRef.isNotBlank() }
            .groupBy { it.contextRef }
            .mapValues { (_, list) -> list.sumOf { it.actualSeconds } }

        val courseEntries = sessions
            .mapNotNull { session -> courseEntry(session, periods, null, focusByRef) }
            .sortedBy { it.startMin }
        val customEntries = sessions
            .filter { it.source == ScheduleRepository.SOURCE_CUSTOM }
            .mapNotNull { session -> courseEntry(session, periods, null, focusByRef) }
            .sortedBy { it.startMin }
        val focusEntries = records
            .map { record -> focusEntry(record) }
            .filter { it.endMin > it.startMin }
            .sortedBy { it.startMin }

        val tomorrowEntries = runCatching {
            com.huelpocket.app.data.repo.TodayTimetable
                .sessionsOn(scheduleRepo, AppGraph.uiPrefsStore, today.plusDays(1))
                .mapNotNull { courseEntry(it, periods, null, emptyMap()) }
                .sortedBy { it.startMin }
        }.getOrDefault(emptyList())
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
        _state.value = TodayTimelineUi(
            loaded = true,
            week = weekStatus.displayWeek,
            weekLabel = weekStatus.label,
            dateText = DATE_FMT.format(today),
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
            subtitle = ScheduleText.tidyPlace(session.roomText ?: session.campusText).orEmpty(),
            colorArgb = null,
            focusSeconds = ref?.let { focusByRef[it] } ?: 0,
        )
    }

    private fun focusEntry(record: com.huelpocket.app.domain.FocusRecord): TimelineEntry {
        val start = TodayTimeline.minuteOfEpoch(record.startedAt)
        val rawEnd = TodayTimeline.minuteOfEpoch(maxOf(record.endedAt, record.startedAt))
        val end = if (rawEnd <= start) minOf(1440, start + (record.actualSeconds / 60).coerceAtLeast(1)) else rawEnd
        return TimelineEntry(
            kind = TimelineKind.FOCUS,
            startMin = start,
            endMin = end,
            title = record.tagName.ifBlank { "专注" },
            subtitle = FocusStats.humanDuration(record.actualSeconds) +
                if (record.completed) "" else " · 中断",
        )
    }

    private fun nextHint(courses: List<TimelineEntry>, nowMin: Int): String? {
        courses.firstOrNull { it.covers(nowMin) }?.let { ongoing ->
            return "正在上《${ongoing.title}》· 还有 " +
                "${TodayTimeline.duration(ongoing.endMin - nowMin)}下课"
        }
        val next = courses.filter { it.startMin > nowMin }.minByOrNull { it.startMin }
        if (next != null) {
            val wait = next.startMin - nowMin
            val gapText = if (wait < 60) "$wait 分钟" else TodayTimeline.duration(wait)
            return "下一节 ${TodayTimeline.clock(next.startMin)}《${next.title}》· ${gapText}后"
        }
        return if (courses.isEmpty()) null else "今天的课已上完"
    }

    private companion object {
        val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M 月 d 日 EEEE", Locale.CHINA)
    }
}

/**
 * 「今天的时间轴」大 Bento 卡片：
 * 左侧等宽时间刻度 + 中轴节点 + 右侧 Bento 色块条（教务课 / 进行中 / 已完成专注清晰分层）。
 */
@Composable
fun TodayTimelineCard(
    state: TodayTimelineUi,
    onOpenSchedule: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = BentoTheme.colors

    BentoCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onOpenSchedule,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "今天的时间轴",
                    color = colors.textTertiary,
                    style = BentoTheme.typography.label,
                )
                Text(
                    text = "课程 · 专注",
                    color = colors.textTertiary,
                    style = BentoTheme.typography.caption.copy(fontSize = 11.sp),
                )
            }

            when {
                !state.loaded -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        PaperFoldLoader(size = 44.dp)
                    }
                }
                state.entries.isEmpty() -> {
                    Column(
                        modifier = Modifier.padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "今天没有课，也没有专注记录",
                            color = colors.textSecondary,
                            style = BentoTheme.typography.body,
                        )
                        state.tomorrowHint?.let {
                            Text(
                                text = it,
                                color = colors.accent,
                                style = BentoTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                else -> {
                    TimelineList(state)
                    state.tomorrowSummary?.let { summary ->
                        HorizontalDivider(color = colors.borderHairline, modifier = Modifier.padding(top = 2.dp))
                        Text(
                            text = summary,
                            color = colors.textTertiary,
                            style = BentoTheme.typography.caption,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineList(state: TodayTimelineUi) {
    val entries = state.entries
    val nextCourse = entries
        .filter { it.kind == TimelineKind.COURSE && it.startMin > state.nowMin }
        .minByOrNull { it.startMin }

    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        entries.forEachIndexed { idx, entry ->
            val ongoing = entry.covers(state.nowMin)
            val isNext = !ongoing && entry === nextCourse
            val isDone = entry.endMin <= state.nowMin && entry.kind == TimelineKind.COURSE

            TimelineRow(
                entry = entry,
                isFirst = idx == 0,
                isLast = idx == entries.lastIndex,
                ongoing = ongoing,
                isNext = isNext,
                isDone = isDone,
            )
        }
    }
}

@Composable
private fun TimelineRow(
    entry: TimelineEntry,
    isFirst: Boolean,
    isLast: Boolean,
    ongoing: Boolean,
    isNext: Boolean,
    isDone: Boolean,
) {
    val colors = BentoTheme.colors
    val isFocus = entry.kind == TimelineKind.FOCUS
    val isHighlighted = ongoing || isNext

    val cardBg = when {
        isFocus -> colors.okSoft
        isHighlighted -> colors.accentSoft
        else -> colors.surfaceSubtle
    }
    val leftBarColor = when {
        isFocus -> colors.ok
        isHighlighted -> colors.accent
        else -> Color.Transparent
    }
    val nodeBorder = when {
        isFocus -> colors.ok
        isHighlighted -> colors.accent
        else -> colors.textTertiary
    }
    val nodeFill = if (isHighlighted || isFocus) nodeBorder else colors.surface

    val badge: Pair<String, BentoPillTone>? = when {
        ongoing -> "进行中" to BentoPillTone.Ok
        isNext -> "下一节" to BentoPillTone.Accent
        isFocus -> "专注" to BentoPillTone.Ok
        isDone -> "已结束" to BentoPillTone.Neutral
        else -> "待上课" to BentoPillTone.Neutral
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .alpha(if (isDone) 0.56f else 1f)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左：等宽起止时间
        Column(
            modifier = Modifier.width(46.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = TodayTimeline.clock(entry.startMin),
                color = colors.textPrimary,
                style = BentoTheme.typography.tabularCaption.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            )
            Text(
                text = TodayTimeline.clock(entry.endMin),
                color = colors.textTertiary,
                style = BentoTheme.typography.tabularCaption.copy(fontSize = 10.5.sp),
            )
        }

        // 中：细竖轴 + 圆点节点
        Box(
            modifier = Modifier
                .width(18.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            if (!isFirst || !isLast) {
                Box(
                    Modifier
                        .width(1.5.dp)
                        .fillMaxHeight()
                        .background(colors.borderHairline),
                )
            }
            if (isHighlighted) {
                Box(
                    Modifier
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(colors.accentSoft),
                )
            }
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(nodeFill)
                    .border(2.dp, nodeBorder, CircleShape),
            )
        }

        Spacer(Modifier.width(6.dp))

        // 右：圆角 Bento 条目卡
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(cardBg)
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leftBarColor != Color.Transparent) {
                Box(
                    Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(leftBarColor),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = entry.title,
                        color = colors.textPrimary,
                        style = BentoTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = buildString {
                        if (entry.subtitle.isNotBlank()) append(entry.subtitle)
                        if (entry.kind == TimelineKind.COURSE && entry.focusSeconds > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("已专注 ${FocusStats.humanDuration(entry.focusSeconds)}")
                        }
                    }
                    if (sub.isNotBlank()) {
                        Text(
                            text = sub,
                            color = colors.textSecondary,
                            style = BentoTheme.typography.caption.copy(fontSize = 11.5.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (badge != null) {
                    BentoPill(text = badge.first, tone = badge.second)
                }
            }
        }
    }
}
