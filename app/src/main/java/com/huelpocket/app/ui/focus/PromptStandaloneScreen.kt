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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.text.style.TextDecoration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.ui.components.PromptHelpCard
import com.huelpocket.app.focus.FocusPromptSound
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.RandomPrompts
import com.huelpocket.app.focus.StartResult
import com.huelpocket.app.ui.components.GlassCard
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 卡片内边距。设置卡片和说明卡片统一用这个值，两块卡的左右边缘才对得齐。
 */
private val CardPadding = 20.dp

/**
 * 设置卡片内部的组间距。
 *
 * 卡片里分成三组：① 时长与间隔输入 ② 提示音与试听 ③ 状态、主按钮与底部说明。
 * 组间用 [GroupGap] 拉开，组内用 [InnerGap] —— 靠间距差建立层级，
 * 不额外加小标题也能看出「这是三块」。
 */
private val GroupGap = 20.dp
private val InnerGap = 10.dp

/**
 * 独立随机提示音页：不依赖番茄钟，自己起一段「到点响两声」的会话：
 * 第一声提示歇一下，10 秒后第二声提示继续。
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
    onOpenRunning: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val guard by vm.promptGuard.collectAsStateWithLifecycle()
    val standalone by vm.standalone.collectAsStateWithLifecycle()
    val rp = ui.prefs.randomPrompts

    var duration by remember { mutableStateOf("90") }
    var rpMin by remember { mutableStateOf(rp.minMinutes.toString()) }
    var rpMax by remember { mutableStateOf(rp.maxMinutes.toString()) }
    var conflict by remember { mutableStateOf<StartResult.Conflict?>(null) }
    var invalid by remember { mutableStateOf(false) }
    // 非 null = 用户点了开始、等着选科目；值是要开始的时长（分钟）
    var pickerFor by remember { mutableStateOf<Int?>(null) }
    // 选完科目后真正要用的配置（科目属于本次会话，不是全局设置）
    var pendingConfig by remember { mutableStateOf<RandomPromptConfig?>(null) }

    val running = guard == PromptGuard.RUNNING || guard == PromptGuard.PREPARING || guard == PromptGuard.PAUSED

    // 点「开始」后会话真的跑起来了就跳到全屏倒计时页。
    // 只在"本页开始时还没跑"的情况下跳：从主页再进来时应该看到表单 + 「查看进行中」，不抢焦点。
    val activeAtEntry = remember { standalone.active }
    var jumped by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(standalone.active) {
        if (standalone.active && !activeAtEntry && !jumped) {
            jumped = true
            onOpenRunning()
        }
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
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            // 卡片之间 16dp：设置卡片与「原理与使用方法」卡片需要明确的垂直间隔，
            // 否则两块深色玻璃会连成一片，看不出是两张卡。
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(2.dp))

            // ══════════ 设置卡片 ══════════
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(CardPadding)) {

                    // ── 组 1：时长与间隔 ──────────────────────────────
                    SectionLabel("本次时长")
                    Spacer(Modifier.height(InnerGap))
                    NumberField("时长（分钟）", duration, Modifier.fillMaxWidth()) { duration = it }

                    Spacer(Modifier.height(GroupGap))

                    SectionLabel("随机间隔")
                    Spacer(Modifier.height(InnerGap))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        NumberField("最短（分钟）", rpMin, Modifier.weight(1f)) { rpMin = it }
                        NumberField("最长（分钟）", rpMax, Modifier.weight(1f)) { rpMax = it }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "每段间隔在最短与最长之间随机，默认 3–8 分钟。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(Modifier.height(GroupGap))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(GroupGap))

                    // ── 组 2：提示音与试听 ────────────────────────────
                    SectionLabel("提示音")
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "第一声低沉（提示歇一下）→ 10 秒后第二声清亮（提示继续）",
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(InnerGap))
                    // 两个试听按钮并排、等宽。原来第二个按钮单独占一行且左对齐，
                    // 和第一个错位，看起来像两个不相干的操作；等宽并排后它们明确是一对。
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PreviewButton(
                            label = "试听第一声",
                            modifier = Modifier.weight(1f),
                            onClick = { vm.previewPromptTone(FocusPromptSound.LOW_DING.stableId) },
                        )
                        PreviewButton(
                            label = "试听第二声",
                            modifier = Modifier.weight(1f),
                            onClick = { vm.previewPromptTone(FocusPromptSound.CHIME.stableId) },
                        )
                    }

                    Spacer(Modifier.height(GroupGap))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(GroupGap))

                    // ── 组 3：状态、主按钮、底部说明 ──────────────────
                    if (invalid) {
                        Text(
                            "间隔要满足 1 ≤ 最短 ≤ 最长；时长至少能放下一个间隔",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Spacer(Modifier.height(InnerGap))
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

                    // 状态与按钮之间单独留 12dp：两者一个是「读数」一个是「操作」，
                    // 贴太近会让按钮看起来像是状态的一部分。
                    Spacer(Modifier.height(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!running) {
                            Button(
                                onClick = {
                                    val dur = duration.toIntOrNull() ?: -1
                                    val lo = rpMin.toIntOrNull() ?: -1
                                    val hi = rpMax.toIntOrNull() ?: -1
                                    if (dur < 1 || lo < 1 || hi < lo || lo >= dur) {
                                        invalid = true
                                        return@Button
                                    }
                                    invalid = false
                                    val config = RandomPromptConfig(
                                        enabled = true,
                                        minMinutes = lo,
                                        maxMinutes = hi,
                                        soundId = RandomPrompts.FIXED_FIRST_SOUND.stableId,
                                        soundIdSecond = RandomPrompts.FIXED_SECOND_SOUND.stableId,
                                    )
                                    vm.saveRandomPrompts(config)
                                    // 先选科目再真的开始：科目是每段会话的选择，不是全局设置
                                    pendingConfig = config
                                    pickerFor = dur
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("开始") }
                        } else {
                            // 会话在跑（用户是回头进来的，不是刚点的开始）：先去全屏页看倒计时，
                            // 暂停/停止那里也有；这里保留按钮是因为它就是这个页面原本的操作区
                            Button(
                                onClick = onOpenRunning,
                                modifier = Modifier.weight(1f),
                            ) { Text("查看进行中") }
                            OutlinedButton(
                                onClick = { vm.stopStandalonePrompt() },
                                modifier = Modifier.weight(1f),
                            ) { Text("停止") }
                        }
                    }

                    Spacer(Modifier.height(InnerGap))

                    // 底部说明：12sp + 更淡的颜色，明确是「次要信息」而不是正文。
                    // 原文「会记一条专注记录」读着别扭，改成「会记录一条专注记录」。
                    Text(
                        text = "提示音会话会记录一条专注记录，计入首页热力图和科目统计；" +
                            "停止时按实际时长计入，暂停的时间不计。",
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 18.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
            }

            // ══════════ 原理与使用方法 ══════════
            PromptHelpCard()

            Spacer(Modifier.height(32.dp))
        }
    }

    // 冲突弹窗：第二个会话要启动时明确让用户选，不静默覆盖
    conflict?.let { c ->
        AlertDialog(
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
                TextButton(onClick = {
                    vm.stopStandalonePrompt()
                    conflict = null
                    // 替换后重新走一次"选科目 → 开始"，科目不能被静默丢掉
                    pickerFor = duration.toIntOrNull() ?: 90
                    pendingConfig = RandomPromptConfig(
                        enabled = true,
                        minMinutes = rpMin.toIntOrNull() ?: 3,
                        maxMinutes = rpMax.toIntOrNull() ?: 8,
                        soundId = RandomPrompts.FIXED_FIRST_SOUND.stableId,
                        soundIdSecond = RandomPrompts.FIXED_SECOND_SOUND.stableId,
                    )
                }) { Text("替换并开始") }
            },
            dismissButton = {
                TextButton(onClick = { conflict = null }) { Text("保持原样") }
            },
        )
    }

    // 选科目 → 带科目开始。抽屉关掉后状态立刻清空，避免旋转屏幕重复弹
    val pickerMinutes = pickerFor
    val pickerCfg = pendingConfig
    if (pickerMinutes != null && pickerCfg != null) {
        SubjectPickerSheet(
            initialTagId = rp.tagId.takeIf { it > 0L },
            initialTagName = rp.tagName,
            onDismiss = {
                pickerFor = null
                pendingConfig = null
            },
            onConfirm = { tagId, tagName ->
                val cfg = pickerCfg.copy(
                    tagId = tagId ?: 0L,
                    tagName = tagName,
                )
                pickerFor = null
                pendingConfig = null
                vm.saveRandomPrompts(cfg)
                vm.startStandalone(
                    durationMinutes = pickerMinutes,
                    config = cfg,
                    onConflict = { conflict = it },
                    onStarted = { /* 跳转由上面的 activeAtEntry 逻辑负责 */ },
                )
            },
        )
    }

    // 首次开启主动展示一次注意事项（现在说明卡片常驻，不再需要自动展开）
    LaunchedEffect(Unit) {
        if (!ui.prefs.randomPromptsNoticeSeen) {
            vm.markRandomPromptsNoticeSeen()
        }
    }
}

/** 组标题：比正文重一档、比卡片标题轻一档，用来在卡片内切出三段 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

/** 试听按钮：等宽并排的两个，用描边按钮以区别于主操作 */
@Composable
private fun PreviewButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
