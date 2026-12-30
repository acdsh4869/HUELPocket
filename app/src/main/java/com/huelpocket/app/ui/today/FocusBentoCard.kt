package com.huelpocket.app.ui.today

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.domain.FocusStats
import com.huelpocket.app.domain.Phase
import com.huelpocket.app.domain.PomodoroClock
import com.huelpocket.app.focus.StartResult
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.TimerUi
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.rememberAlarmPermissionGate
import com.huelpocket.app.ui.focus.FocusViewModel
import com.huelpocket.app.ui.theme.UiTokens

/**
 * 首页 Bento 双卡（番茄钟 / 随机提示音）的**纯计算**部分。
 *
 * 抽成 internal 顶层函数是为了能脱离 Compose 直接单测（见 FocusBentoTest）：
 * 「课前够不够一个番茄」「今日专注怎么说」这类文案规则最容易写错边界，
 * 而它们本来就跟渲染无关。
 */

/**
 * 距离下一节**课**还有多少分钟；正在上课或今天没课了返回 null。
 *
 * 正在上课时返回 null 是刻意的：那会儿给出"适合 15 分钟微专注"是在骗人。
 */
internal fun minutesUntilNextCourse(entries: List<TimelineEntry>, nowMin: Int): Int? {
    val courses = entries.filter { it.kind == TimelineKind.COURSE }
    if (courses.any { it.covers(nowMin) }) return null
    return courses
        .filter { it.startMin > nowMin }
        .minOfOrNull { it.startMin - nowMin }
}

/** 番茄钟卡片的副标题：跑起来显示时钟，空闲时按"离上课还有多久"给建议。 */
internal fun pomodoroBentoSubtitle(
    timer: TimerUi,
    minutesUntilNextCourse: Int?,
    todayFocusSeconds: Int,
): String {
    if (!timer.idle) {
        val clock = PomodoroClock.format(timer.remainingSeconds)
        return when {
            timer.paused -> "已暂停 · $clock"
            timer.phase == Phase.FOCUS -> "专注中 · $clock"
            else -> "休息中 · $clock"
        }
    }
    if (minutesUntilNextCourse != null && minutesUntilNextCourse >= 35) return "课前可专注 1 轮"
    if (minutesUntilNextCourse != null && minutesUntilNextCourse in 15..34) return "适合 15 分钟微专注"
    return when {
        todayFocusSeconds <= 0 -> "今日专注 0 分钟"
        todayFocusSeconds < 60 -> "今日不到 1 分钟"
        else -> "今日专注 ${FocusStats.humanDuration(todayFocusSeconds)}"
    }
}

/** 随机提示音卡片的副标题：只回答"这段会话在不在跑"。 */
internal fun promptBentoSubtitle(standalone: StandaloneUi): String = when {
    !standalone.active -> "未开启"
    standalone.paused -> "已暂停"
    else -> "运行中"
}

/**
 * 首页 Bento 双卡的**重组隔离层**。
 *
 * 番茄钟/随机提示音的 `timer` / `standalone` 每 500ms 就跳一次；以前这两个 State 在
 * `TodayScreen` 里订阅，于是每一次跳秒都会把整个日视图（hero 卡、时间轴卡、热力图卡……）
 * 全部重组一遍。现在订阅下沉到这里：跳秒只重组这一个槽位。
 *
 * 布局本身**逐像素不变** —— 里面直接委托 [FocusBentoRow]，不多包一层布局节点。
 */
