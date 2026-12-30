package com.huelpocket.app.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.focus.FocusPromptSound
import com.huelpocket.app.focus.PromptGuard
import com.huelpocket.app.focus.PromptPairPreset
import com.huelpocket.app.focus.RandomPromptConfig
import com.huelpocket.app.focus.RandomPrompts
import com.huelpocket.app.focus.StartResult
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.LowMediaVolumeHint
import com.huelpocket.app.ui.components.RangeWheelPickerSheet
import com.huelpocket.app.ui.components.SingleWheelPickerSheet
import com.huelpocket.app.ui.components.clampRangePair
import com.huelpocket.app.ui.components.rememberAlarmPermissionGate
import com.huelpocket.app.ui.components.rememberIsResumed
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
 * 独立随机提示音首页（结构化精修版）：
 * - 对齐设置页（CampusScreen）的分组标题 + 细分割线无套娃秩序；
 * - 严格遵守同心圆角（外卡 24dp / 内格与滑轨 12dp / 小按钮 8–10dp / 底部主按钮 16dp）；
 * - 彻底去除突兀的长条椭圆按钮与硬描边 FilterChip，触感轻震默认收起显示震级、点击展开直滑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptStandaloneScreen(
    onBack: () -> Unit = {},
    onOpenRunning: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    val form by vm.promptForm.collectAsStateWithLifecycle()
    val rp = form.config
    val guard by vm.promptGuard.collectAsStateWithLifecycle()
    val standaloneActive by vm.standaloneActive.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    val isResumed = rememberIsResumed()
    val alarmGate = rememberAlarmPermissionGate()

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

    var firstSound by rememberSaveable { mutableStateOf("") }
    var secondSound by rememberSaveable { mutableStateOf("") }
    var soundsDirty by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(form.config.soundId, form.config.soundIdSecond) {
        if (!soundsDirty) {
            firstSound = FocusPromptSound.of(form.config.soundId).stableId
            secondSound = FocusPromptSound.of(form.config.soundIdSecond).stableId
        }
    }

    DisposableEffect(Unit) {
        onDispose { vm.releasePromptPreview() }
    }

    val activePreset = if (firstSound.isNotEmpty() && secondSound.isNotEmpty()) {
        PromptPairPreset.of(firstSound, secondSound)
    } else {
        null
    }
    var activeWheel by remember { mutableStateOf<PromptParamField?>(null) }
    var conflict by remember { mutableStateOf<StartResult.Conflict?>(null) }
    var pickerFor by remember { mutableStateOf<Int?>(null) }
    var pendingConfig by remember { mutableStateOf<RandomPromptConfig?>(null) }
    var pendingReplace by remember { mutableStateOf(false) }

    val running = standaloneActive
    val activeAtEntry = remember { standaloneActive }
    var jumped by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(standaloneActive) {
        if (standaloneActive && !activeAtEntry && !jumped) {
            jumped = true
            onOpenRunning()
        }
    }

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
            vibrateOnPrompt = form.hapticIntensity > 0,
        )
        return clean.duration to config
    }

    val nowMs = System.currentTimeMillis()
    val estEndLabel = remember(nowMs / 30_000L, duration) {
        formatEstimatedEndTime(nowMs, duration * 60, paused = false)
    }
    val estMinCount = remember(duration, rpMax) { (duration / rpMax.coerceAtLeast(1)).coerceAtLeast(1) }
    val estMaxCount = remember(duration, rpMin, estMinCount) {
        (duration / rpMin.coerceAtLeast(1)).coerceAtLeast(estMinCount)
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
        bottomBar = {
            // 底部安全区吸底大号 16dp 柔角主按钮（告别卡内香肠椭圆按钮与底部空洞）
            val ctaShape = RoundedCornerShape(16.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Md),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                if (!running) {
                    LowMediaVolumeHint()
                    Button(
                        onClick = {
                            if (!isResumed) return@Button
                            val (dur, config) = readConfig()
                            alarmGate.runWithPermission {
                                vm.saveRandomPrompts(config)
                                pendingConfig = config
                                pendingReplace = false
                                pickerFor = dur
                            }
                        },
                        shape = ctaShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "开始随机提示",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                    ) {
                        Button(
                            onClick = onOpenRunning,
                            shape = ctaShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                        ) {
                            Text(
                                text = "查看进行中",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        FilledTonalButton(
                            onClick = { vm.stopStandalonePrompt() },
                            shape = ctaShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = cs.secondaryContainer,
                                contentColor = cs.onSecondaryContainer,
                            ),
                            modifier = Modifier.height(52.dp),
                            contentPadding = PaddingValues(horizontal = 24.dp),
                        ) {
                            Text(
                                text = "停止",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = UiTokens.Spacing.Lg,
                end = UiTokens.Spacing.Lg,
                top = UiTokens.Spacing.Xs,
                bottom = UiTokens.Spacing.Xl,
            ),
        ) {
            // ══════════ 分组一：节律（24dp 外卡 + 12dp 内边距 → 12dp 严格同心内格） ══════════
            item(key = "sec_rhythm") {
                PromptSectionHeader("节律", first = true)
            }
            item(key = "params") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(UiTokens.Spacing.Md),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // 顶行极简预期摘要（纯文字，无椭圆套娃）
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = UiTokens.Spacing.Xs),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (estMinCount == estMaxCount) {
                                    "预计 $estMinCount 次随机提醒"
                                } else {
                                    "预计 $estMinCount–$estMaxCount 次随机提醒"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = estEndLabel,
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = cs.onSurfaceVariant,
                            )
                        }

                        // 三列无描边同心数值格（12dp 圆角）
                        Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm)) {
                            CompactParamTile(
                                label = "总时长",
                                value = duration.toString(),
                                unit = "分钟",
                                modifier = Modifier.weight(1f),
                                onClick = { activeWheel = PromptParamField.DURATION },
                            )
                            CompactParamTile(
                                label = "随机间隔",
                                value = "$rpMin–$rpMax",
                                unit = "分钟",
                                modifier = Modifier.weight(1f),
                                onClick = { activeWheel = PromptParamField.INTERVAL },
                            )
                            CompactParamTile(
                                label = "微休息",
                                value = rest.toString(),
                                unit = "秒",
                                modifier = Modifier.weight(1f),
                                onClick = { activeWheel = PromptParamField.REST },
                            )
                        }
                    }
                }
            }

            // ══════════ 分组二：声音与触感（纯细分割线列表，彻底去长椭圆与套娃） ══════════
            item(key = "sec_sound") {
                PromptSectionHeader("声音与触感")
            }
            item(key = "sounds") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = UiTokens.Spacing.Lg)) {
                        // 行 1 · 搭配方案（10dp 柔和无边框分段条）
                        val presets = PromptPairPreset.entries
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "搭配",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                )
                                if (activePreset == null) {
                                    Text(
                                        text = "自定义",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.primary,
                                    )
                                }
                            }
                            TonalSegmentedBar(
                                labels = presets.map { it.label },
                                selectedIndex = presets.indexOf(activePreset),
                                onSelect = { idx ->
                                    val preset = presets[idx]
                                    firstSound = preset.first.stableId
                                    secondSound = preset.second.stableId
                                    soundsDirty = true
                                    vm.saveRandomPrompts(
                                        rp.copy(
                                            soundId = firstSound,
                                            soundIdSecond = secondSound,
                                        ),
                                    )
                                },
                            )
                        }

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.36f))

                        // 行 2 · 第一声（纯净列表行：纯文字下拉 + 竖细线 + 8dp 方形试听图标）
                        EditorialSoundRow(
                            title = "第一声",
                            subtitle = "闭眼微休",
                            selected = firstSound,
                            onSelect = { picked ->
                                firstSound = picked.stableId
                                soundsDirty = true
                                vm.saveRandomPrompts(rp.copy(soundId = firstSound))
                            },
                            onPreview = { vm.previewPromptTone(it) },
                        )

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.36f))

                        // 行 3 · 第二声（像素级严格对齐行 2）
                        EditorialSoundRow(
                            title = "第二声",
                            subtitle = "睁眼继续",
                            selected = secondSound,
                            onSelect = { picked ->
                                secondSound = picked.stableId
                                soundsDirty = true
                                vm.saveRandomPrompts(rp.copy(soundIdSecond = secondSound))
                            },
                            onPreview = { vm.previewPromptTone(it) },
                        )

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.36f))

                        // 行 4 · 触感轻震（默认收起显示震级，点击展开由淡到深 10 格直滑）
                        CollapsibleHapticRow(
                            intensity = form.hapticIntensity,
                            onIntensityChange = vm::setHapticIntensity,
                        )
                    }
                }
            }

            // 仅在真正降级/出错时展示简洁提示条，空闲态零干扰
            val isGuardError = guard == PromptGuard.DEGRADED || guard == PromptGuard.ERROR
            if (isGuardError) {
                item(key = "guard_error") {
                    Spacer(Modifier.height(UiTokens.Spacing.Md))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                            .background(cs.errorContainer)
                            .padding(horizontal = UiTokens.Spacing.Md, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(cs.onErrorContainer),
                        )
                        Text(
                            text = if (guard == PromptGuard.DEGRADED) {
                                "${guard.label} · 可能略有延迟"
                            } else {
                                "${guard.label} · 请检查通知与媒体音量"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onErrorContainer,
                        )
                    }
                }
            }
        }
    }

    // 冲突弹窗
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

    // 选科目抽屉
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
                    onStarted = {},
                )
            },
        )
    }

    // 滚轮面板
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

    LaunchedEffect(form.noticeSeen) {
        if (!form.noticeSeen) {
            vm.markRandomPromptsNoticeSeen()
        }
    }
}

