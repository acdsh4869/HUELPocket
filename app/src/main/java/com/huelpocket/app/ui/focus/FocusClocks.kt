package com.huelpocket.app.ui.focus

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.app.focus.PromptHaptics
import com.huelpocket.app.ui.theme.UiTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * 顶部栏一键切换表盘风格按钮（10dp 克制柔角，避免与下方卡片产生椭圆违和）。
 */
@Composable
fun ClockStyleSwitchPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(cs.secondaryContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.SwapHoriz,
            contentDescription = null,
            tint = cs.onSecondaryContainer,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSecondaryContainer,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 无边框克制分段选择器（10dp 外槽 + 3dp 内边距 → 7dp 同心高亮块），
 * 用于替代带硬描边的 FilterChip 与全椭圆 SegmentedButton。
 */
@Composable
fun TonalSegmentedBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val outerShape = RoundedCornerShape(10.dp)
    val innerShape = RoundedCornerShape(7.dp)

    Row(
        modifier = modifier
            .clip(outerShape)
            .background(cs.surfaceContainerLow)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val itemBg by animateColorAsState(
                targetValue = if (selected) cs.secondaryContainer else Color.Transparent,
                animationSpec = tween(160),
                label = "segBg",
            )
            val itemFg by animateColorAsState(
                targetValue = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                animationSpec = tween(160),
                label = "segFg",
            )
            Box(
                modifier = Modifier
                    .then(if (fillWidth) Modifier.weight(1f) else Modifier)
                    .clip(innerShape)
                    .background(itemBg)
                    .clickable(role = Role.RadioButton) { onSelect(index) }
                    .padding(horizontal = if (fillWidth) 6.dp else 11.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = itemFg,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 统一的无描边柔角标签芯片（10dp 圆角），替代带硬描边的默认 FilterChip；
 * 番茄钟标签栏、补录弹窗、随机提示音选科抽屉三处共用同一套几何语言。
 */
@Composable
fun TonalChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (selected) cs.primaryContainer else cs.surfaceContainerLow,
        animationSpec = tween(160),
        label = "tonalChipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
        animationSpec = tween(160),
        label = "tonalChipFg",
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (leading != null) {
            leading()
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val StaticZeroFloat: State<Float> = object : State<Float> {
    override val value: Float = 0f
}

private val StaticOneFloat: State<Float> = object : State<Float> {
    override val value: Float = 1f
}

// ═══════════════════════════════════════════════════════════════════════════
// A3 · Google Pixel M3 Expressive 有机花瓣（番茄钟风格 1）
// ═══════════════════════════════════════════════════════════════════════════

/**
 * Google Pixel Clock M3 Expressive 风格 12 瓣有机花瓣表盘：
 * - 运行态：12 瓣柔和花瓣缓缓旋转（38s/圈），瓣幅饱满；
 * - 暂停/待机态：花瓣瓣幅弹簧收敛为沉静柔圆，数字柔和压暗；
 * - 全程 100% 跟随 `MaterialTheme.colorScheme`，深浅色与 12 套主题色原生融合。
 */
@Composable
fun PixelPetalTimerDial(
    timeText: String,
    statusLabel: String,
    progress: Float,
    idle: Boolean,
    paused: Boolean,
    accentColor: Color,
    endTimeLabel: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    dialSize: Dp = 268.dp,
) {
    val cs = MaterialTheme.colorScheme
    val isActiveSpin = !idle && !paused

    val animatedProgressState = animateFloatAsState(
        targetValue = if (idle) 0f else progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "pixelPetalProgress",
    )
    val petalAmpRatioState = animateFloatAsState(
        targetValue = if (isActiveSpin) 1f else 0.30f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "pixelPetalAmp",
    )
    val digitAlphaState = animateFloatAsState(
        targetValue = if (paused) 0.44f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "pixelDigitAlpha",
    )

    val spinDegState: State<Float>
    val breathePhaseState: State<Float>
    if (isActiveSpin) {
        val inf = rememberInfiniteTransition(label = "pixelPetalSpin")
        spinDegState = inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 38_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pixelSpinDeg",
        )
        breathePhaseState = inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pixelDotBreathe",
        )
    } else {
        spinDegState = StaticZeroFloat
        breathePhaseState = StaticZeroFloat
    }

    val petalFill = cs.surfaceContainer
    val petalBorder = cs.outlineVariant.copy(alpha = 0.45f)
    val trackColor = cs.surfaceContainerHighest
    val petalPath = remember { Path() }

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(dialSize),
            contentAlignment = Alignment.Center,
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val baseR = size.minDimension * 0.435f
                        val maxAmp = 8.5.dp.toPx()
                        val borderStroke = Stroke(width = 1.dp.toPx())
                        val ringRadius = baseR - 19.dp.toPx()
                        val strokePx = 6.dp.toPx()
                        val ringStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                        val topLeft = Offset(cx - ringRadius, cy - ringRadius)
                        val arcSize = Size(ringRadius * 2f, ringRadius * 2f)
                        val anchorRadius = 3.5.dp.toPx()
                        val anchorCenter = Offset(cx, cy - ringRadius)
                        val activeArcColor = accentColor.copy(alpha = if (paused) 0.52f else 1f)
                        val steps = 160

                        onDrawBehind {
                            val amp = maxAmp * petalAmpRatioState.value
                            petalPath.reset()
                            for (i in 0..steps) {
                                val theta = (i.toDouble() / steps) * PI * 2.0
                                val r = baseR + amp * cos(12.0 * theta).toFloat()
                                val x = cx + r * cos(theta).toFloat()
                                val y = cy + r * sin(theta).toFloat()
                                if (i == 0) petalPath.moveTo(x, y) else petalPath.lineTo(x, y)
                            }
                            petalPath.close()

                            rotate(degrees = if (isActiveSpin) spinDegState.value else 0f, pivot = Offset(cx, cy)) {
                                drawPath(path = petalPath, color = petalFill)
                                drawPath(
                                    path = petalPath,
                                    color = petalBorder,
                                    style = borderStroke,
                                )
                            }

                            drawArc(
                                color = trackColor,
                                startAngle = -90f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = ringStroke,
                            )

                            val sweep = (360f * animatedProgressState.value).coerceIn(0f, 360f)
                            if (sweep > 0.5f) {
                                drawArc(
                                    color = activeArcColor,
                                    startAngle = -90f,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = ringStroke,
                                )
                            } else if (idle) {
                                // 待机 12 点位轻点锚点
                                drawCircle(
                                    color = accentColor,
                                    radius = anchorRadius,
                                    center = anchorCenter,
                                )
                            }
                        }
                    },
            )

            Column(
                modifier = Modifier.padding(horizontal = UiTokens.Spacing.Xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
            ) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        letterSpacing = 0.8.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                val isLong = timeText.length > 5
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontSize = if (isLong) 34.sp else 48.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-1.5).sp,
                        fontFeatureSettings = "tnum",
                        lineHeight = if (isLong) 40.sp else 54.sp,
                    ),
                    color = cs.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.graphicsLayer { alpha = digitAlphaState.value },
                )

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                        .background(cs.surfaceContainerHighest)
                        .padding(horizontal = UiTokens.Spacing.Md, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .graphicsLayer {
                                alpha = if (isActiveSpin) 0.35f + 0.65f * breathePhaseState.value else 0.45f
                            }
                            .clip(CircleShape)
                            .background(accentColor),
                    )
                    Text(
                        text = endTimeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// A4 · 经典机械翻页钟 × Teenage Engineering 步进条（番茄钟风格 2）
// ═══════════════════════════════════════════════════════════════════════════

/** 把 `MM:SS` 或 `H:MM:SS` 拆成左右翻页卡片文案与角落单位标。 */
internal data class FlipSplit(
    val leftText: String,
    val leftUnit: String,
    val rightText: String,
    val rightUnit: String,
)

internal fun splitFlipTime(timeText: String): FlipSplit {
    val parts = timeText.split(":")
    return when {
        parts.size >= 3 -> FlipSplit(
            leftText = "${parts[0]}:${parts[1]}",
            leftUnit = "HR:MIN",
            rightText = parts[2],
            rightUnit = "SEC",
        )
        parts.size == 2 -> FlipSplit(
            leftText = parts[0],
            leftUnit = "MIN",
            rightText = parts[1],
            rightUnit = "SEC",
        )
        else -> FlipSplit(
            leftText = timeText,
            leftUnit = "MIN",
            rightText = "00",
            rightUnit = "SEC",
        )
    }
}

/**
 * 实体桌面机械翻页钟 + Teenage Engineering 20 格步进指示条：
 * - 数字跳变自带垂直翻页微动效，桌面立放观感极强；
 * - 固定 `268.dp` 视觉区高度，与 [PixelPetalTimerDial] 切换零跳动。
 */
@Composable
fun FlipDeckTimerDial(
    timeText: String,
    statusLabel: String,
    progress: Float,
    idle: Boolean,
    paused: Boolean,
    accentColor: Color,
    endTimeLabel: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val isRunning = !idle && !paused
    val split = remember(timeText) { splitFlipTime(timeText) }
    val digitAlphaState = animateFloatAsState(
        targetValue = if (paused) 0.48f else 1f,
        animationSpec = tween(220),
        label = "flipDigitAlpha",
    )
    val colonAlphaState: State<Float> = if (isRunning) {
        val inf = rememberInfiniteTransition(label = "flipColon")
        inf.animateFloat(
            initialValue = 1f,
            targetValue = 0.28f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "flipColonPulse",
        )
    } else {
        StaticOneFloat
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(268.dp)
            .padding(horizontal = UiTokens.Spacing.Xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // 顶部紧凑状态与科目胶囊
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                .background(cs.surfaceContainerHigh)
                .padding(horizontal = UiTokens.Spacing.Md, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accentColor),
            )
            Text(
                text = if (!subtitle.isNullOrBlank()) "$statusLabel · $subtitle" else statusLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(UiTokens.Spacing.Lg))

        // 双翻页实体卡片
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = digitAlphaState.value },
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlipDigitCard(
                text = split.leftText,
                unit = split.leftUnit,
                compact = split.leftText.length > 2,
                modifier = Modifier.weight(1f),
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = if (isRunning) colonAlphaState.value else 0.55f
                },
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accentColor),
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accentColor),
                )
            }

            FlipDigitCard(
                text = split.rightText,
                unit = split.rightUnit,
                compact = false,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(UiTokens.Spacing.Lg))

        // Teenage Engineering 风格技术标尺 + 20 格步进进度条
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (idle) "READY" else "${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    ),
                    color = accentColor,
                )
                Text(
                    text = endTimeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant,
                )
            }

            val totalSegments = 20
            val doneSegments = if (idle) 0 else (progress.coerceIn(0f, 1f) * totalSegments).toInt()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                for (i in 0 until totalSegments) {
                    val segColor = when {
                        !idle && i < doneSegments -> accentColor.copy(alpha = if (paused) 0.52f else 1f)
                        !idle && i == doneSegments && progress > 0f -> cs.tertiary
                        else -> cs.surfaceContainerHighest
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(3.dp))
                            .background(segColor),
                    )
                }
            }
        }
    }
}

