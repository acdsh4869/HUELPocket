package com.huelpocket.app.ui.focus

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.ui.components.LowMediaVolumeHint
import com.huelpocket.app.ui.components.PromptHelpCard
import com.huelpocket.app.focus.FocusPromptSound
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.RandomPrompts
import com.huelpocket.app.focus.StartResult
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.RangeWheelPickerSheet
import com.huelpocket.app.ui.components.SingleWheelPickerSheet
import com.huelpocket.app.ui.components.WheelValueTile
import com.huelpocket.app.ui.components.clampRangePair
import com.huelpocket.app.ui.components.rememberAlarmPermissionGate
import com.huelpocket.app.ui.components.rememberIsResumed
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.app.focus.PromptPairPreset
import com.huelpocket.app.ui.theme.UiTokens

/**
 * 随机提示音里「可被用户改」的三个数值字段。
 *
 * 改哪一格就按哪一格的耦合规则收敛（见 [normalizePromptParams]），
 * 这也是滚轮面板与设置卡片之间的唯一通信协议。
 */
internal enum class PromptParamField { DURATION, REST, INTERVAL }

/** 随机提示音的四项数值参数（本次时长 / 最短间隔 / 最长间隔 / 微休息）。 */
internal data class PromptParams(
    val duration: Int,
    val minMinutes: Int,
    val maxMinutes: Int,
    val restSeconds: Int,
)

/**
 * 把一份提示音参数整理成「一定能开跑」的样子。
 *
 * 三条硬不变量：`2 <= duration <= MAX_MINUTES`、`1 <= min <= max <= MAX_MINUTES`、
 * `min <= MAX_MINUTES - 1` 且 `min < duration`（否则时长里一个间隔都放不下，
 * 老版本遗留的 `duration = 1` 脏数据就是靠这条兜住的）。
 *
 * [changed] 决定越界时牺牲哪一端：改时长就下调最短间隔，改间隔就抬高时长。
 */
internal fun normalizePromptParams(
    duration: Int,
    minMinutes: Int,
    maxMinutes: Int,
    restSeconds: Int,
    changed: PromptParamField,
): PromptParams {
    val maxMinutesLimit = RandomPromptConfig.MAX_MINUTES
    var safeDuration = duration.coerceIn(2, maxMinutesLimit)
    val safeRest = restSeconds.coerceIn(
        RandomPromptConfig.MIN_REST_SECONDS,
        RandomPromptConfig.MAX_REST_SECONDS,
    )

    // 先把双列区间本身收紧：下限最多 MAX-1，永远给时长留出 1 分钟
    val (rawLo, rawHi) = clampRangePair(
        minVal = minMinutes,
        maxVal = maxMinutes,
        changedMin = changed != PromptParamField.DURATION,
        boundsMin = 1,
        boundsMax = maxMinutesLimit,
    )
    var lo = rawLo.coerceIn(1, maxMinutesLimit - 1)
    var hi = rawHi.coerceIn(lo, maxMinutesLimit)

    when (changed) {
        PromptParamField.DURATION -> {
            if (lo >= safeDuration) {
                lo = (safeDuration - 1).coerceAtLeast(1)
            }
            hi = hi.coerceIn(lo, maxMinutesLimit)
        }
        PromptParamField.INTERVAL -> {
            if (safeDuration <= lo) {
                safeDuration = (lo + 1).coerceAtMost(maxMinutesLimit)
            }
        }
        PromptParamField.REST -> Unit
    }

    // 收尾自洽：无论上面走了哪条分支，都不允许留下「时长放不下一个间隔」的组合
    if (safeDuration <= lo) safeDuration = (lo + 1).coerceAtMost(maxMinutesLimit)
    if (hi < lo) hi = lo
    if (hi > maxMinutesLimit) hi = maxMinutesLimit

    return PromptParams(
        duration = safeDuration,
        minMinutes = lo,
        maxMinutes = hi,
        restSeconds = safeRest,
    )
}

/**
 * 卡片内边距。三张卡统一用这个值，左右边缘才对得齐。
 */
private val CardPadding = UiTokens.Spacing.Lg

/**
 * 卡片之间 / 卡片内分组的垂直间距。
 *
 * 三个区块（参数设置 / 提示音与启动 / 原理与使用方法）各占一张卡，
 * 卡间 16dp；卡内分成若干组，组间 [GroupGap]、组内 [InnerGap] ——
 * 靠间距差建立层级，不额外堆小标题也能看出结构。
 */
