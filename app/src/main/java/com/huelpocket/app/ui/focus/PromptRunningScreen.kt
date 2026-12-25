package com.huelpocket.app.ui.focus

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.StandaloneUiFactory
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.theme.UiTokens

/**
 * 独立随机提示音的全屏倒计时页。
 *
 * 与番茄钟共用同一套 [TempoTimerDial] 实体感 60 点阵圆盘与圆形控制键；
 * 只读引擎的 [StandaloneUi]：暂停 / 继续 / 停止都交给 [FocusViewModel] 转发给引擎，
 * 页面本身不持有任何计时状态 —— 所以退出这一页会话照样在后台跑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptRunningScreen(
    onBack: () -> Unit = {},
    onFinished: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    val ui by vm.standalone.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    // 停止、时长走完都靠这一条回退（返回键不停止会话）。
    // 先等它真的跑起来过：从表单页跳过来时引擎还没构造完快照，此刻的 idle 不能当"已结束"。
    var seenActive by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui.active) {
        if (ui.active) seenActive = true
    }
    LaunchedEffect(ui.idle, seenActive) {
        if (seenActive && ui.idle) onFinished()
    }
    // 但真没起来（这段放不下提示 / 素材坏了）也不能把用户卡在空倒计时页
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(2_000)
        if (!seenActive && ui.idle) onFinished()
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
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = UiTokens.Spacing.Lg)
                .padding(bottom = UiTokens.Spacing.Xl),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(UiTokens.Spacing.Xs))

            PromptDial(ui)

            // 实体感圆形控制键：左 × 停止 + 中大圆 ▶·⏸ 暂停/继续
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xl),
            ) {
                TempoSideCircleButton(
                    enabled = !ui.idle,
                    onClick = vm::stopStandalonePrompt,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "停止",
                        tint = cs.onSurface,
                        modifier = Modifier.size(UiTokens.Size.IconMd),
                    )
                }

                TempoHeroPlayButton(
                    running = ui.active && !ui.paused,
                    accentColor = cs.primary,
                    contentColor = cs.onPrimary,
                    contentDescription = if (ui.paused) "继续" else "暂停",
                    onClick = {
                        if (ui.paused) vm.resumeStandalonePrompt() else vm.pauseStandalonePrompt()
                    },
                )
            }

            GlassCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(UiTokens.Spacing.Lg),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                ) {
                    Text(
                        text = StandaloneUiFactory.nextPromptMinutesText(ui.nextPromptInSeconds),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = "提示音：${ui.soundLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(UiTokens.Spacing.Xl))
        }
    }
}

/** 实体感 60 点阵圆盘（自适应 HH:MM:SS 与 MM:SS，颜色全走主题） */
@Composable
private fun PromptDial(ui: StandaloneUi) {
    val cs = MaterialTheme.colorScheme
    val nowMs = System.currentTimeMillis()
    val endTimeLabel = remember(nowMs / 15_000L, ui.remainingSeconds, ui.paused) {
        formatEstimatedEndTime(nowMs, ui.remainingSeconds, ui.paused)
    }

    TempoTimerDial(
        timeText = StandaloneUiFactory.formatHms(ui.remainingSeconds),
        statusLabel = if (ui.paused) "随机提示 · 已暂停" else ui.guard.label,
        progress = ui.progress,
        idle = ui.idle,
        paused = ui.paused,
        accentColor = cs.primary,
        endTimeLabel = endTimeLabel,
    )
}
