package com.huelpocket.app.ui.campus

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.huelpocket.glassui.GlassTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class UpdateOrbPhase {
    Downloading,
    Verifying,
    Ready,
}

private val SheetGlideEasing = CubicBezierEasing(0.52f, 0.05f, 0.24f, 0.98f)
private val OrbLeafShape = RoundedCornerShape(
    topStartPercent = 10,
    topEndPercent = 20,
    bottomEndPercent = 18,
    bottomStartPercent = 11,
)

private data class OrbitDropletSpec(
    val baseAngleRad: Float,
    val phaseOffset: Float,
    val speedMul: Float,
    val radiusDp: Float,
)

/** 12 颗确定性引力星滴配置（零每帧分配） */
private val ORBIT_DROPLETS: List<OrbitDropletSpec> = List(12) { i ->
    OrbitDropletSpec(
        baseAngleRad = (i.toFloat() / 12f) * (2f * PI.toFloat()),
        phaseOffset = (i * 0.29f) % 1f,
        speedMul = 0.85f + (i % 3) * 0.22f,
        radiusDp = 1.6f + (i % 2) * 0.8f,
    )
}

private val OrbZeroFloat: State<Float> = object : State<Float> {
    override val value: Float = 0f
}

/**
 * 融合版应用内更新下载动效 ——「书页流光星环」（方案 2 + 3 + 4 融合）：
 *  - 中心主体（方案 2）：3D 书页收拢，下载期间数据页自右上方弧线掠入叠合，100% 轻合盖下校验印章；
 *  - 主进度弧（方案 3）：已下载圆弧内持续游走柔白流光扫光，严格裁剪在已填充弧段内；
 *  - 星环与微粒（方案 4）：最外层呼吸虚环低速旋转、彗星光头、向心螺旋星滴与满环扩散光波。
 *
 * 全部色值取自 [MaterialTheme.colorScheme] 与 [GlassTheme.colors]，自动适配全套调色盘与深浅模式。
 */
