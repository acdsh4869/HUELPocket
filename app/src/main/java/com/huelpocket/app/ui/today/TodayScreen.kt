package com.huelpocket.app.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.ui.components.ScrollToTopOnReselect
import com.huelpocket.app.ui.nav.AppRoutes
import com.huelpocket.app.ui.nav.DOCK_CLEARANCE
import com.huelpocket.bentoui.BentoCard
import com.huelpocket.bentoui.BentoCardStyle
import com.huelpocket.bentoui.BentoPill
import com.huelpocket.bentoui.BentoPillTone
import com.huelpocket.bentoui.BentoPrimaryButton
import com.huelpocket.bentoui.BentoTheme

/**
 * 「今天」日视图（现代清爽 Bento 布局）：
 * 1. 未登录时展示柔和 Tint 登录卡（不阻挡专注与自定义日程）；
 * 2. 顶部「下一节 / 正在上课」Hero Bento 状态卡（带倒计时胶囊与进度条）；
 * 3. 非对称 1.38 : 1 Bento 组合行（左：今日专注数据 + 一键开始；右：随机提示音快捷卡）；
 * 4. 统一今日时间轴大 Bento 卡 + 自定义日程卡。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    onOpenLogin: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenFocus: (() -> Unit)? = null,
    onOpenPrompt: () -> Unit = {},
    embedded: Boolean = false,
    vm: TodayViewModel = viewModel(),
    timelineVm: TodayTimelineViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val timeline by timelineVm.state.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.onResume()
        timelineVm.reload()
    }

    val content: @Composable (PaddingValues) -> Unit = { padding ->
        val scrollState = rememberScrollState()
        ScrollToTopOnReselect(AppRoutes.SCHEDULE, scrollState)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState)
                .padding(bottom = DOCK_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(2.dp))

            if (!state.loggedIn) {
                LoginPromptCard(onOpenLogin)
            }

            // Hero Bento：正在上课 / 下一节课（已登录且已加载时显示）
            if (state.loggedIn && timeline.loaded) {
                NextClassHeroBento(
                    timeline = timeline,
                    onClick = onOpenSchedule,
                )
            }

            // 非对称 1.35 : 1 Bento 行：左番茄专注数据卡，右随机提示音快捷卡
            onOpenFocus?.let { openFocus ->
                FocusAsymmetricBentoRow(
                    focusSeconds = timeline.focusSeconds,
                    focusCount = timeline.focusCount,
                    onOpenFocus = openFocus,
                    onOpenPrompt = onOpenPrompt,
                )
            }

            // 今天的时间轴：上课 / 已完成的专注
            TodayTimelineCard(
                state = timeline,
                onOpenSchedule = if (embedded) null else onOpenSchedule,
            )

            // 今天的自定义日程
            TodayCustomScheduleCard(
                entries = timeline.customEntries,
                onOpenSchedule = if (embedded) null else onOpenSchedule,
            )

            Spacer(Modifier.height(4.dp))
        }
    }

    if (embedded) {
        content(PaddingValues(0.dp))
    } else {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text("今天", style = BentoTheme.typography.sectionTitle) },
                    actions = {
                        IconButton(onClick = onOpenDiagnostics) {
                            Icon(Icons.Filled.MoreHoriz, contentDescription = "登录状态")
                        }
                    },
                )
            },
        ) { padding ->
            content(padding)
        }
    }
}

@Composable
private fun NextClassHeroBento(
    timeline: TodayTimelineUi,
    onClick: () -> Unit,
) {
    val colors = BentoTheme.colors
    val courses = timeline.entries.filter { it.kind == TimelineKind.COURSE }
    val ongoing = courses.firstOrNull { it.covers(timeline.nowMin) }
    val upcoming = courses.filter { it.startMin > timeline.nowMin }.minByOrNull { it.startMin }
    val focusCourse = ongoing ?: upcoming

    if (focusCourse != null) {
        val isOngoing = ongoing != null
        val badgeText = if (isOngoing) {
            val left = (focusCourse.endMin - timeline.nowMin).coerceAtLeast(1)
            "还剩 ${TodayTimeline.duration(left)}"
        } else {
            val wait = (focusCourse.startMin - timeline.nowMin).coerceAtLeast(1)
            val gap = if (wait < 60) "${wait} 分钟" else TodayTimeline.duration(wait)
            "${gap}后"
        }
        val progress = if (isOngoing) {
            val total = (focusCourse.endMin - focusCourse.startMin).coerceAtLeast(1)
            ((timeline.nowMin - focusCourse.startMin).toFloat() / total).coerceIn(0.05f, 1f)
        } else {
            val wait = (focusCourse.startMin - timeline.nowMin).coerceIn(0, 180)
            (1f - wait / 180f).coerceIn(0.12f, 0.92f)
        }

        BentoCard(
            modifier = Modifier.fillMaxWidth(),
            onClick = onClick,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isOngoing) "正在上课" else "下一节课",
                        color = colors.textTertiary,
                        style = BentoTheme.typography.label,
                    )
                    BentoPill(
                        text = badgeText,
                        tone = if (isOngoing) BentoPillTone.Ok else BentoPillTone.Accent,
                        showLiveDot = true,
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = focusCourse.title,
                    color = colors.textPrimary,
                    style = BentoTheme.typography.sectionTitle.copy(fontSize = 21.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(Modifier.height(6.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (focusCourse.subtitle.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Filled.LocationOn,
                                contentDescription = null,
                                tint = colors.textTertiary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = focusCourse.subtitle,
                                color = colors.textSecondary,
                                style = BentoTheme.typography.caption,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Filled.AccessTime,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "${TodayTimeline.clock(focusCourse.startMin)} – ${TodayTimeline.clock(focusCourse.endMin)}",
                            color = colors.textSecondary,
                            style = BentoTheme.typography.tabularCaption,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 极简进度条
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceSubtle),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(if (isOngoing) colors.ok else colors.accent),
                    )
                }
            }
        }
    } else if (courses.isNotEmpty() || timeline.tomorrowHint != null) {
        // 今天的课全部上完，或今天无课但有明天预告
        BentoCard(
            modifier = Modifier.fillMaxWidth(),
            onClick = onClick,
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (courses.isNotEmpty()) "今日课程已结束" else "今日无课",
                        color = colors.textTertiary,
                        style = BentoTheme.typography.label,
                    )
                    BentoPill(text = "自由时间", tone = BentoPillTone.Ok)
                }
                Text(
                    text = timeline.tomorrowSummary ?: timeline.tomorrowHint ?: "好好休息，或者开一轮番茄专注",
                    color = colors.textPrimary,
                    style = BentoTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FocusAsymmetricBentoRow(
    focusSeconds: Int,
    focusCount: Int,
    onOpenFocus: () -> Unit,
    onOpenPrompt: () -> Unit,
) {
    val colors = BentoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 左侧宽卡（1.35 权重）：今日专注核心指标 + 播放圆钮
        BentoCard(
            modifier = Modifier
                .weight(1.35f)
                .fillMaxHeight(),
            onClick = onOpenFocus,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "今日专注",
                            color = colors.textTertiary,
                            style = BentoTheme.typography.label,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (focusSeconds > 0) FocusStats.humanDuration(focusSeconds) else "0m",
                            color = colors.textPrimary,
                            style = BentoTheme.typography.heroMetric.copy(fontSize = 24.sp, lineHeight = 28.sp),
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (focusCount > 0) "已完成 $focusCount 次番茄" else "点击开启番茄钟",
                            color = colors.textSecondary,
                            style = BentoTheme.typography.tabularCaption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(colors.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = "进入番茄钟",
                            tint = colors.onAccent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        // 右侧卡（1.0 权重）：随机提示音独立入口
        BentoCard(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            contentPadding = PaddingValues(14.dp),
            onClick = onOpenPrompt,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.NotificationsActive,
                        contentDescription = null,
                        tint = colors.ok,
                        modifier = Modifier.size(18.dp),
                    )
                    BentoPill(text = "独立模式", tone = BentoPillTone.Ok)
                }
                Spacer(Modifier.height(10.dp))
                Column {
                    Text(
                        text = "随机提示音",
                        color = colors.textPrimary,
                        style = BentoTheme.typography.bodyMedium,
                        maxLines = 1,
                    )
                    Text(
                        text = "微休息巩固记忆",
                        color = colors.textTertiary,
                        style = BentoTheme.typography.caption.copy(fontSize = 11.sp),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun LoginPromptCard(onOpenLogin: () -> Unit) {
    val colors = BentoTheme.colors
    BentoCard(
        style = BentoCardStyle.Tint,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("统一身份认证", color = colors.accent, style = BentoTheme.typography.label)
                BentoPill(text = "未登录", tone = BentoPillTone.Neutral)
            }
            Text(
                text = "同步你的学期课表",
                color = colors.textPrimary,
                style = BentoTheme.typography.sectionTitle,
            )
            Text(
                text = "本机直连学校教务，不经过中转服务器，不保存密码。未登录也可正常使用番茄钟。",
                color = colors.textSecondary,
                style = BentoTheme.typography.caption,
            )
            Spacer(Modifier.height(2.dp))
            BentoPrimaryButton(
                text = "立即登录教务",
                onClick = onOpenLogin,
                height = 38.dp,
            )
        }
    }
}