@Composable
private fun FlipDigitCard(
    text: String,
    unit: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(UiTokens.Radius.CardOuter)

    Box(
        modifier = modifier
            .height(132.dp)
            .clip(shape)
            .background(cs.surfaceContainerHigh)
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.36f), shape),
        contentAlignment = Alignment.Center,
    ) {
        // 上半叶柔和光泽层次
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.5f)
                .align(Alignment.TopCenter)
                .background(cs.onSurface.copy(alpha = 0.03f)),
        )

        AnimatedContent(
            targetState = text,
            transitionSpec = {
                (slideInVertically(animationSpec = tween(220)) { -it / 3 } + fadeIn(tween(180)))
                    .togetherWith(
                        slideOutVertically(animationSpec = tween(220)) { it / 3 } + fadeOut(tween(150)),
                    )
            },
            label = "flipCardDigit",
        ) { target ->
            Text(
                text = target,
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = if (compact) 46.sp else 60.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-2).sp,
                    fontFeatureSettings = "tnum",
                ),
                color = cs.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    cameraDistance = 12f * density
                },
            )
        }

        // 中央实体翻页折痕线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .align(Alignment.Center)
                .background(cs.background.copy(alpha = 0.85f)),
        )

        // 右下角机械刻度单位标
        Text(
            text = unit,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            ),
            color = cs.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 8.dp),
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// B1 · Endel / Apple 正念 声学呼吸花环（随机提示音风格 1）
// ═══════════════════════════════════════════════════════════════════════════