@Composable
internal fun FocusBentoSlot(
    focusVm: FocusViewModel,
    minutesUntilNextCourse: Int?,
    todayFocusSeconds: Int,
    onOpenFocus: () -> Unit,
    onOpenPrompt: () -> Unit,
    onPromptConflict: (StartResult.Conflict) -> Unit,
    onSessionEnded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 只订阅引擎自己的轻量态，**不**去碰 FocusViewModel.state（那里面挂着 400 天统计）
    val timerUi by focusVm.timer.collectAsStateWithLifecycle()
    val standaloneUi by focusVm.standalone.collectAsStateWithLifecycle()
    // 长按就地开跑前先过闹钟权限闸门：缺权限就地弹场景化弹窗，不把人带走
    val alarmGate = rememberAlarmPermissionGate()

    // 长按卡片就地开/停之后，时间轴会变（今日专注秒数、番茄条数）——
    // 停在首页也能看到刚结束那一段落进账，不用切页才刷新。
    var wasPomodoroActive by remember { mutableStateOf(!timerUi.idle) }
    var wasPromptActive by remember { mutableStateOf(standaloneUi.active) }
    LaunchedEffect(timerUi.idle, standaloneUi.active) {
        val pomodoroActive = !timerUi.idle
        val pomodoroJustEnded = wasPomodoroActive && !pomodoroActive
        val promptJustEnded = wasPromptActive && !standaloneUi.active
        wasPomodoroActive = pomodoroActive
        wasPromptActive = standaloneUi.active
        if (pomodoroJustEnded || promptJustEnded) onSessionEnded()
    }

    FocusBentoRow(
        timer = timerUi,
        standalone = standaloneUi,
        minutesUntilNextCourse = minutesUntilNextCourse,
        todayFocusSeconds = todayFocusSeconds,
        onOpenFocus = onOpenFocus,
        onLongPressFocus = {
            // 只有“要开一段新的”才需要权限；停掉当前这段不该被弹窗拦
            if (timerUi.idle) {
                alarmGate.runWithPermission { focusVm.toggleQuickPomodoro() }
            } else {
                focusVm.toggleQuickPomodoro()
            }
        },
        onOpenPrompt = onOpenPrompt,
        onLongPressPrompt = {
            if (!standaloneUi.active) {
                alarmGate.runWithPermission {
                    focusVm.toggleQuickStandalonePrompt(onConflict = onPromptConflict)
                }
            } else {
                focusVm.toggleQuickStandalonePrompt(onConflict = onPromptConflict)
            }
        },
        modifier = modifier,
    )
}

/**
 * 对称 Bento 双卡：左「番茄钟」、右「随机提示音」。
 *
 * 点按进入对应页面；长按就地快捷开/停（番茄钟一轮、提示音一段），
 * 暂停/停止的完整控件仍在各自页面与 [com.huelpocket.app.ui.focus.PromptMiniBar] 里 ——
 * 这里刻意不放第二套按钮，避免同一件事有两个说法。
 */
@Composable
internal fun FocusBentoRow(
    timer: TimerUi,
    standalone: StandaloneUi,
    minutesUntilNextCourse: Int?,
    todayFocusSeconds: Int,
    onOpenFocus: () -> Unit,
    onLongPressFocus: () -> Unit,
    onOpenPrompt: () -> Unit,
    onLongPressPrompt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
    ) {
        BentoToolCard(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .heightIn(min = 128.dp),
            onClick = onOpenFocus,
            onLongClick = onLongPressFocus,
            backdrop = { PomodoroLiquidBackdrop(timer = timer) },
        ) {
            PomodoroCardFace(
                timer = timer,
                subtitle = pomodoroBentoSubtitle(timer, minutesUntilNextCourse, todayFocusSeconds),
            )
        }

        BentoToolCard(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .heightIn(min = 128.dp),
            onClick = onOpenPrompt,
            onLongClick = onLongPressPrompt,
            backdrop = { PromptBarsWatermark() },
        ) {
            PromptCardFace(standalone = standalone)
        }
    }
}

/**
 * 两张卡共用的外壳：直接复用 [GlassCard] 内建的点按/长按与按压回弹缩放，
 * 不在外层再叠第二套 `MutableInteractionSource` / `animateFloatAsState` / `graphicsLayer`。
 */
@Composable
private fun BentoToolCard(
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassCard(
        modifier = modifier,
        onClick = onClick,
        onLongClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onLongClick()
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            backdrop()
            content()
        }
    }
}

// ── 左卡：番茄钟 ──────────────────────────────────────────────────────

/**
 * 液态水位：专注进度从左往右灌满，右缘一条细发丝线标出当前水位。
 *
 * 空闲时整块淡出（fillAlpha → 0），所以静止的卡片上不会有半格颜色在那儿"假装在跑"。
 */