@Composable
internal fun UpdateDownloadOrb(
    phase: UpdateOrbPhase,
    /** 0f..1f 确定进度；null = 尚未拿到总字节数的连接/不定态 */
    progress: Float?,
    modifier: Modifier = Modifier,
    size: Dp = 152.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val rimLight = GlassTheme.colors.rimLight
    val accent = scheme.primary
    val surfaceColor = scheme.surface
    val onPrimary = scheme.onPrimary
    val shimmerHighlight = remember(accent, rimLight) {
        lerp(accent, rimLight.copy(alpha = 1f), 0.78f)
    }
    val softAccent = remember(accent, rimLight) {
        lerp(accent, rimLight.copy(alpha = 1f), 0.36f)
    }

    val targetProgress = when (phase) {
        UpdateOrbPhase.Downloading -> (progress ?: 0f).coerceIn(0f, 1f)
        UpdateOrbPhase.Verifying, UpdateOrbPhase.Ready -> 1f
    }
    val smoothProgressState = animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 160, easing = LinearEasing),
        label = "updateOrbProgress",
    )

    // Ready 态不运行任何无限动画，避免弹窗静置时持续占用 60–120fps 帧回调；
    // 下载/校验中仅按需启动当前阶段真正用到的无限通道，且全部在绘制/图层阶段读取。
    val isIndeterminate = phase == UpdateOrbPhase.Downloading && progress == null
    val haloAngleState: State<Float>
    val haloBreatheState: State<Float>
    val shimmerPhaseState: State<Float>
    val dropletClockState: State<Float>
    val sheetClockState: State<Float>
    val indeterminateOrbitState: State<Float>
    if (phase != UpdateOrbPhase.Ready) {
        val infinite = rememberInfiniteTransition(label = "updateOrbLoop")
        haloAngleState = infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 11_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "haloAngle",
        )
        haloBreatheState = infinite.animateFloat(
            initialValue = 0.42f,
            targetValue = 0.90f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_300, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "haloBreathe",
        )
        shimmerPhaseState = infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_650, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "shimmerPhase",
        )
        if (phase == UpdateOrbPhase.Downloading) {
            dropletClockState = infinite.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2_600, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "dropletClock",
            )
            sheetClockState = infinite.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1_450, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "sheetClock",
            )
        } else {
            dropletClockState = OrbZeroFloat
            sheetClockState = OrbZeroFloat
        }
        indeterminateOrbitState = if (isIndeterminate) {
            infinite.animateFloat(
                initialValue = -90f,
                targetValue = 270f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1_300, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "indeterminateOrbit",
            )
        } else {
            OrbZeroFloat
        }
    } else {
        haloAngleState = OrbZeroFloat
        haloBreatheState = OrbZeroFloat
        shimmerPhaseState = OrbZeroFloat
        dropletClockState = OrbZeroFloat
        sheetClockState = OrbZeroFloat
        indeterminateOrbitState = OrbZeroFloat
    }

    // 满环完成瞬间的单次克制脉冲 + 校验印章弹入 + 勾号描边
    val finishRipple = remember { Animatable(0f) }
    val sealScaleState = animateFloatAsState(
        targetValue = if (phase == UpdateOrbPhase.Ready) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = Spring.StiffnessMedium),
        label = "sealScale",
    )
    val checkDraw = remember { Animatable(0f) }

    LaunchedEffect(phase) {
        if (phase == UpdateOrbPhase.Ready) {
            finishRipple.snapTo(0f)
            checkDraw.snapTo(0f)
            finishRipple.animateTo(1f, tween(durationMillis = 720, easing = FastOutSlowInEasing))
        } else {
            finishRipple.snapTo(0f)
            checkDraw.snapTo(0f)
        }
    }
    LaunchedEffect(phase) {
        if (phase == UpdateOrbPhase.Ready) {
            kotlinx.coroutines.delay(100L)
            checkDraw.animateTo(1f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
        }
    }

    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 9f), 0f) }
    val desc = when (phase) {
        UpdateOrbPhase.Downloading ->
            if (progress != null) "正在下载更新 ${(progress * 100).toInt()}%" else "正在连接下载服务"
        UpdateOrbPhase.Verifying -> "正在校验安装包完整性"
        UpdateOrbPhase.Ready -> "安装包已就绪，可立即安装"
    }

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        // ── Layer 1 & 2: 外圈虚环 + 进度弧 + 弧内游走流光 + 彗星光头 + 向心星滴 + 满环光波 ──
        Spacer(
            modifier = Modifier
                .size(size)
                .drawWithCache {
                    val cx = this.size.width / 2f
                    val cy = this.size.height / 2f
                    val centerPt = Offset(cx, cy)
                    val outerR = this.size.minDimension * 0.485f
                    val ringR = this.size.minDimension * 0.385f
                    val strokePx = 6.5.dp.toPx()
                    val arcTopLeft = Offset(cx - ringR, cy - ringR)
                    val arcSize = Size(ringR * 2f, ringR * 2f)

                    val readyHaloStroke = Stroke(width = 1.6.dp.toPx())
                    val dashedHaloStroke = Stroke(width = 1.8.dp.toPx(), pathEffect = dashEffect)
                    val trackStroke = Stroke(width = strokePx)
                    val progressStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                    val shimmerStroke = Stroke(width = strokePx * 0.72f, cap = StrokeCap.Butt)

                    val glowR = 13.dp.toPx()
                    val tipGlowBrush = Brush.radialGradient(
                        colors = listOf(
                            shimmerHighlight.copy(alpha = 0.92f),
                            softAccent.copy(alpha = 0.42f),
                            Color.Transparent,
                        ),
                        center = Offset.Zero,
                        radius = glowR,
                    )
                    val tipCoreR = 2.3.dp.toPx()
                    val dropletRadiiPx = FloatArray(ORBIT_DROPLETS.size) { ORBIT_DROPLETS[it].radiusDp.dp.toPx() }
                    val rippleExtendPx = 18.dp.toPx()
                    val trackColor = accent.copy(alpha = 0.14f)
                    val readyHaloColor = accent.copy(alpha = 0.42f)
                    val tipCoreColor = rimLight.copy(alpha = 0.96f)

                    onDrawBehind {
                        // 1. 外圈呼吸虚环（完成态平滑合拢为微放大实环）
                        if (phase == UpdateOrbPhase.Ready) {
                            drawCircle(
                                color = readyHaloColor,
                                radius = outerR * 1.02f,
                                center = centerPt,
                                style = readyHaloStroke,
                            )
                        } else {
                            rotate(degrees = haloAngleState.value, pivot = centerPt) {
                                drawCircle(
                                    color = accent.copy(alpha = haloBreatheState.value * 0.50f),
                                    radius = outerR,
                                    center = centerPt,
                                    style = dashedHaloStroke,
                                )
                            }
                        }

                        // 2. 轨道底环
                        drawCircle(
                            color = trackColor,
                            radius = ringR,
                            center = centerPt,
                            style = trackStroke,
                        )

                        // 3. 主进度弧（确定态按比例推进；不定态走 72° 呼吸弧）
                        val startDeg = if (isIndeterminate) indeterminateOrbitState.value else -90f
                        val sweepDeg = if (isIndeterminate) 72f else smoothProgressState.value * 360f

                        if (sweepDeg > 0.6f) {
                            drawArc(
                                color = accent,
                                startAngle = startDeg,
                                sweepAngle = sweepDeg,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcSize,
                                style = progressStroke,
                            )

                            // 4. 方案 3 液态流光：下载/校验中沿已填充弧段游走；Ready 态静止免耗电
                            if (phase != UpdateOrbPhase.Ready) {
                                val halfBandDeg = minOf(26f, sweepDeg * 0.40f)
                                val travelStart = startDeg - halfBandDeg * 0.35f
                                val travelEnd = startDeg + sweepDeg + halfBandDeg * 0.35f
                                val centerDeg = travelStart + shimmerPhaseState.value * (travelEnd - travelStart)
                                val segStart = maxOf(startDeg, centerDeg - halfBandDeg)
                                val segEnd = minOf(startDeg + sweepDeg, centerDeg + halfBandDeg)
                                val segSpan = segEnd - segStart
                                if (segSpan > 1.2f) {
                                    val steps = 12
                                    val maxAlpha = 0.76f
                                    val stepSpan = segSpan / steps
                                    for (i in 0 until steps) {
                                        val midNorm = (i + 0.5f) / steps
                                        val intensity = sin(midNorm * PI).toFloat()
                                        drawArc(
                                            color = shimmerHighlight.copy(alpha = intensity * maxAlpha),
                                            startAngle = segStart + i * stepSpan,
                                            sweepAngle = stepSpan + 0.5f,
                                            useCenter = false,
                                            topLeft = arcTopLeft,
                                            size = arcSize,
                                            style = shimmerStroke,
                                        )
                                    }
                                }

                                // 5. 方案 4 彗星光头（复用零点中心径向渐变的平移贴图，零每帧 Brush 分配）
                                val tipRad = Math.toRadians((startDeg + sweepDeg).toDouble())
                                val tipX = cx + cos(tipRad).toFloat() * ringR
                                val tipY = cy + sin(tipRad).toFloat() * ringR
                                translate(left = tipX, top = tipY) {
                                    drawCircle(
                                        brush = tipGlowBrush,
                                        radius = glowR,
                                        center = Offset.Zero,
                                    )
                                }
                                drawCircle(
                                    color = tipCoreColor,
                                    radius = tipCoreR,
                                    center = Offset(tipX, tipY),
                                )
                            }
                        }

                        // 6. 方案 4 向心引力星滴（下载期间自外虚环旋入主进度弧）
                        if (phase == UpdateOrbPhase.Downloading) {
                            val dropletClock = dropletClockState.value
                            for (idx in ORBIT_DROPLETS.indices) {
                                val drop = ORBIT_DROPLETS[idx]
                                val cycle = (dropletClock * drop.speedMul + drop.phaseOffset) % 1f
                                val distFactor = 1.24f - cycle * 0.40f
                                val angle = drop.baseAngleRad + cycle * 1.15f
                                val px = cx + cos(angle) * (ringR * distFactor)
                                val py = cy + sin(angle) * (ringR * distFactor)
                                val fadeIn = (cycle * 3.5f).coerceIn(0f, 1f)
                                val fadeOut = ((1f - cycle) * 3.5f).coerceIn(0f, 1f)
                                val alpha = fadeIn * fadeOut * 0.85f
                                if (alpha > 0.02f) {
                                    drawCircle(
                                        color = softAccent.copy(alpha = alpha),
                                        radius = dropletRadiiPx[idx],
                                        center = Offset(px, py),
                                    )
                                }
                            }
                        }

                        // 7. 方案 4 满环克制扩散脉冲（进入 Ready 时单次扩散消散）
                        val rippleP = finishRipple.value
                        if (phase == UpdateOrbPhase.Ready && rippleP in 0.001f..0.999f) {
                            val remain = 1f - rippleP
                            drawCircle(
                                color = softAccent.copy(alpha = remain * 0.58f),
                                radius = ringR + rippleP * rippleExtendPx,
                                center = centerPt,
                                style = Stroke(width = (2.4f * remain + 0.6f).dp.toPx()),
                            )
                        }
                    }
                },
        )

        // ── Layer 3: 中心 3D 书页收拢 + 掠入数据页 + 校验完成印章（方案 2）──
        val isReady = phase == UpdateOrbPhase.Ready
        val openFactorProvider: () -> Float = {
            if (isReady) 0f else sin(smoothProgressState.value * PI).toFloat()
        }
        val leafW = size * 0.245f
        val leafH = size * 0.30f

        Box(
            modifier = Modifier.size(size * 0.56f),
            contentAlignment = Alignment.Center,
        ) {
            if (phase == UpdateOrbPhase.Downloading) {
                GlidingDataSheet(
                    phaseProvider = { sheetClockState.value },
                    width = leafW * 0.74f,
                    height = leafH * 0.74f,
                    accent = accent,
                    surfaceColor = surfaceColor,
                )
                GlidingDataSheet(
                    phaseProvider = { (sheetClockState.value + 0.5f) % 1f },
                    width = leafW * 0.74f,
                    height = leafH * 0.74f,
                    accent = accent,
                    surfaceColor = surfaceColor,
                )
            }

            StackBookLeaf(
                width = leafW,
                height = leafH,
                isReady = isReady,
                openFactorProvider = openFactorProvider,
                offsetXMul = 2f,
                spreadSign = 1f,
                rotZOffsetMul = 0f,
                rotYMul = 0.45f,
                inkAlpha = 0.14f,
                accent = accent,
                surfaceColor = surfaceColor,
                drawLines = false,
            )
            StackBookLeaf(
                width = leafW,
                height = leafH,
                isReady = isReady,
                openFactorProvider = openFactorProvider,
                offsetXMul = 2.6f,
                spreadSign = 0f,
                rotZOffsetMul = -3f,
                rotYMul = 0.72f,
                inkAlpha = 0.28f,
                accent = accent,
                surfaceColor = surfaceColor,
                drawLines = false,
            )
            StackBookLeaf(
                width = leafW,
                height = leafH,
                isReady = isReady,
                openFactorProvider = openFactorProvider,
                offsetXMul = 3.2f,
                spreadSign = -1f,
                rotZOffsetMul = -6f,
                rotYMul = 1f,
                inkAlpha = 0.48f,
                accent = accent,
                surfaceColor = surfaceColor,
                drawLines = true,
            )

            // 100% 校验通过印章 + 描边打勾（图层阶段读取 sealScaleState，零重组）
            if (isReady) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = (-2).dp, y = (-2).dp)
                        .size(28.dp)
                        .graphicsLayer {
                            val s = sealScaleState.value
                            scaleX = s
                            scaleY = s
                            alpha = s.coerceIn(0f, 1f)
                        }
                        .clip(CircleShape)
                        .background(accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val p = checkDraw.value
                        if (p > 0f) {
                            val strokeW = 2.2.dp.toPx()
                            val p0 = Offset(this.size.width * 0.16f, this.size.height * 0.52f)
                            val p1 = Offset(this.size.width * 0.40f, this.size.height * 0.76f)
                            val p2 = Offset(this.size.width * 0.84f, this.size.height * 0.26f)
                            val firstLeg = (p / 0.42f).coerceIn(0f, 1f)
                            drawLine(
                                color = onPrimary,
                                start = p0,
                                end = Offset(
                                    p0.x + (p1.x - p0.x) * firstLeg,
                                    p0.y + (p1.y - p0.y) * firstLeg,
                                ),
                                strokeWidth = strokeW,
                                cap = StrokeCap.Round,
                            )
                            if (p > 0.42f) {
                                val secondLeg = ((p - 0.42f) / 0.58f).coerceIn(0f, 1f)
                                drawLine(
                                    color = onPrimary,
                                    start = p1,
                                    end = Offset(
                                        p1.x + (p2.x - p1.x) * secondLeg,
                                        p1.y + (p2.y - p1.y) * secondLeg,
                                    ),
                                    strokeWidth = strokeW,
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StackBookLeaf(
    width: Dp,
    height: Dp,
    isReady: Boolean,
    openFactorProvider: () -> Float,
    offsetXMul: Float,
    spreadSign: Float,
    rotZOffsetMul: Float,
    rotYMul: Float,
    inkAlpha: Float,
    accent: Color,
    surfaceColor: Color,
    drawLines: Boolean,
) {
    val fill = remember(surfaceColor, accent, inkAlpha) { lerp(surfaceColor, accent, inkAlpha) }
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .graphicsLayer {
                val openFactor = openFactorProvider()
                val baseRotZ = if (isReady) -10f else -34f - openFactor * 10f
                val baseRotY = -openFactor * 36f
                val spreadDp = if (isReady) 3f else 7f + openFactor * 3.5f
                transformOrigin = TransformOrigin(0.10f, 0.88f)
                cameraDistance = 10f * density
                translationX = (5f + openFactor * offsetXMul).dp.toPx()
                translationY = (spreadDp * spreadSign).dp.toPx()
                rotationZ = baseRotZ + openFactor * rotZOffsetMul
                rotationY = baseRotY * rotYMul
            }
            .background(color = fill, shape = OrbLeafShape)
            .border(width = 1.25.dp, color = accent, shape = OrbLeafShape)
            .then(
                if (drawLines) {
                    Modifier.drawBehind {
                        val lineColor = accent.copy(alpha = 0.65f)
                        val strokePx = 1.1.dp.toPx()
                        val left = size.width * 0.22f
                        val right = size.width * 0.78f
                        drawLine(lineColor, Offset(left, size.height * 0.20f), Offset(right, size.height * 0.20f), strokePx)
                        drawLine(lineColor, Offset(left, size.height * 0.36f), Offset(right, size.height * 0.36f), strokePx)
                    }
                } else {
                    Modifier
                },
            ),
    )
}

@Composable
private fun GlidingDataSheet(
    phaseProvider: () -> Float,
    width: Dp,
    height: Dp,
    accent: Color,
    surfaceColor: Color,
) {
    val fill = remember(surfaceColor, accent) { lerp(surfaceColor, accent, 0.26f) }
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .graphicsLayer {
                val phase = phaseProvider()
                val t = SheetGlideEasing.transform(phase.coerceIn(0f, 1f))
                val sheetAlpha = when {
                    phase < 0.22f -> (phase / 0.22f) * 0.90f
                    phase < 0.74f -> 0.90f
                    else -> ((1f - phase) / 0.26f).coerceIn(0f, 1f) * 0.90f
                }
                cameraDistance = 10f * density
                val startX = 24.dp.toPx()
                val startY = (-38).dp.toPx()
                translationX = startX * (1f - t) + 2.dp.toPx() * t
                translationY = startY * (1f - t) + 1.dp.toPx() * t
                rotationZ = 18f * (1f - t) + (-28f) * t
                rotationY = -56f * (1f - t)
                val sc = 0.72f + 0.24f * t
                scaleX = sc
                scaleY = sc
                alpha = sheetAlpha
            }
            .background(color = fill, shape = OrbLeafShape)
            .border(width = 1.dp, color = accent, shape = OrbLeafShape),
    )
}
