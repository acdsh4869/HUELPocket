package com.huelpocket.app.ui.schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.ui.theme.AppMotion
import com.huelpocket.app.ui.today.TodayScreen
import com.huelpocket.app.ui.today.TodayTimelineViewModel
import com.huelpocket.bentoui.BentoPageHeader
import com.huelpocket.bentoui.BentoPill
import com.huelpocket.bentoui.BentoPillTone
import com.huelpocket.bentoui.BentoSegmentedControl
import com.huelpocket.bentoui.BentoTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class ScheduleTabView { DAY, WEEK }

private val HEADER_DATE_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE · M月d日", Locale.CHINA)

/**
 * 总览 Tab：日 / 周一体化 Bento 入口。
 *
 * 顶部紧凑 Header（思源宋体大标题 + 教学周胶囊 + 右侧「日 / 周」胶囊切换），
 * 消除双层水平内边距，让下方日视图 Bento 卡片与周课表网格拥有完整舒展宽度。
 */
@Composable
fun ScheduleTabScreen(
    onOpenLogin: () -> Unit,
    onOpenOverview: (Int) -> Unit,
    onOpenDisplaySettings: () -> Unit,
    onOpenFocus: () -> Unit,
    onOpenPrompt: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    timelineVm: TodayTimelineViewModel = viewModel(),
) {
    val defaultView = if (LocalDate.now().dayOfWeek.value in 1..5) {
        ScheduleTabView.DAY
    } else {
        ScheduleTabView.WEEK
    }
    var viewIndex by rememberSaveable { mutableIntStateOf(defaultView.ordinal) }
    val timeline by timelineVm.state.collectAsStateWithLifecycle()
    val headerDate = remember { HEADER_DATE_FMT.format(LocalDate.now()) }
    val colors = BentoTheme.colors

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        BentoPageHeader(
            title = if (viewIndex == ScheduleTabView.DAY.ordinal) headerDate else "课表",
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
            subtitle = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (timeline.weekLabel.isNotBlank()) {
                        BentoPill(
                            text = timeline.weekLabel,
                            tone = BentoPillTone.Accent,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    val sub = when {
                        !timeline.loaded -> "正在整理日程…"
                        timeline.courseCount > 0 -> "今日 ${timeline.courseCount} 节课" +
                            if (timeline.customEntries.isNotEmpty()) " · ${timeline.customEntries.size} 项日程" else ""
                        else -> "今日无课 · 自由安排"
                    }
                    Text(
                        text = sub,
                        color = colors.textSecondary,
                        style = BentoTheme.typography.caption,
                    )
                }
            },
            trailing = {
                BentoSegmentedControl(
                    options = listOf("日", "周"),
                    selectedIndex = viewIndex,
                    onSelectedChange = { viewIndex = it },
                    modifier = Modifier.width(108.dp),
                    height = 34.dp,
                    pillStyle = true,
                )
            },
        )

        Spacer(Modifier.height(2.dp))

        Box(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = viewIndex,
                transitionSpec = {
                    fadeIn(
                        tween(
                            AppMotion.MEDIUM,
                            delayMillis = AppMotion.VIEW_SWITCH_FADE_IN_DELAY,
                            easing = AppMotion.EmphasizedDecelerate,
                        ),
                    ) togetherWith fadeOut(
                        tween(AppMotion.SHORT, easing = AppMotion.EmphasizedAccelerate),
                    )
                },
                label = "scheduleView",
            ) { targetIndex ->
                when (targetIndex) {
                    ScheduleTabView.DAY.ordinal -> TodayScreen(
                        onOpenLogin = onOpenLogin,
                        onOpenDiagnostics = onOpenDiagnostics,
                        onOpenSchedule = { viewIndex = ScheduleTabView.WEEK.ordinal },
                        onOpenFocus = onOpenFocus,
                        onOpenPrompt = onOpenPrompt,
                        embedded = true,
                        timelineVm = timelineVm,
                    )
                    else -> Box(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        ScheduleScreen(
                            onOpenLogin = onOpenLogin,
                            onOpenOverview = onOpenOverview,
                            onOpenDisplaySettings = onOpenDisplaySettings,
                            embedded = true,
                        )
                    }
                }
            }
        }
    }
}
