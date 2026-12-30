package com.huelpocket.app.ui.focus

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.app.ui.theme.UiTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

private val END_CLOCK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 5×7 点阵字模（0-9 与冒号），用于实体感点阵倒计时。
 * 每一行 5 位字符：`'1'` 画圆点，`'0'` 留空。
 */
internal val DOT_MATRIX_FONT_5X7: Map<Char, List<String>> = mapOf(
    '0' to listOf("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
    '1' to listOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
    '2' to listOf("01110", "10001", "00001", "00110", "01000", "10000", "11111"),
    '3' to listOf("01110", "10001", "00001", "00110", "00001", "10001", "01110"),
    '4' to listOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
    '5' to listOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
    '6' to listOf("00110", "01000", "10000", "11110", "10001", "10001", "01110"),
    '7' to listOf("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
    '8' to listOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
    '9' to listOf("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
    ':' to listOf("00000", "00100", "00100", "00000", "00100", "00100", "00000"),
)

/**
 * 计算圆盘底部的「预计结束时刻」文案（纯函数，单测友好）。
 */
internal fun formatEstimatedEndTime(
    nowMillis: Long,
    remainingSeconds: Int,
    paused: Boolean,
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val safeRemain = remainingSeconds.coerceAtLeast(0)
    val endClock = Instant.ofEpochMilli(nowMillis + safeRemain * 1_000L)
        .atZone(zoneId)
        .format(END_CLOCK_FMT)
    return if (paused) "暂停中 · 原定 $endClock" else "预计 $endClock 结束"
}

private val TempoZeroFloat: State<Float> = object : State<Float> {
    override val value: Float = 0f
}

/**
 * 番茄钟与随机提示音共用的「实体感 60 点阵圆盘」。
 *
 * - 外圈 60 颗离散圆点：待机时 12 点位亮主色锚点；运行中已走过呈渐细尾迹，最前端一颗主色柔光头珠；
 * - 中心为 5×7 点阵倒计时（自动适配 `MM:SS` 与 `HH:MM:SS`），暂停时文字轻柔压暗、状态标转主题色；
 * - 全程严格使用 `MaterialTheme.colorScheme`，零硬编码色值，深浅色与 12 套调色盘自动联动。
 */
@Composable
fun TempoTimerDial(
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
    showPulseRing: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val isRunning = !idle && !paused
    val animatedProgressState = animateFloatAsState(
        targetValue = if (idle) 0f else progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "tempoDialProgress",
    )
    val digitAlphaState = animateFloatAsState(
        targetValue = if (paused) 0.42f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "tempoDigitAlpha",
    )
    val pulsePhaseState: State<Float> = if (isRunning) {
        val inf = rememberInfiniteTransition(label = "tempoPulse")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "tempoWave",
        )
    } else {
        TempoZeroFloat
    }

    val inactiveDotColor = cs.outlineVariant.copy(alpha = 0.72f)
    val outerTonalDisc = cs.surfaceContainerLow
    val innerTonalDisc = cs.surfaceContainer
    val dialBorder = cs.outlineVariant.copy(alpha = 0.35f)

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(dialSize)
                .clip(CircleShape)
                .background(outerTonalDisc)
                .border(1.dp, dialBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // M3 Tonal 内凹表盘层
            Box(
                modifier = Modifier
                    .size(dialSize - 56.dp)
                    .clip(CircleShape)
                    .background(innerTonalDisc),
            )

            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val centerPt = Offset(cx, cy)
                        val minDim = size.minDimension
                        val pulseStroke1 = Stroke(width = 1.6.dp.toPx())
                        val pulseStroke2 = Stroke(width = 1.2.dp.toPx())
                        val ringRadius = minDim / 2f - 16.dp.toPx()
                        val dotCount = 60
                        val dotCenters = Array(dotCount) { i ->
                            val angle = -PI / 2.0 + (i.toDouble() / dotCount) * PI * 2.0
                            Offset(
                                cx + (cos(angle) * ringRadius).toFloat(),
                                cy + (sin(angle) * ringRadius).toFloat(),
                            )
                        }
                        val majorR = 2.4.dp.toPx()
                        val minorR = 1.5.dp.toPx()
                        val anchorR = 3.0.dp.toPx()
                        val headCoreR = 3.8.dp.toPx()
                        val baseHaloR = 7.2.dp.toPx()
                        val haloAmpR = 1.6.dp.toPx()
                        val activeMajorR = 2.5.dp.toPx()
                        val activeBaseR = 1.7.dp.toPx()
                        val activeTailR = 0.7.dp.toPx()

                        onDrawBehind {
                            val pulsePhase = pulsePhaseState.value
                            val animatedProgress = animatedProgressState.value

                            // 随机提示音运行态柔和声波涟漪
                            if (showPulseRing && isRunning) {
                                val w2 = (pulsePhase + 0.5f) % 1f
                                drawCircle(
                                    color = accentColor.copy(alpha = (1f - pulsePhase) * 0.32f),
                                    radius = minDim * (0.31f + pulsePhase * 0.16f),
                                    center = centerPt,
                                    style = pulseStroke1,
                                )
                                drawCircle(
                                    color = accentColor.copy(alpha = (1f - w2) * 0.22f),
                                    radius = minDim * (0.31f + w2 * 0.16f),
                                    center = centerPt,
                                    style = pulseStroke2,
                                )
                            }

                            val activeFloat = (animatedProgress * dotCount).coerceIn(0f, dotCount.toFloat())
                            val headIdx = floor(activeFloat).toInt().coerceIn(0, dotCount - 1)
                            val headHaloR = baseHaloR + if (isRunning) haloAmpR * kotlin.math.sin(pulsePhase * PI).toFloat() else 0f

                            for (i in 0 until dotCount) {
                                val center = dotCenters[i]
                                when {
                                    idle -> {
                                        if (i == 0) {
                                            drawCircle(
                                                color = accentColor.copy(alpha = 0.22f),
                                                radius = headHaloR * 0.85f,
                                                center = center,
                                            )
                                            drawCircle(
                                                color = accentColor,
                                                radius = anchorR,
                                                center = center,
                                            )
                                        } else {
                                            drawCircle(
                                                color = inactiveDotColor,
                                                radius = if (i % 5 == 0) majorR else minorR,
                                                center = center,
                                            )
                                        }
                                    }
                                    i < headIdx -> {
                                        val distFromHead = headIdx - i
                                        val tailSpan = max(18, headIdx).toFloat()
                                        val tailRatio = (1f - distFromHead / tailSpan).coerceIn(0.20f, 1f)
                                        val alpha = (if (paused) 0.42f else 0.92f) * (0.35f + 0.65f * tailRatio)
                                        val r = if (i % 5 == 0) activeMajorR else activeBaseR + activeTailR * tailRatio
                                        drawCircle(
                                            color = accentColor.copy(alpha = alpha),
                                            radius = r,
                                            center = center,
                                        )
                                    }
                                    i == headIdx && activeFloat > 0.01f -> {
                                        drawCircle(
                                            color = accentColor.copy(alpha = if (paused) 0.16f else 0.28f),
                                            radius = headHaloR,
                                            center = center,
                                        )
                                        drawCircle(
                                            color = accentColor,
                                            radius = headCoreR,
                                            center = center,
                                        )
                                    }
                                    else -> {
                                        drawCircle(
                                            color = inactiveDotColor,
                                            radius = if (i % 5 == 0) majorR else minorR,
                                            center = center,
                                        )
                                    }
                                }
                            }
                        }
                    },
            )

            Column(
                modifier = Modifier.padding(horizontal = UiTokens.Spacing.Xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        letterSpacing = 1.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                DotMatrixClockText(
                    text = timeText,
                    color = cs.onSurface,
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
                                alpha = if (isRunning) {
                                    0.35f + 0.65f * kotlin.math.abs(0.5f - pulsePhaseState.value) * 2f
                                } else {
                                    0.45f
                                }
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

/**
 * 5×7 点阵时钟数字：
 * - `MM:SS`（5 字符）采用饱满尺寸，居中清晰；
 * - `HH:MM:SS`（8 字符，如随机提示音 90 分钟）自动缩排，保证不溢出圆盘内圈。
 */
@Composable
fun DotMatrixClockText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val compact = text.length > 5
    val cellDp = if (compact) 4.0.dp else 5.8.dp
    val dotRadiusDp = if (compact) 1.35.dp else 1.95.dp
    val charGapDp = if (compact) 3.5.dp else 5.0.dp
    val colonCols = 2.2f
    val digitCols = 5f

    val totalWidthDp = remember(text, compact) {
        var colsSum = 0f
        text.forEach { ch -> colsSum += if (ch == ':') colonCols else digitCols }
        val gaps = (text.length - 1).coerceAtLeast(0)
        cellDp * colsSum + charGapDp * gaps
    }
    val totalHeightDp = cellDp * 7f

    Canvas(
        modifier = modifier
            .width(totalWidthDp)
            .height(totalHeightDp),
    ) {
        val cellPx = cellDp.toPx()
        val radiusPx = dotRadiusDp.toPx()
        val gapPx = charGapDp.toPx()
        val colonW = colonCols * cellPx
        val digitW = digitCols * cellPx

        var cursorX = 0f
        text.forEach { ch ->
            val glyph = DOT_MATRIX_FONT_5X7[ch] ?: DOT_MATRIX_FONT_5X7.getValue('0')
            val isColon = ch == ':'
            for (r in 0 until 7) {
                val row = glyph[r]
                val cy = r * cellPx + cellPx / 2f
                for (c in 0 until 5) {
                    if (row[c] == '1') {
                        val cx = if (isColon) {
                            cursorX + colonW / 2f
                        } else {
                            cursorX + c * cellPx + cellPx / 2f
                        }
                        drawCircle(
                            color = color,
                            radius = radiusPx,
                            center = Offset(cx, cy),
                        )
                    }
                }
            }
            cursorX += (if (isColon) colonW else digitW) + gapPx
        }
    }
}

/**
 * M3 Expressive 中央大号弹性形变主控钮（开始 / 暂停 / 继续）：
 * - 运行态：饱满正圆（Full）+ `accentColor`；
 * - 暂停/待机态：弹簧形变为 `22dp` 饱满方圆（Squircle）+ `primaryContainer`。
 */
@Composable
fun TempoHeroPlayButton(
    running: Boolean,
    accentColor: Color,
    contentColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "heroBtnScale",
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (running) 37.dp else 22.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "heroBtnCorner",
    )
    val bgColor by animateColorAsState(
        targetValue = if (running) accentColor else cs.primaryContainer,
        animationSpec = tween(240),
        label = "heroBtnBg",
    )
    val fgColor by animateColorAsState(
        targetValue = if (running) contentColor else cs.onPrimaryContainer,
        animationSpec = tween(240),
        label = "heroBtnFg",
    )
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .size(74.dp)
            .clip(shape)
            .background(bgColor)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (running) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            contentDescription = contentDescription,
            tint = fgColor,
            modifier = Modifier.size(30.dp),
        )
    }
}

/** 两侧 M3 FilledTonal 圆形功能按钮（严格 48dp+ 触控热区），无生硬边框与死黑阴影。 */
@Composable
fun TempoSideCircleButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed && enabled) 0.91f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "sideBtnScale",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .size(50.dp)
            .alpha(if (enabled) 1f else 0.38f)
            .clip(CircleShape)
            .background(cs.secondaryContainer)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