private val CardGap = UiTokens.Spacing.Lg
private val GroupGap = UiTokens.Spacing.Lg
private val InnerGap = UiTokens.Spacing.Md

/**
 * 独立随机提示音页：不依赖番茄钟，自己起一段「到点响两声」的会话：
 * 第一声提示歇一下，[RandomPromptConfig.restSeconds] 秒后第二声提示继续。
 *
 * 边界（刻意的）：
 *  - 与番茄钟共用同一个 [com.huelpocket.app.focus.PromptEngine]，
 *    同一时刻只能有一个提示会话，第二个要来时弹窗让用户选，不静默覆盖；
 *  - 会话本身**会**写一条专注记录（见 beginSession），所以底部说明里如实写明。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptStandaloneScreen(
    onBack: () -> Unit = {},
    onOpenRunning: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    // 只订阅本页真正用到的偏好（本次时长 / 随机提示配置 / 注意事项已读）。
    // 以前订阅整份 vm.state —— 那是个 5 路 combine（含 400 天全量统计），
    // 番茄钟每 500ms 跳一次都会把这页一起重组、重算，而这里一个字段都用不到。
    val form by vm.promptForm.collectAsStateWithLifecycle()
    val rp = form.config
    val guard by vm.promptGuard.collectAsStateWithLifecycle()
    val standalone by vm.standalone.collectAsStateWithLifecycle()

    // 本页只在 RESUMED（用户真的在看这一页）时才允许「开始」。
    // 与主题页同一个问题：退场淡出期间本页仍在组合树里、还绘制在上层，
    // 那 700ms 内点一下会命中早已看不见的按钮。
    val isResumed = rememberIsResumed()
    // 「开始」前先过闹钟权限闸门：没通知/精准闹钟权限就地弹场景化弹窗，
    // 不跳页、不打断输入
    val alarmGate = rememberAlarmPermissionGate()

    // ── 滚轮参数状态 ────────────────────────────────────────────────
    //
    // 「paramsDirty」保留冷启动防吞值逻辑：DataStore 是异步的，首帧拿到的是
    // [PromptForm] 默认值（90/3/8/10），真实值稍后才到。用户没改过时跟随外部真值；
    // 一旦用户通过滚轮确认过新值，立即落盘且不再被旧回流覆盖。
    var duration by rememberSaveable { mutableIntStateOf(form.sessionMinutes) }
    var rpMin by rememberSaveable { mutableIntStateOf(form.config.minMinutes) }
    var rpMax by rememberSaveable { mutableIntStateOf(form.config.maxMinutes) }
    var rest by rememberSaveable { mutableIntStateOf(form.config.restSeconds) }
    var paramsDirty by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(form.sessionMinutes, form.config.minMinutes, form.config.maxMinutes, form.config.restSeconds) {
        if (!paramsDirty) {
            duration = form.sessionMinutes
            rpMin = form.config.minMinutes
            rpMax = form.config.maxMinutes
            rest = form.config.restSeconds
        }
    }

    /** 滚轮确认后统一收敛合法区间并立刻写盘（不碰 enabled 与音色）。 */
    fun commitParams(
        edited: PromptParamField,
        nextDuration: Int = duration,
        nextMin: Int = rpMin,
        nextMax: Int = rpMax,
        nextRest: Int = rest,
    ) {
        val clean = normalizePromptParams(
            duration = nextDuration,
            minMinutes = nextMin,
            maxMinutes = nextMax,
            restSeconds = nextRest,
            changed = edited,
        )
        duration = clean.duration
        rpMin = clean.minMinutes
        rpMax = clean.maxMinutes
        rest = clean.restSeconds
        paramsDirty = true
        vm.savePromptInputs(clean.duration, clean.minMinutes, clean.maxMinutes, clean.restSeconds)
    }

    // 两声的选择：同样跟随外部真值，用户改过就不再被覆盖。
    // 旧配置里的 legacy id 由 FocusPromptSound.of 映射到新素材。
    var firstSound by rememberSaveable { mutableStateOf("") }
    var secondSound by rememberSaveable { mutableStateOf("") }
    var soundsDirty by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(form.config.soundId, form.config.soundIdSecond) {
        if (!soundsDirty) {
            firstSound = FocusPromptSound.of(form.config.soundId).stableId
            secondSound = FocusPromptSound.of(form.config.soundIdSecond).stableId
        }
    }

    // 离开页面时释放试听资源（SoundPool 的解码缓存与音频输出）
    DisposableEffect(Unit) {
        onDispose { vm.releasePromptPreview() }
    }

    // 当前搭配命中哪个预设；没命中就是「自定义」（null）。
    // 这是纯推导，不额外存「用户点过哪个预设」—— 手动改任一声高亮自然就掉了。
    val activePreset = if (firstSound.isNotEmpty() && secondSound.isNotEmpty()) {
        PromptPairPreset.of(firstSound, secondSound)
    } else {
        null
    }
    var activeWheel by remember { mutableStateOf<PromptParamField?>(null) }
    var conflict by remember { mutableStateOf<StartResult.Conflict?>(null) }
    // 非 null = 用户点了开始、等着选科目；值是要开始的时长（分钟）
    var pickerFor by remember { mutableStateOf<Int?>(null) }
    // 选完科目后真正要用的配置（科目属于本次会话，不是全局设置）
    var pendingConfig by remember { mutableStateOf<RandomPromptConfig?>(null) }
    // 是否来自冲突弹窗「替换并开始」：延后到选科目确认后再原子替换，取消抽屉不误杀原会话
    var pendingReplace by remember { mutableStateOf(false) }

    // 只看独立会话自身是否激活：番茄钟跟随模式的提示音不该隐藏本页「开始」或误跳空壳倒计时页
    val running = standalone.active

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

    /** 把当前滚轮数值整理为必合法的配置（旧版本遗留的脏值也会先 normalize 兜底）。 */
    fun readConfig(): Pair<Int, RandomPromptConfig> {
        val clean = normalizePromptParams(
            duration = duration,
            minMinutes = rpMin,
            maxMinutes = rpMax,
            restSeconds = rest,
            changed = PromptParamField.DURATION,
        )
        val config = RandomPromptConfig(
            enabled = true,
            minMinutes = clean.minMinutes,
            maxMinutes = clean.maxMinutes,
            restSeconds = clean.restSeconds,
            soundId = firstSound.ifBlank { RandomPrompts.FIXED_FIRST_SOUND.stableId },
            soundIdSecond = secondSound.ifBlank { RandomPrompts.FIXED_SECOND_SOUND.stableId },
        )
        return clean.duration to config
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
        // LazyColumn 而不是 Column + verticalScroll：下方的「原理 / 使用方法」卡片很长，
        // 一次性组合的话（尤其是 GlassCard 的 rim 渐变 + 阴影 BlurMaskFilter）进页就付成本。
        // 间距用 contentPadding + Arrangement.spacedBy 表达，与原来完全一致。
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Xs),
            verticalArrangement = Arrangement.spacedBy(CardGap),
        ) {
            // ══════════ 区块一：参数设置 ══════════
            item(key = "params") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(CardPadding)) {

                        // 顶行 50/50 两个单值卡，底行全宽联动区间卡：点击弹出仿苹果滚轮，告别弹键盘。
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            WheelValueTile(
                                label = "本次时长",
                                valueText = duration.toString(),
                                unitText = "分钟",
                                modifier = Modifier.weight(1f),
                                onClick = { activeWheel = PromptParamField.DURATION },
                            )
                            WheelValueTile(
                                label = "微休息",
                                valueText = rest.toString(),
                                unitText = "秒",
                                modifier = Modifier.weight(1f),
                                onClick = { activeWheel = PromptParamField.REST },
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        WheelValueTile(
                            label = "随机间隔",
                            valueText = "$rpMin – $rpMax",
                            unitText = "分钟",
                            supportingText = "最短 – 最长",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { activeWheel = PromptParamField.INTERVAL },
                        )

                        Spacer(Modifier.height(InnerGap))

                        Text(
                            text = "每隔 $rpMin–$rpMax 分钟随机提示一次，每次微休息 $rest 秒（点击上方卡片滚动调节）。",
                            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 18.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        )
                    }
                }
            }

            // ══════════ 区块二：提示音与启动 ══════════
            item(key = "sounds") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(CardPadding)) {

                        // ── 预设搭配组：横向可点击胶囊 ──
                        // 选中态是推导出来的（当前两声恰好等于哪个预设），不是另一个独立开关，
                        // 所以手动改任一声后高亮自动消失，不会出现「高亮说是经典、实际却是别的音」这种谎话。
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 「自定义」放**最前面**：三个预设胶囊几乎占满一屏宽，
                            // 放到末尾时它会被 horizontalScroll 推到屏幕外 ——
                            // 用户手动改完音色后什么反馈也看不到，以为没生效。
                            // 放在最前面且用选中态样式，一眼就知道「你现在是自由搭配」。
                            if (activePreset == null) {
                                FilterChip(
                                    selected = true,
                                    onClick = {},
                                    enabled = false,
                                    label = { Text("自定义", style = MaterialTheme.typography.labelMedium) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        disabledSelectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        disabledLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    ),
                                )
                            }
                            PromptPairPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = activePreset == preset,
                                    onClick = {
                                        firstSound = preset.first.stableId
                                        secondSound = preset.second.stableId
                                        soundsDirty = true
                                        // 立即落盘：用户只是调音色、不一定要开始专注，但选择得留着
                                        vm.saveRandomPrompts(
                                            rp.copy(
                                                soundId = firstSound,
                                                soundIdSecond = secondSound,
                                            ),
                                        )
                                    },
                                    label = {
                                        Text(
                                            if (preset == PromptPairPreset.DEFAULT) "${preset.label}（默认）" else preset.label,
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    },
                                )
                            }
                        }

                        Spacer(Modifier.height(GroupGap))

                        // ── 两行声部：左标签 / 中下拉 / 右试听 ──
                        // 两行用同一套宽度分配，所以三个控件在垂直方向严格对齐，不会错位。
                        SoundRow(
                            title = "第一声（歇一下）",
                            selected = firstSound,
                            onSelect = { picked ->
                                firstSound = picked.stableId
                                soundsDirty = true
                                vm.saveRandomPrompts(rp.copy(soundId = firstSound))
                            },
                            onPreview = { vm.previewPromptTone(it) },
                        )

                        Spacer(Modifier.height(12.dp))

                        SoundRow(
                            title = "第二声（继续）",
                            selected = secondSound,
                            onSelect = { picked ->
                                secondSound = picked.stableId
                                soundsDirty = true
                                vm.saveRandomPrompts(rp.copy(soundIdSecond = secondSound))
                            },
                            onPreview = { vm.previewPromptTone(it) },
                        )

                        Spacer(Modifier.height(InnerGap))

                        Text(
                            text = "第一声闭眼微休 $rest 秒，第二声继续",
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(Modifier.height(GroupGap))

                        // 状态只说真话：guard 是引擎上报的真实状态，不是"看起来在跑"
                        Text(
                            text = when (guard) {
                                PromptGuard.DEGRADED -> "状态：${guard.label}，可能延迟几分钟"
                                PromptGuard.ERROR -> "状态：${guard.label}（原因见下方说明）"
                                else -> "状态：${guard.label}"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = when (guard) {
                                PromptGuard.DEGRADED, PromptGuard.ERROR -> MaterialTheme.colorScheme.error
                                PromptGuard.RUNNING -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )

                        // 状态与主按钮之间 12dp：一个是「读数」一个是「操作」，贴太近按钮会像状态的一部分
                        Spacer(Modifier.height(12.dp))

                        // 媒体音量过低时提前告知：不然用户会以为是提示音坏了
                        if (!running) {
                            LowMediaVolumeHint()
                            Spacer(Modifier.height(12.dp))
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (!running) {
                                Button(
                                    onClick = {
                                        if (!isResumed) return@Button
                                        val (dur, config) = readConfig()
                                        // 真正开跑前过闹钟权限闸门：缺权限就地弹窗，
                                        // 选科目抽屉与冲突弹窗一律延后到权限处理完之后
                                        alarmGate.runWithPermission {
                                            vm.saveRandomPrompts(config)
                                            // 先选科目再真的开始：科目是每段会话的选择，不是全局设置
                                            pendingConfig = config
                                            pendingReplace = false
                                            pickerFor = dur
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("开始") }
                            } else {
                                // 会话在跑（用户是回头进来的，不是刚点的开始）：先去全屏页看倒计时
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
                    }
                }
            }

            // ══════════ 区块三：原理与使用方法 ══════════
            // 单独一个 item：它在首屏之外，LazyColumn 不会提前组合它
            item(key = "help") { PromptHelpCard() }

            item(key = "tail") { Spacer(Modifier.height(32.dp)) }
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
                    conflict = null
                    // 保留用户当前选择的音色，且把替换动作延后到「选科目确认」后再原子执行，
                    // 避免取消选科目抽屉时已把原有运行中的会话误杀。
                    val (dur, cfg) = readConfig()
                    pickerFor = dur
                    pendingConfig = cfg
                    pendingReplace = true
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
                pendingReplace = false
            },
            onConfirm = { tagId, tagName ->
                val cfg = pickerCfg.copy(
                    tagId = tagId ?: 0L,
                    tagName = tagName,
                )
                val doReplace = pendingReplace
                pickerFor = null
                pendingConfig = null
                pendingReplace = false
                vm.saveRandomPrompts(cfg)
                vm.startStandalone(
                    durationMinutes = pickerMinutes,
                    config = cfg,
                    replace = doReplace,
                    onConflict = { conflict = it },
                    onStarted = { /* 跳转由上面的 activeAtEntry 逻辑负责 */ },
                )
            },
        )
    }

    // 参数滚轮面板：三种参数各弹专属滚轮，确认即归一化并写盘
    when (activeWheel) {
        PromptParamField.DURATION -> {
            SingleWheelPickerSheet(
                title = "本次时长",
                subtitle = "会话总专注时长（分钟）",
                initialValue = duration,
                min = 2,
                max = RandomPromptConfig.MAX_MINUTES,
                unit = "分钟",
                presets = listOf(25, 45, 60, 90, 120),
                onDismiss = { activeWheel = null },
                onConfirm = { picked ->
                    activeWheel = null
                    commitParams(PromptParamField.DURATION, nextDuration = picked)
                },
            )
        }
        PromptParamField.REST -> {
            SingleWheelPickerSheet(
                title = "微休息时长",
                subtitle = "第一声到第二声之间的闭眼放松秒数",
                initialValue = rest,
                min = RandomPromptConfig.MIN_REST_SECONDS,
                max = RandomPromptConfig.MAX_REST_SECONDS,
                unit = "秒",
                presets = listOf(5, 10, 15, 20, 30),
                onDismiss = { activeWheel = null },
                onConfirm = { picked ->
                    activeWheel = null
                    commitParams(PromptParamField.REST, nextRest = picked)
                },
            )
        }
        PromptParamField.INTERVAL -> {
            RangeWheelPickerSheet(
                title = "随机间隔",
                leftLabel = "最短",
                rightLabel = "最长",
                initialMin = rpMin,
                initialMax = rpMax,
                minBound = 1,
                maxBound = RandomPromptConfig.MAX_MINUTES,
                leftMaxBound = RandomPromptConfig.MAX_MINUTES - 1,
                unit = "分钟",
                presets = listOf(2 to 5, 3 to 8, 5 to 12, 10 to 20),
                presetLabel = { lo, hi -> "$lo–$hi 分" },
                subtitle = { lo, hi -> "每隔 $lo–$hi 分钟随机提示一次" },
                onDismiss = { activeWheel = null },
                onConfirm = { lo, hi ->
                    activeWheel = null
                    commitParams(PromptParamField.INTERVAL, nextMin = lo, nextMax = hi)
                },
            )
        }
        null -> Unit
    }

    // 首次开启主动展示一次注意事项（现在说明卡片常驻，不再需要自动展开）
    LaunchedEffect(form.noticeSeen) {
        if (!form.noticeSeen) {
            vm.markRandomPromptsNoticeSeen()
        }
    }
}