/**
 * Endel / Apple 正念风格三层有机呼吸光环：
 * - 无秒针滴答压迫感，三层半透明有机花瓣以 5.2s 呼吸周期缓慢舒张；
 * - 第一声响进入微休息窗口时，自动转为 `tertiary` 柔和疗愈色并显示微休息倒数环。
 */
@Composable
fun AcousticBloomPromptClock(
    timeText: String,
    paused: Boolean,
    microBreakRemainingSeconds: Int?,
    restSeconds: Int,
    endTimeLabel: String,
    modifier: Modifier = Modifier,
    dialSize: Dp = 264.dp,
) {
    val cs = MaterialTheme.colorScheme
    val isMicroBreak = microBreakRemainingSeconds != null && !paused
    val isRunning = !paused

    val activeTone by animateColorAsState(
        targetValue = if (isMicroBreak) cs.tertiary else cs.primary,
        animationSpec = tween(420),
        label = "bloomTone",
    )
    val digitAlphaState = animateFloatAsState(
        targetValue = if (paused) 0.46f else 1f,
        animationSpec = tween(220),
        label = "bloomDigitAlpha",
    )

    val breathState: State<Float>
    val rotAState: State<Float>
    val rotBState: State<Float>
    if (isRunning) {
        val inf = rememberInfiniteTransition(label = "bloomBreath")
        breathState = inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 5_200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bloomBreathPhase",
        )
        rotAState = inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 28_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "bloomRotA",
        )
        rotBState = inf.animateFloat(
            initialValue = 360f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 22_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "bloomRotB",
        )
    } else {
        breathState = StaticZeroFloat
        rotAState = StaticZeroFloat
        rotBState = StaticZeroFloat
    }

    val petalPath = remember { Path() }
    val coreBg = cs.surfaceContainerLow
    val coreBorder = cs.outlineVariant.copy(alpha = 0.40f)
    val trackColor = cs.surfaceContainerHighest

    val displayTime = if (isMicroBreak) {
        "00:%02d".format(microBreakRemainingSeconds!!.coerceAtLeast(0))
    } else {
        timeText
    }
    val statusText = when {
        paused -> "已暂停"
        isMicroBreak -> "第一声响 · 闭眼微休"
        else -> "松弛专注中"
    }
    val subText = when {
        paused -> "点击继续恢复混音守护"
        isMicroBreak -> "第二声响后继续专注"
        else -> endTimeLabel
    }

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(dialSize),
            contentAlignment = Alignment.Center,
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val pivot = Offset(cx, cy)
                        val layerStroke = Stroke(width = 1.dp.toPx())
                        val ringStroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                        val ringR = 86.dp.toPx()
                        val ringTl = Offset(cx - ringR, cy - ringR)
                        val ringSz = Size(ringR * 2f, ringR * 2f)
                        val steps = 120

                        onDrawBehind {
                            val breathFactor = if (isRunning) (0.94f + 0.11f * breathState.value) else 0.96f
                            val rotA = rotAState.value
                            val rotB = rotBState.value

                            fun drawOrganicLayer(radiusRatio: Float, alpha: Float, rotDeg: Float, phaseShift: Double) {
                                val baseR = size.minDimension * radiusRatio * breathFactor
                                petalPath.reset()
                                for (i in 0..steps) {
                                    val t = (i.toDouble() / steps) * PI * 2.0
                                    val wobble = 1.0 + 0.055 * cos(3.0 * t + phaseShift) + 0.032 * sin(5.0 * t)
                                    val r = (baseR * wobble).toFloat()
                                    val x = cx + r * cos(t).toFloat()
                                    val y = cy + r * sin(t).toFloat()
                                    if (i == 0) petalPath.moveTo(x, y) else petalPath.lineTo(x, y)
                                }
                                petalPath.close()
                                rotate(degrees = if (isRunning) rotDeg else 0f, pivot = pivot) {
                                    drawPath(petalPath, color = activeTone.copy(alpha = alpha))
                                    drawPath(
                                        petalPath,
                                        color = activeTone.copy(alpha = (alpha * 1.45f).coerceAtMost(0.42f)),
                                        style = layerStroke,
                                    )
                                }
                            }

                            drawOrganicLayer(radiusRatio = 0.44f, alpha = if (isMicroBreak) 0.16f else 0.11f, rotDeg = rotA, phaseShift = 0.0)
                            drawOrganicLayer(radiusRatio = 0.395f, alpha = if (isMicroBreak) 0.20f else 0.14f, rotDeg = rotB, phaseShift = 1.1)
                            drawOrganicLayer(radiusRatio = 0.35f, alpha = if (isMicroBreak) 0.24f else 0.17f, rotDeg = rotA * 0.6f, phaseShift = 2.2)

                            // 微休息 10 秒倒数环，贴在核心外缘
                            if (isMicroBreak) {
                                val frac = (microBreakRemainingSeconds!!.toFloat() / restSeconds.coerceAtLeast(1).toFloat())
                                    .coerceIn(0f, 1f)
                                drawArc(
                                    color = trackColor,
                                    startAngle = -90f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    topLeft = ringTl,
                                    size = ringSz,
                                    style = ringStroke,
                                )
                                drawArc(
                                    color = activeTone,
                                    startAngle = -90f,
                                    sweepAngle = 360f * frac,
                                    useCenter = false,
                                    topLeft = ringTl,
                                    size = ringSz,
                                    style = ringStroke,
                                )
                            }
                        }
                    },
            )

            // 中央柔雾核心
            Box(
                modifier = Modifier
                    .size(164.dp)
                    .clip(CircleShape)
                    .background(coreBg)
                    .border(1.dp, coreBorder, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = UiTokens.Spacing.Md),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = activeTone,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val isLong = displayTime.length > 5
                    Text(
                        text = displayTime,
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontSize = if (isLong) 30.sp else 38.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-1).sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = cs.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.graphicsLayer { alpha = digitAlphaState.value },
                    )
                    Text(
                        text = subText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// B2 · Opal × Teenage Engineering 脉冲声波卡（随机提示音风格 2）
// ═══════════════════════════════════════════════════════════════════════════

/**
 * Opal × Teenage Engineering 脉冲声波示波器卡片：
 * - 专为「声音提示 + 网课混音」打造的横向声波卡片，结构饱满不空泛；
 * - 22 根柔和起伏声波条实时律动，暂停时平滑归静，微休息时切为疗愈绿并倒数微休息进度。
 */
@Composable
fun PulseHorizonPromptClock(
    timeText: String,
    progress: Float,
    paused: Boolean,
    subjectLabel: String,
    minMinutes: Int,
    maxMinutes: Int,
    restSeconds: Int,
    microBreakRemainingSeconds: Int?,
    endTimeLabel: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val isMicroBreak = microBreakRemainingSeconds != null && !paused
    val isRunning = !paused

    val activeTone by animateColorAsState(
        targetValue = if (isMicroBreak) cs.tertiary else cs.primary,
        animationSpec = tween(400),
        label = "pulseTone",
    )
    val digitAlphaState = animateFloatAsState(
        targetValue = if (paused) 0.46f else 1f,
        animationSpec = tween(220),
        label = "pulseDigitAlpha",
    )
    val waveActivityState = animateFloatAsState(
        targetValue = if (isRunning) 1f else 0.14f,
        animationSpec = tween(350),
        label = "pulseActivity",
    )

    val wavePhaseState: State<Float> = if (isRunning) {
        val inf = rememberInfiniteTransition(label = "pulseWave")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = (PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pulseWavePhase",
        )
    } else {
        StaticZeroFloat
    }

    val displayTime = if (isMicroBreak) {
        "00:%02d".format(microBreakRemainingSeconds!!.coerceAtLeast(0))
    } else {
        timeText
    }
    val barProgress = if (isMicroBreak) {
        (microBreakRemainingSeconds!!.toFloat() / restSeconds.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    } else {
        progress.coerceIn(0f, 1f)
    }

    val shape = RoundedCornerShape(UiTokens.Radius.CardOuter)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(264.dp)
            .clip(shape)
            .background(cs.surfaceContainerLow)
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.36f), shape)
            .padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Lg),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 顶部技术信息栏：科目 + 声学节奏
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(activeTone),
                )
                Text(
                    text = subjectLabel.ifBlank { "自由专注" },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Text(
                text = when {
                    paused -> "PAUSED"
                    isMicroBreak -> "MICRO BREAK · ${restSeconds}S"
                    else -> "MIX · 每 $minMinutes–$maxMinutes 分"
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                ),
                color = activeTone,
            )
        }

        // 大号等宽数字倒计时
        val isLong = displayTime.length > 5
        Text(
            text = displayTime,
            style = MaterialTheme.typography.displayMedium.copy(
                fontSize = if (isLong) 40.sp else 48.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1.6).sp,
                fontFeatureSettings = "tnum",
            ),
            color = cs.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.graphicsLayer { alpha = digitAlphaState.value },
        )

        // 22 根实时声波示波条
        val barTrackColor = cs.surfaceContainerHighest
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .drawWithCache {
                    val count = 22
                    val gap = 4.dp.toPx()
                    val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(3.dp.toPx())
                    val maxH = size.height
                    val minH = 7.dp.toPx()
                    val centerY = size.height / 2f
                    val cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    val speed = if (isMicroBreak) 1.5f else 1.0f

                    onDrawBehind {
                        val wavePhase = wavePhaseState.value
                        val waveActivity = waveActivityState.value
                        for (i in 0 until count) {
                            val normPos = (i.toFloat() / (count - 1)) * 2f - 1f // -1..1
                            val envelope = (1f - 0.58f * normPos * normPos).coerceIn(0.28f, 1f)
                            val wave = 0.5f + 0.5f * sin(wavePhase * speed + i * 0.55f)
                            val harmonic = 0.5f + 0.5f * cos(wavePhase * 0.7f - i * 0.35f)
                            val amp = (0.28f + 0.72f * (0.65f * wave + 0.35f * harmonic)) * envelope * waveActivity
                            val h = (minH + (maxH - minH) * amp).coerceIn(minH, maxH)
                            val left = i * (barW + gap)
                            val barAlpha = if (isRunning) (0.48f + 0.45f * envelope) else 0.28f
                            drawRoundRect(
                                color = activeTone.copy(alpha = barAlpha),
                                topLeft = Offset(left, centerY - h / 2f),
                                size = Size(barW, h),
                                cornerRadius = cornerRadius,
                            )
                        }
                    }
                },
        )

        // 底部细进度轨 + 节奏与结束时刻
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                    .background(barTrackColor),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(barProgress.coerceAtLeast(0.03f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                        .background(activeTone),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isMicroBreak) "第一声响 · 闭眼微休，第二声继续" else "微休息 $restSeconds 秒 · 不盯表",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = endTimeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// H2 · 可折叠 10 格精密触感滑轨（默认收起显示震级，点击丝滑展开直滑调节）
// ═══════════════════════════════════════════════════════════════════════════

/**
 * 默认收起的极简触感轻震行（与设置页纯分割线列表完全同构，无套娃盒子与长椭圆）：
 * - 收起态：左「触感轻震」+ 右 4 格由淡到深微缩信号条 + 当前震级文字（如 `60% · 适中`）+ 折叠箭头；
 * - 展开态：丝滑展开 10 格由淡到深纯主题色步进滑轨，指尖滑动/点按实时跟手轻震。
 */
@Composable
fun CollapsibleHapticRow(
    intensity: Int,
    onIntensityChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val externalClean = PromptHaptics.normalizeIntensity(intensity)

    var expanded by remember { mutableStateOf(initiallyExpanded) }
    // 本地同步状态：手指滑动时即时切换格位与发震，避免异步回流重复触发
    var localIntensity by remember { mutableIntStateOf(externalClean) }
    var isDragging by remember { mutableStateOf(false) }
    LaunchedEffect(externalClean) {
        if (!isDragging) localIntensity = externalClean
    }

    val latestOnChange by rememberUpdatedState(onIntensityChange)
    val litSteps = localIntensity / 10
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "hapticChevron",
    )

    fun applyStep(next: Int, forceBuzz: Boolean = false) {
        val norm = PromptHaptics.normalizeIntensity(next)
        val changed = norm != localIntensity
        if (changed) {
            localIntensity = norm
            latestOnChange(norm)
        }
        if ((changed || forceBuzz) && norm > 0) {
            PromptHaptics.vibrateStepPreview(context, norm)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // 收起/展开点击行（与同卡内其他列表行严格共用一条左对齐线）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "触感轻震",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 4 格由淡到深微缩震级条（收起态一眼可读强度）
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                    modifier = Modifier.height(13.dp),
                ) {
                    val thresholds = listOf(10, 40, 70, 90)
                    val heights = listOf(4.dp, 7.dp, 10.dp, 13.dp)
                    for (i in 0 until 4) {
                        val on = localIntensity >= thresholds[i]
                        val alpha = 0.28f + 0.72f * (i / 3f)
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(heights[i])
                                .clip(RoundedCornerShape(1.5.dp))
                                .background(
                                    if (on) cs.primary.copy(alpha = alpha)
                                    else cs.surfaceContainerHighest.copy(alpha = 0.78f),
                                ),
                        )
                    }
                }

                Text(
                    text = if (localIntensity == 0) {
                        "已关闭"
                    } else {
                        "$localIntensity% · ${PromptHaptics.tierLabel(localIntensity)}"
                    },
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = if (localIntensity > 0) cs.primary else cs.onSurfaceVariant,
                )

                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开调节强度",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = chevronRot },
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(140)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 10 格步进滑轨本体：12dp 外圆角 + 6dp 内边距 → 6dp 严格同心格圆角
                val trackShape = RoundedCornerShape(12.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(trackShape)
                        .background(cs.surfaceContainerLow)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val tapped = ceil((offset.x / w) * 10f).toInt().coerceIn(1, 10) * 10
                                val next = if (tapped == 10 && localIntensity == 10) 0 else tapped
                                applyStep(next, forceBuzz = next > 0)
                            }
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { startOffset ->
                                    isDragging = true
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val next = if (startOffset.x <= w * 0.05f) {
                                        0
                                    } else {
                                        ceil((startOffset.x / w) * 10f).toInt().coerceIn(1, 10) * 10
                                    }
                                    applyStep(next)
                                },
                                onDragEnd = { isDragging = false },
                                onDragCancel = { isDragging = false },
                            ) { change, _ ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val x = change.position.x
                                val next = if (x <= w * 0.05f) {
                                    0
                                } else {
                                    ceil((x / w) * 10f).toInt().coerceIn(1, 10) * 10
                                }
                                applyStep(next)
                            }
                        }
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (step in 1..10) {
                        val isLit = step <= litSteps
                        val isPeak = step == litSteps && litSteps > 0
                        // 第 1 格极淡（0.22）→ 第 10 格满饱和（1.00），沿当前主题主色由淡到深
                        val gradientAlpha = 0.22f + 0.78f * ((step - 1) / 9f)
                        val barColor by animateColorAsState(
                            targetValue = if (isLit) {
                                cs.primary.copy(alpha = gradientAlpha)
                            } else {
                                cs.surfaceContainerHighest.copy(alpha = 0.68f)
                            },
                            animationSpec = tween(120),
                            label = "hapticCellColor",
                        )
                        val heightFraction by animateFloatAsState(
                            targetValue = when {
                                isPeak -> 1f
                                isLit -> 0.84f
                                else -> 0.66f
                            },
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "hapticCellH",
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(heightFraction)
                                .clip(RoundedCornerShape(6.dp))
                                .background(barColor),
                        )
                    }
                }

                // 底部四刻度（点「关」可一键清零）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "关",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = if (localIntensity == 0) FontWeight.Bold else FontWeight.Normal,
                        color = if (localIntensity == 0) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button) { applyStep(0) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                    Text(
                        text = "轻柔",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = cs.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                    Text(
                        text = "适中",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = cs.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                    Text(
                        text = "强劲",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = cs.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }
}