@Composable
private fun BoxScope.PomodoroLiquidBackdrop(timer: TimerUi) {
    val active = !timer.idle
    val targetProgress = if (active) timer.progress.coerceIn(0f, 1f) else 0f
    val animatedProgressState = animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
        label = "pomoLiquidProgress",
    )
    val fillAlphaState = animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "pomoLiquidAlpha",
    )
    val primary = MaterialTheme.colorScheme.primary

    Spacer(
        Modifier
            .matchParentSize()
            .drawWithCache {
                val liquidBrush = Brush.horizontalGradient(
                    colors = listOf(
                        primary.copy(alpha = 0.06f),
                        primary.copy(alpha = 0.10f),
                        primary.copy(alpha = 0.14f),
                    ),
                    startX = 0f,
                    endX = size.width.coerceAtLeast(1f),
                )
                val strokeW = 1.5.dp.toPx()
                val halfStroke = strokeW / 2f
                onDrawBehind {
                    val fillAlpha = fillAlphaState.value
                    if (fillAlpha <= 0.005f) return@onDrawBehind
                    val fraction = animatedProgressState.value.coerceAtLeast(if (active) 0.04f else 0f)
                    val fillW = size.width * fraction
                    if (fillW <= 0f) return@onDrawBehind
                    scale(scaleX = fraction, scaleY = 1f, pivot = Offset.Zero) {
                        drawRect(brush = liquidBrush, alpha = fillAlpha)
                    }
                    drawLine(
                        color = primary.copy(alpha = 0.28f * fillAlpha),
                        start = Offset(x = fillW - halfStroke, y = 0f),
                        end = Offset(x = fillW - halfStroke, y = size.height),
                        strokeWidth = strokeW,
                    )
                }
            },
    )
}

/** 左卡前景：图标徽标 + 呼吸状态点 + 标题/副标题。 */
@Composable
private fun BoxScope.PomodoroCardFace(timer: TimerUi, subtitle: String) {
    PomodoroDialWatermark()
    val primary = MaterialTheme.colorScheme.primary
    val liveDotAlphaState = rememberLiveDotAlpha(active = !timer.idle, paused = timer.paused)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(UiTokens.Spacing.Lg),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(UiTokens.Size.ContainerMd)
                    .clip(CircleShape)
                    .background(primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Timer,
                    contentDescription = null,
                    tint = primary,
                    modifier = Modifier.size(UiTokens.Size.IconMd),
                )
            }
            Box(
                modifier = Modifier
                    .size(UiTokens.Spacing.Sm)
                    .graphicsLayer { alpha = liveDotAlphaState.value.coerceIn(0f, 1f) }
                    .clip(CircleShape)
                    .background(primary),
            )
        }

        Spacer(Modifier.height(UiTokens.Spacing.Lg))

        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs)) {
            Text(
                text = "番茄钟",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = if (!timer.idle) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (!timer.idle) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 5% 几何水印：一只极简表盘，只在"看得出有东西"的程度上存在。 */
@Composable
private fun BoxScope.PomodoroDialWatermark() {
    val wmColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)
    Spacer(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .size(96.dp)
            .drawWithCache {
                val cx = size.width * 0.68f
                val cy = size.height * 0.68f
                val minDim = size.minDimension
                val center = Offset(cx, cy)
                val outerRadius = minDim * 0.46f
                val innerRadius = minDim * 0.33f
                val outerStroke = Stroke(
                    width = 2.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(4.dp.toPx(), 6.dp.toPx()),
                    ),
                )
                val innerStroke = Stroke(width = 1.5.dp.toPx())
                val hourEnd = Offset(cx + minDim * 0.20f, cy - minDim * 0.18f)
                val hourStrokeW = 2.5.dp.toPx()
                val minuteEnd = Offset(cx, cy - minDim * 0.30f)
                val minuteStrokeW = 2.dp.toPx()
                onDrawBehind {
                    drawCircle(
                        color = wmColor,
                        radius = outerRadius,
                        center = center,
                        style = outerStroke,
                    )
                    drawCircle(
                        color = wmColor,
                        radius = innerRadius,
                        center = center,
                        style = innerStroke,
                    )
                    drawLine(
                        color = wmColor,
                        start = center,
                        end = hourEnd,
                        strokeWidth = hourStrokeW,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = wmColor,
                        start = center,
                        end = minuteEnd,
                        strokeWidth = minuteStrokeW,
                        cap = StrokeCap.Round,
                    )
                }
            },
    )
}

// ── 右卡：随机提示音 ──────────────────────────────────────────────────