/**
 * 一行声部：左标签（固定宽度）/ 中下拉 / 右试听。
 *
 * 标签用**固定宽度**而不是 weight —— 两行的标题长短不同（「第一声（歇一下）」vs
 * 「第二声（继续）」），若用 weight 则下拉框起点会因文字长度而错位。
 * 定宽 + 下拉框 weight(1f) + 试听按钮定宽，两行的三个控件天然垂直对齐。
 */
@Composable
private fun SoundRow(
    title: String,
    selected: String,
    onSelect: (FocusPromptSound) -> Unit,
    onPreview: (FocusPromptSound) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = FocusPromptSound.of(selected)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(112.dp),
        )

        // 自制的「下拉」：Box + 透明全屏 clickable，比 ExposedDropdownMenuBox 轻很多，
        // 而且在深浅主题下只需控制 containerColor，不会出现 Material 默认灰底不跟主题的问题。
        Box(Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = current.label,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = "选择音色",
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                FocusPromptSound.entries.forEach { sound ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                sound.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (sound == current) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        },
                        onClick = {
                            expanded = false
                            onSelect(sound)
                            // 选完立即试听：用户改音色就是为了听，不用再点一下。
                            // 这里传的是新选中的 sound，而不是闭包里的旧 selected。
                            onPreview(sound)
                        },
                    )
                }
            }
        }

        Spacer(Modifier.width(8.dp))

        // 轻量试听：TextButton 比 OutlinedButton 轻，不会跟旁边的下拉框抢视觉权重
        TextButton(
            onClick = { onPreview(current) },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text("试听", style = MaterialTheme.typography.labelMedium)
        }
    }
}