@Composable
private fun PromptSectionHeader(title: String, first: Boolean = false) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(
            start = UiTokens.Spacing.Xs,
            top = if (first) UiTokens.Spacing.Xs else UiTokens.Spacing.Lg,
            bottom = UiTokens.Spacing.Sm,
        ),
    )
}

/** 无描边同心 12dp 参数数值格（外卡 24dp - 内边距 12dp = 12dp） */
@Composable
private fun CompactParamTile(
    label: String,
    value: String,
    unit: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
            .background(cs.surfaceContainerLow)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 13.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFeatureSettings = "tnum",
                letterSpacing = (-0.5).sp,
            ),
            color = cs.onSurface,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = unit,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = cs.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * 纯净无边框音色选择行（彻底替代原先突兀的长条椭圆 OutlinedButton）：
 * 左「声部标题 + 简短用途」｜右「纯文字音色名 ▾」+ 竖细线 + `8dp` 柔角试听小方钮。
 */
@Composable
private fun EditorialSoundRow(
    title: String,
    subtitle: String,
    selected: String,
    onSelect: (FocusPromptSound) -> Unit,
    onPreview: (FocusPromptSound) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val current = FocusPromptSound.of(selected)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.DropdownList) { expanded = true }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = current.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = "选择音色",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }

                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = cs.surfaceContainerHigh,
                ) {
                    FocusPromptSound.entries.forEach { sound ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    sound.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (sound == current) cs.primary else cs.onSurface,
                                )
                            },
                            onClick = {
                                expanded = false
                                onSelect(sound)
                                onPreview(sound)
                            },
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(16.dp)
                    .background(cs.outlineVariant.copy(alpha = 0.42f)),
            )

            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(cs.surfaceContainerLow)
                    .clickable(role = Role.Button) { onPreview(current) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = "试听${current.label}",
                    tint = cs.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
