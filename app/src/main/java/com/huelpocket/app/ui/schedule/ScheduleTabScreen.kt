package com.huelpocket.app.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.ui.components.rememberToday
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.today.HomeLayoutSheet
import com.huelpocket.app.ui.today.TodayScreen
import com.huelpocket.app.ui.today.TodayTimelineViewModel
import com.huelpocket.glassui.GlassSegmentedControl
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class ScheduleTabView { DAY, WEEK }

private val HEADER_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)

/**
 * 课表 Tab：日 / 周一体化入口。
 *
 * 默认按今天是工作日还是周末选择；用户切换只是浏览偏好，不会改变当前教学周计算。
 */
@Composable
fun ScheduleTabScreen(
    onOpenLogin: () -> Unit,
    onOpenDisplaySettings: () -> Unit,
    onOpenFocus: () -> Unit,
    onOpenPrompt: () -> Unit,
    onOpenStudyBoard: () -> Unit,
) {
    val defaultView = if (LocalDate.now().dayOfWeek.value in 1..5) {
        ScheduleTabView.DAY
    } else {
        ScheduleTabView.WEEK
    }
    var viewIndex by rememberSaveable {
        mutableIntStateOf(defaultView.ordinal)
    }
    var showHomeLayoutSheet by rememberSaveable { mutableStateOf(false) }

    val timelineVm: TodayTimelineViewModel = viewModel()
    val timeline by timelineVm.state.collectAsStateWithLifecycle()
    val today by rememberToday()
    val dateHeaderText = remember(today) { HEADER_DATE_FMT.format(today) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // Bento 顶部概览栏：左侧「日期 + 周次胶囊 + 今日节数」，右侧紧凑「日 / 周」切换条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                ) {
                    Text(
                        text = dateHeaderText,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (timeline.weekLabel.isNotEmpty()) {
                        Text(
                            text = timeline.weekLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = UiTokens.Spacing.Sm, vertical = UiTokens.Spacing.Xs),
                        )
                    }
                }
                if (viewIndex == ScheduleTabView.DAY.ordinal && timeline.loaded) {
                    Text(
                        text = if (timeline.courseCount > 0) {
                            "今日 ${timeline.courseCount} 节课"
                        } else {
                            "今日无课"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            GlassSegmentedControl(
                options = listOf("日", "周"),
                selectedIndex = viewIndex,
                onSelectedChange = { viewIndex = it },
                modifier = Modifier.width(104.dp),
            )
        }

        Box(Modifier.weight(1f)) {
            when (viewIndex) {
                ScheduleTabView.DAY.ordinal -> TodayScreen(
                    onOpenLogin = onOpenLogin,
                    onOpenFocus = onOpenFocus,
                    onOpenPrompt = onOpenPrompt,
                    onOpenStudyBoard = onOpenStudyBoard,
                    onOpenHomeLayout = { showHomeLayoutSheet = true },
                    timelineVm = timelineVm,
                )
                else -> ScheduleScreen(
                    onOpenLogin = onOpenLogin,
                    onOpenDisplaySettings = onOpenDisplaySettings,
                )
            }
        }
    }

    if (showHomeLayoutSheet) {
        // 仅在弹窗打开时订阅偏好，关闭时不给日/周视图带来额外重组
        val uiPrefs by AppGraph.uiPrefsStore.flow
            .collectAsStateWithLifecycle(initialValue = UiPrefs())
        HomeLayoutSheet(
            uiPrefs = uiPrefs,
            onDismiss = { showHomeLayoutSheet = false },
        )
    }
}