private val PROMPT_WATERMARK_RATIOS = floatArrayOf(0.46f, 0.78f, 0.58f, 0.90f, 0.54f)

/** 5% 几何水印：五根错落的提示条，对应"随机间隔、随时来一声"这件事本身。 */
@Composable
private fun BoxScope.PromptBarsWatermark() {
    val wmColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)
    Spacer(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = UiTokens.Spacing.Sm, bottom = UiTokens.Spacing.Sm)
            .size(width = 80.dp, height = 52.dp)
            .drawWithCache {
                val barW = size.width / (PROMPT_WATERMARK_RATIOS.size * 2f - 1f)
                val gap = barW
                val corner = CornerRadius(barW / 2f, barW / 2f)
                onDrawBehind {
                    for (index in PROMPT_WATERMARK_RATIOS.indices) {
                        val h = size.height * PROMPT_WATERMARK_RATIOS[index]
                        val left = index * (barW + gap)
                        drawRoundRect(
                            color = wmColor,
                            topLeft = Offset(left, size.height - h),
                            size = Size(barW, h),
                            cornerRadius = corner,
                        )
                    }
                }
            },
    )
}

/** 右卡前景：呼吸光环 + 徽标 + 状态点 + 标题/副标题。 */
@Composable
private fun BoxScope.PromptCardFace(standalone: StandaloneUi) {
    val primary = MaterialTheme.colorScheme.primary
    val promptDotAlphaState = rememberLiveDotAlpha(active = standalone.active, paused = standalone.paused)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(UiTokens.Spacing.Lg),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(UiTokens.Size.ContainerMd),
                contentAlignment = Alignment.Center,
            ) {
                if (standalone.active && !standalone.paused) {
                    BreathingRippleRing(
                        color = primary,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(UiTokens.Size.ContainerMd)
                        .clip(CircleShape)
                        .background(primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.NotificationsActive,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(UiTokens.Size.IconMd),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(UiTokens.Spacing.Sm)
                    .graphicsLayer { alpha = promptDotAlphaState.value.coerceIn(0f, 1f) }
                    .clip(CircleShape)
                    .background(primary),
            )
        }

        Spacer(Modifier.height(UiTokens.Spacing.Lg))

        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs)) {
            Text(
                text = "随机提示音",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = promptBentoSubtitle(standalone),
                style = MaterialTheme.typography.bodySmall,
                color = if (standalone.active) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (standalone.active) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 运行时的呼吸光环：两圈错相位的细环向外扩散淡出。 */
@Composable
private fun BreathingRippleRing(color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "promptBreathing")
    val tState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "promptBreathingT",
    )
    Spacer(
        modifier.drawWithCache {
            val base = size.minDimension / 2f
            val ringStroke = Stroke(width = 1.5.dp.toPx())
            onDrawBehind {
                val t = tState.value
                val eased1 = t % 1f
                drawCircle(
                    color = color.copy(alpha = ((1f - eased1) * 0.45f).coerceIn(0f, 1f)),
                    radius = base * (0.95f + eased1 * 0.80f),
                    style = ringStroke,
                )
                val eased2 = (t + 0.5f) % 1f
                drawCircle(
                    color = color.copy(alpha = ((1f - eased2) * 0.45f).coerceIn(0f, 1f)),
                    radius = base * (0.95f + eased2 * 0.80f),
                    style = ringStroke,
                )
            }
        },
    )
}

private val ZeroDotAlpha: State<Float> = object : State<Float> {
    override val value: Float = 0f
}

private val PausedDotAlpha: State<Float> = object : State<Float> {
    override val value: Float = 0.55f
}

/**
 * 状态点亮度：空闲时完全隐藏（0），暂停时静默常亮（0.55），仅真正运行中才缓慢呼吸。
 *
 * 返回 [State] 由调用方在 `graphicsLayer` 读取，呼吸动画期间零重组；
 * 空闲与暂停态均不启动无限动画。
 */
@Composable
private fun rememberLiveDotAlpha(active: Boolean, paused: Boolean): State<Float> {
    if (!active) return ZeroDotAlpha
    if (paused) return PausedDotAlpha
    val transition = rememberInfiniteTransition(label = "bentoLiveDot")
    return transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bentoLiveDotPulse",
    )
}
