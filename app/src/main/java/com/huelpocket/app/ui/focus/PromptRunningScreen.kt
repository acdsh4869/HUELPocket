package com.huelpocket.app.ui.focus

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.data.prefs.PromptClockStyle
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.PromptHaptics
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.StandaloneUiFactory
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.theme.UiTokens
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val PausedGuardDotAlpha: State<Float> = object : State<Float> {
    override val value: Float = 0.55f
}

private data class PromptCapsuleState(
    val guard: PromptGuard,
    val active: Boolean,
    val paused: Boolean,
    val isMicroBreak: Boolean,
    val subjectLabel: String,
    val minMinutes: Int,
    val maxMinutes: Int,
)

private data class PromptControlsState(
    val idle: Boolean,
    val active: Boolean,
    val paused: Boolean,
    val isMicroBreak: Boolean,
)

private data class PromptBottomStatusState(
    val isMicroBreak: Boolean,
    val microBreakRemainingSeconds: Int?,
    val nextPromptMinutes: Int?,
    val firedChimeCount: Int,
    val soundLabel: String,
    val soundFirstId: String,
)

/**
 * 独立随机提示音的全屏播放页（轻量 M3 + Glass 融合重构版）：
 * - 顶部支持一键切换「呼吸花环（B1）」与「脉冲声波（B2）」两款风格并自动记忆；
 * - 顶部科目/节奏/混音守护胶囊 + 居中时钟主体 + 对称三键控制栏（左停止 / 中形变播放暂停 / 右轻震快捷开关）
 *   + 底部双列紧凑状态卡（下次提示区间 / 已响次数 / 音色试听），告别大片留白。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptRunningScreen(
    onBack: () -> Unit = {},
    onFinished: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    // 顶层仅订阅表盘风格/轻震表单与 active/idle 生命周期标记，
    // 把 1Hz 倒计时 tick 隔离在 PromptClockSlot 内，TopAppBar 与控制栏零 1Hz 重组。
    val form by vm.promptForm.collectAsStateWithLifecycle()
    val lifecycleFlags by vm.standaloneLifecycle.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 离开时释放试听 SoundPool 资源
    DisposableEffect(Unit) {
        onDispose { vm.releasePromptPreview() }
    }

    // 停止、时长走完都靠这一条回退（返回键不停止会话）。
    // 先等它真的跑起来过：从表单页跳过来时引擎还没构造完快照，此刻的 idle 不能当"已结束"。
    var seenActive by rememberSaveable { mutableStateOf(false) }
    val (active, idle) = lifecycleFlags
    LaunchedEffect(active) {
        if (active) seenActive = true
    }
    LaunchedEffect(idle, seenActive) {
        if (seenActive && idle) onFinished()
    }
    // 但真没起来（这段放不下提示 / 素材坏了）也不能把用户卡在空倒计时页
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(2_000)
        if (!seenActive && vm.standalone.value.idle) onFinished()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("随机提示音") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    ClockStyleSwitchPill(
                        label = form.clockStyle.label,
                        onClick = { vm.setPromptClockStyle(form.clockStyle.toggle()) },
                        modifier = Modifier.padding(end = UiTokens.Spacing.Md),
                    )
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = UiTokens.Spacing.Lg)
                .padding(top = UiTokens.Spacing.Sm, bottom = UiTokens.Spacing.Xl),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ① 顶部语境胶囊：混音守护状态 + 科目 + 随机节奏
            PromptContextCapsulesSlot(standaloneFlow = vm.standalone)

            // ② 双风格随机提示音时钟（B1 呼吸花环 / B2 脉冲声波）
            PromptClockSlot(
                standaloneFlow = vm.standalone,
                clockStyle = form.clockStyle,
            )

            // ③ 对称三键控制栏：左停止 × / 中弹性形变播放暂停 / 右轻震快捷开关
            PromptControlsSlot(
                standaloneFlow = vm.standalone,
                hapticIntensity = form.hapticIntensity,
                onStop = vm::stopStandalonePrompt,
                onPause = vm::pauseStandalonePrompt,
                onResume = vm::resumeStandalonePrompt,
                onToggleVibrate = {
                    val nextIntensity = vm.toggleHapticMute()
                    if (nextIntensity > 0) {
                        PromptHaptics.vibrateStepPreview(context, nextIntensity)
                    }
                },
            )

            // ④ 底部双列紧凑 Glass 状态卡：下次提示 + 本轮已响 + 音色与快速试听
            PromptBottomStatusSlot(
                standaloneFlow = vm.standalone,
                hapticIntensity = form.hapticIntensity,
                onPreview = vm::previewPromptToneById,
            )
        }
    }
}

@Composable
private fun PromptClockSlot(
    standaloneFlow: StateFlow<StandaloneUi>,
    clockStyle: PromptClockStyle,
) {
    val ui by standaloneFlow.collectAsStateWithLifecycle()
    val nowMs = System.currentTimeMillis()
    val endTimeLabel = remember(nowMs / 15_000L, ui.remainingSeconds, ui.paused) {
        formatEstimatedEndTime(nowMs, ui.remainingSeconds, ui.paused)
    }
    AnimatedContent(
        targetState = clockStyle,
        transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
        label = "promptClockStyle",
    ) { style ->
        val formatted = StandaloneUiFactory.formatHms(ui.remainingSeconds)
        when (style) {
            PromptClockStyle.ACOUSTIC_BLOOM -> AcousticBloomPromptClock(
                timeText = formatted,
                paused = ui.paused,
                microBreakRemainingSeconds = ui.microBreakRemainingSeconds,
                restSeconds = ui.restSeconds,
                endTimeLabel = endTimeLabel,
            )
            PromptClockStyle.PULSE_HORIZON -> PulseHorizonPromptClock(
                timeText = formatted,
                progress = ui.progress,
                paused = ui.paused,
                subjectLabel = ui.subjectLabel,
                minMinutes = ui.minMinutes,
                maxMinutes = ui.maxMinutes,
                restSeconds = ui.restSeconds,
                microBreakRemainingSeconds = ui.microBreakRemainingSeconds,
                endTimeLabel = endTimeLabel,
            )
        }
    }
}

@Composable
private fun PromptContextCapsulesSlot(standaloneFlow: StateFlow<StandaloneUi>) {
    val initial = remember(standaloneFlow) { standaloneFlow.value.toCapsuleState() }
    val state by remember(standaloneFlow) {
        standaloneFlow.map { it.toCapsuleState() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = initial)
    PromptContextCapsules(state = state)
}

private fun StandaloneUi.toCapsuleState(): PromptCapsuleState = PromptCapsuleState(
    guard = guard,
    active = active,
    paused = paused,
    isMicroBreak = microBreakRemainingSeconds != null && !paused,
    subjectLabel = subjectLabel,
    minMinutes = minMinutes,
    maxMinutes = maxMinutes,
)

@Composable
private fun PromptContextCapsules(
    state: PromptCapsuleState,
) {
    val cs = MaterialTheme.colorScheme
    val isWarning = state.guard == PromptGuard.DEGRADED || state.guard == PromptGuard.ERROR
    val dotColor = when {
        isWarning -> cs.error
        state.paused -> cs.onSurfaceVariant
        state.isMicroBreak -> cs.tertiary
        else -> cs.tertiary
    }
    val guardLabel = when {
        state.paused -> "已暂停"
        isWarning -> if (state.guard == PromptGuard.DEGRADED) "闹钟兜底中" else "音频异常"
        state.isMicroBreak -> "微休息中"
        else -> "混音守护中"
    }

    val isPulsing = state.active && !state.paused
    val dotAlphaState: State<Float> = if (isPulsing) {
        val inf = rememberInfiniteTransition(label = "guardDot")
        inf.animateFloat(
            initialValue = 1f,
            targetValue = 0.30f,
            animationSpec = infiniteRepeatable(
                animation = tween(1_600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "guardDotAlpha",
        )
    } else {
        PausedGuardDotAlpha
    }

    val subject = state.subjectLabel.ifBlank { "自由专注" }
    val summaryLine = "$guardLabel · $subject · 每 ${state.minMinutes}–${state.maxMinutes} 分"

    // 收敛为克制单行状态条，避免顶部三颗零散胶囊抢夺时钟主视觉
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .graphicsLayer { alpha = dotAlphaState.value }
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = summaryLine,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = if (isWarning) cs.error else cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PromptControlsSlot(
    standaloneFlow: StateFlow<StandaloneUi>,
    hapticIntensity: Int,
    onStop: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onToggleVibrate: () -> Unit,
) {
    val initial = remember(standaloneFlow) { standaloneFlow.value.toControlsState() }
    val state by remember(standaloneFlow) {
        standaloneFlow.map { it.toControlsState() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = initial)
    SymmetricalPromptControls(
        state = state,
        hapticIntensity = hapticIntensity,
        onStop = onStop,
        onTogglePlay = { if (state.paused) onResume() else onPause() },
        onToggleVibrate = onToggleVibrate,
    )
}

private fun StandaloneUi.toControlsState(): PromptControlsState = PromptControlsState(
    idle = idle,
    active = active,
    paused = paused,
    isMicroBreak = microBreakRemainingSeconds != null && !paused,
)

@Composable
private fun SymmetricalPromptControls(
    state: PromptControlsState,
    hapticIntensity: Int,
    onStop: () -> Unit,
    onTogglePlay: () -> Unit,
    onToggleVibrate: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val vibeOn = hapticIntensity > 0
    val heroAccent = if (state.isMicroBreak) cs.tertiary else cs.primary
    val heroContent = if (state.isMicroBreak) cs.onTertiary else cs.onPrimary
    val vibeBg by animateColorAsState(
        targetValue = if (vibeOn) cs.tertiaryContainer else cs.secondaryContainer,
        animationSpec = tween(220),
        label = "vibeBtnBg",
    )
    val vibeFg by animateColorAsState(
        targetValue = if (vibeOn) cs.onTertiaryContainer else cs.onSecondaryContainer,
        animationSpec = tween(220),
        label = "vibeBtnFg",
    )

    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xl),
    ) {
        // 左键：停止
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 12.dp),
        ) {
            TempoSideCircleButton(
                enabled = !state.idle,
                onClick = onStop,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "停止",
                    tint = cs.onSecondaryContainer,
                    modifier = Modifier.size(UiTokens.Size.IconMd),
                )
            }
            Text(
                text = "停止",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }

        // 中键：M3 Expressive 弹性形变暂停/继续
        TempoHeroPlayButton(
            running = state.active && !state.paused,
            accentColor = heroAccent,
            contentColor = heroContent,
            contentDescription = if (state.paused) "继续" else "暂停",
            onClick = onTogglePlay,
        )

        // 右键：实时轻震开关（看网课不漏听）
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(vibeBg)
                    .clickable(role = Role.Switch, onClick = onToggleVibrate),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Vibration,
                    contentDescription = if (vibeOn) "关闭轻震" else "开启轻震",
                    tint = vibeFg,
                    modifier = Modifier.size(UiTokens.Size.IconMd),
                )
            }
            Text(
                text = if (vibeOn) "轻震 $hapticIntensity%" else "轻震关",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = if (vibeOn) cs.tertiary else cs.onSurfaceVariant,
                fontWeight = if (vibeOn) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun PromptBottomStatusSlot(
    standaloneFlow: StateFlow<StandaloneUi>,
    hapticIntensity: Int,
    onPreview: (String) -> Unit,
) {
    val initial = remember(standaloneFlow) { standaloneFlow.value.toBottomStatusState() }
    val state by remember(standaloneFlow) {
        standaloneFlow.map { it.toBottomStatusState() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = initial)
    PromptBottomStatusCard(
        state = state,
        hapticIntensity = hapticIntensity,
        onPreview = { onPreview(state.soundFirstId) },
    )
}

private fun StandaloneUi.toBottomStatusState(): PromptBottomStatusState {
    val isMicroBreak = microBreakRemainingSeconds != null && !paused
    return PromptBottomStatusState(
        isMicroBreak = isMicroBreak,
        microBreakRemainingSeconds = if (isMicroBreak) microBreakRemainingSeconds else null,
        nextPromptMinutes = if (isMicroBreak) null else nextPromptInSeconds?.let { (it + 59) / 60 },
        firedChimeCount = firedChimeCount,
        soundLabel = soundLabel,
        soundFirstId = soundFirstId,
    )
}

@Composable
private fun PromptBottomStatusCard(
    state: PromptBottomStatusState,
    hapticIntensity: Int,
    onPreview: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isMicroBreak = state.isMicroBreak
    val nextPrimary = when {
        isMicroBreak -> "微休息 ${state.microBreakRemainingSeconds} 秒"
        state.nextPromptMinutes != null -> "约 ${state.nextPromptMinutes} 分钟内"
        else -> "本段已无待播"
    }
    val nextSub = when {
        isMicroBreak -> "第二声响后继续"
        state.nextPromptMinutes != null -> "随机区间 · 不盯表"
        else -> "等待本次计时结束"
    }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(UiTokens.Spacing.Md),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                // 左格：下一次提示（外卡 24dp - 内边距 12dp = 12dp 严格同心）
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                        .background(cs.surfaceContainerLow)
                        .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Md),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "下一次提示",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = nextPrimary,
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = if (isMicroBreak) cs.tertiary else cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = nextSub,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 右格：本轮已响 + 混音状态
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                        .background(cs.surfaceContainerLow)
                        .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Md),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "本轮已提示",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = "${state.firedChimeCount} 次",
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        text = if (hapticIntensity > 0) "网课混音 · 轻震 $hapticIntensity%" else "网课混音 · 仅声音",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurfaceVariant.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UiTokens.Spacing.Xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "提示音：${state.soundLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.size(UiTokens.Spacing.Sm))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(cs.surfaceContainerLow)
                        .clickable(role = Role.Button, onClick = onPreview)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "试听",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                    )
                }
            }
        }
    }
}
