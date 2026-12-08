package com.huelpocket.app.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.focus.PROMPT_SOURCE_LINKS
import com.huelpocket.app.focus.PROMPT_SOURCE_TEXT
import com.huelpocket.app.focus.PROMPT_USAGE_TEXT
import com.huelpocket.app.focus.PROMPT_WHY_TEXT
import com.huelpocket.app.focus.FocusPromptSound
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.StartResult
import com.huelpocket.app.ui.components.GlassCard
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.ui.components.PrimaryButton
import com.huelpocket.app.ui.components.SecondaryButton
import com.huelpocket.app.ui.components.TertiaryButton
import com.huelpocket.app.ui.components.AppAlertDialog
import com.huelpocket.app.ui.components.AppTopBar
import com.huelpocket.bentoui.OdometerStepper
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll

/**
 * 独立随机提示音页：不依赖番茄钟，自己起一段"到点响一声"的会话。
 *
 * 边界（刻意的）：
 *  - 不写 Pomodoro Session、不计入专注时长和统计 —— 这不是专注，只是提醒；
 *  - 与番茄钟共用同一个 [com.huelpocket.app.focus.PromptEngine]，
 *    同一时刻只能有一个提示会话，第二个要来时弹窗让用户选，不静默覆盖。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptStandaloneScreen(
    onBack: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val guard by vm.promptGuard.collectAsStateWithLifecycle()
    val rp = ui.prefs.randomPrompts

    var duration by remember { mutableStateOf(90) }
    var rpMin by remember { mutableStateOf(rp.minMinutes.coerceIn(1, 60)) }
    var rpMax by remember { mutableStateOf(rp.maxMinutes.coerceIn(1, 90)) }
    var sound by remember { mutableStateOf(FocusPromptSound.of(rp.soundId)) }
    var helpOpen by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf<StartResult.Conflict?>(null) }
    var invalid by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    val running = guard == PromptGuard.RUNNING || guard == PromptGuard.PREPARING || guard == PromptGuard.PAUSED

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = Color.Transparent,
        topBar = {
            AppTopBar(
                title = "随机提示音",
                onBack = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("本次时长（分钟）", style = MaterialTheme.typography.labelLarge)
                    OdometerStepper(
                        label = "运行时长",
                        value = duration,
                        range = 5..360,
                        step = 5,
                        unit = "分钟",
                        onValueChange = { duration = it },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text("随机间隔（分钟）", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OdometerStepper(
                            label = "最短",
                            value = rpMin,
                            range = 1..60,
                            step = 1,
                            unit = "分钟",
                            onValueChange = { rpMin = it },
                            modifier = Modifier.weight(1f),
                        )
                        OdometerStepper(
                            label = "最长",
                            value = rpMax,
                            range = 1..90,
                            step = 1,
                            unit = "分钟",
                            onValueChange = { rpMax = it },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Text("提示音", style = MaterialTheme.typography.labelLarge)
                    FocusPromptSound.entries.forEach { s ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sound == s, onClick = { sound = s })
                            Text(s.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            TertiaryButton(onClick = { vm.previewPromptTone(s.stableId) }) {
                                Text("试听", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    if (invalid) {
                        Text(
                            "间隔要满足 1 ≤ 最短 ≤ 最长；时长至少能放下一个间隔",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }

                    // 状态只说真话
                    Text(
                        text = when (guard) {
                            PromptGuard.RUNNING -> "状态：${guard.label}"
                            PromptGuard.PAUSED -> "状态：${guard.label}"
                            PromptGuard.PREPARING -> "状态：${guard.label}"
                            PromptGuard.DEGRADED -> "状态：${guard.label}，可能延迟几分钟"
                            PromptGuard.ERROR -> "状态：${guard.label}（原因见下方说明）"
                            else -> "状态：${guard.label}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when (guard) {
                            PromptGuard.DEGRADED, PromptGuard.ERROR -> MaterialTheme.colorScheme.error
                            PromptGuard.RUNNING -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!running) {
                            PrimaryButton(
                                onClick = {
                                    val dur = duration
                                    val lo = rpMin
                                    val hi = rpMax
                                    if (dur < 1 || lo < 1 || hi < lo || lo >= dur) {
                                        invalid = true
                                        return@PrimaryButton
                                    }
                                    invalid = false
                                    val config = RandomPromptConfig(
                                        enabled = true,
                                        minMinutes = lo,
                                        maxMinutes = hi,
                                        soundId = sound.stableId,
                                    )
                                    vm.saveRandomPrompts(config)
                                    vm.startStandalone(dur, config, onConflict = { conflict = it })
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("开始") }
                        } else {
                            if (guard == PromptGuard.PAUSED) {
                                PrimaryButton(
                                    onClick = { vm.resumeStandalonePrompt() },
                                    modifier = Modifier.weight(1f),
                                ) { Text("继续") }
                            } else {
                                PrimaryButton(
                                    onClick = { vm.pauseStandalonePrompt() },
                                    modifier = Modifier.weight(1f),
                                ) { Text("暂停") }
                            }
                            SecondaryButton(
                                onClick = { vm.stopStandalonePrompt() },
                                modifier = Modifier.weight(1f),
                            ) { Text("停止") }
                        }
                    }

                    Text(
                        "提示音会话独立于番茄钟运行，不写专注记录、不计入统计。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TertiaryButton(onClick = { helpOpen = !helpOpen }) {
                        Text(if (helpOpen) "收起使用说明与原理" else "使用说明与原理")
                    }
                    AnimatedVisibility(visible = helpOpen) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            PROMPT_USAGE_TEXT.forEach { line ->
                                Text(line, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                PROMPT_WHY_TEXT,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                PROMPT_SOURCE_TEXT,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TertiaryButton(onClick = { uriHandler.openUri(PROMPT_SOURCE_LINKS.first()) }) {
                                    Text("来源一", style = MaterialTheme.typography.labelSmall)
                                }
                                TertiaryButton(onClick = { uriHandler.openUri(PROMPT_SOURCE_LINKS[1]) }) {
                                    Text("来源二", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    // 冲突弹窗：第二个会话要启动时明确让用户选，不静默覆盖
    conflict?.let { c ->
        AppAlertDialog(
            onDismissRequest = { conflict = null },
            title = { Text("已有提示会话在运行") },
            text = {
                Text(
                    if (c.currentOwner == com.huelpocket.app.focus.PromptOwner.STANDALONE) {
                        "当前有一段独立随机提示音在运行。要用新会话替换它，还是保持原样？"
                    } else {
                        "随机提示音正在跟随番茄钟运行。要用独立会话替换它（番茄钟计时不受影响），还是保持原样？"
                    },
                    textAlign = TextAlign.Start,
                )
            },
            confirmButton = {
                TertiaryButton(onClick = {
                    vm.stopStandalonePrompt()
                    conflict = null
                    // 替换后重试一次开始
                    val dur = duration
                    val config = RandomPromptConfig(
                        enabled = true,
                        minMinutes = rpMin,
                        maxMinutes = rpMax,
                        soundId = sound.stableId,
                    )
                    vm.startStandalone(dur, config, onConflict = { conflict = it })
                }) { Text("替换并开始") }
            },
            dismissButton = {
                TertiaryButton(contentColor = MaterialTheme.colorScheme.onSurfaceVariant, onClick = { conflict = null }) { Text("保持原样") }
            },
        )
    }

    // 首次开启主动展示一次注意事项
    LaunchedEffect(Unit) {
        if (!ui.prefs.randomPromptsNoticeSeen) {
            helpOpen = true
            vm.markRandomPromptsNoticeSeen()
        }
    }
}
