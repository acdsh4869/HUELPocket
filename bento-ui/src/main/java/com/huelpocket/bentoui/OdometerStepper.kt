package com.huelpocket.bentoui

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * 机械里程表步进器（复刻 `guanmo-ai/ui-moments` `#odometer-stepper`）。
 *
 * - 数字逐位上下翻滚 + 弹簧过冲回弹，带上下渐隐滚轮视口遮罩；
 * - 支持长按连发加速（首次等待 420ms，随后 140ms 起每次 ×0.86 递减至 45ms）；
 * - 触达边界时整张卡片 ±4dp 轻抖动 + 触觉提示，绝不静默卡死；
 * - 点击中央数字区仍支持键盘直输任意精确数值，兼顾极速微调与自由度。
 */
@Composable
fun OdometerStepper(
    label: String,
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    step: Int = 1,
    unit: String = "",
    allowDirectInput: Boolean = true,
) {
    val colors = BentoTheme.colors
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val clamped = value.coerceIn(range.first, range.last)
    val latestValue by rememberUpdatedState(clamped)
    val latestOnChange by rememberUpdatedState(onValueChange)

    val shakeX = remember { Animatable(0f) }
    var directInputOpen by remember { mutableStateOf(false) }

    // 记录上次方向，保证多位数增减时所有变化位沿一致方向翻滚
    var lastDir by remember { mutableIntStateOf(1) }

    fun triggerShake() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        }
        view.performHapticFeedback(code)
        scope.launch {
            val px = with(density) { 4.dp.toPx() }
            shakeX.snapTo(0f)
            shakeX.animateTo(-px, tween(55))
            shakeX.animateTo(px, tween(70))
            shakeX.animateTo(-px * 0.5f, tween(60))
            shakeX.animateTo(0f, tween(65))
        }
    }

    fun bump(dir: Int) {
        val cur = latestValue
        val next = (cur + dir * step).coerceIn(range.first, range.last)
        if (next == cur) {
            triggerShake()
            return
        }
        lastDir = dir
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        latestOnChange(next)
    }

    val cardShape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier
            .graphicsLayer { translationX = shakeX.value }
            .clip(cardShape)
            .background(colors.surfaceSubtle, cardShape)
            .border(1.dp, colors.borderHairline, cardShape)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (unit.isNotBlank()) {
                Text(
                    text = unit,
                    color = colors.textTertiary,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            HoldRepeatStepButton(
                isPlus = false,
                description = "减少$label",
                atLimit = clamped <= range.first,
                onStep = { bump(-1) },
            )

            // 机械里程表滚轮视口（支持点击直输）
            Box(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .then(
                        if (allowDirectInput) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = { directInputOpen = true },
                            )
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 6.dp)
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.16f to Color.Black,
                                0.84f to Color.Black,
                                1.0f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                val digits = clamped.toString()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    digits.forEachIndexed { pos, ch ->
                        val fromRight = digits.length - 1 - pos
                        androidx.compose.runtime.key(fromRight) {
                            AnimatedContent(
                                targetState = ch,
                                transitionSpec = {
                                    val upward = lastDir >= 0
                                    val slideSpec = spring<androidx.compose.ui.unit.IntOffset>(
                                        dampingRatio = 0.68f,
                                        stiffness = Spring.StiffnessMedium,
                                    )
                                    val enter = slideInVertically(slideSpec) { h -> if (upward) h else -h } +
                                        fadeIn(tween(150))
                                    val exit = slideOutVertically(slideSpec) { h -> if (upward) -h else h } +
                                        fadeOut(tween(120))
                                    enter togetherWith exit
                                },
                                label = "odoDigit$fromRight",
                            ) { digitChar ->
                                Text(
                                    text = digitChar.toString(),
                                    color = colors.textPrimary,
                                    style = BentoTheme.typography.tabularBody.copy(
                                        fontSize = 21.sp,
                                        lineHeight = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            HoldRepeatStepButton(
                isPlus = true,
                description = "增加$label",
                atLimit = clamped >= range.last,
                onStep = { bump(1) },
            )
        }
    }

    if (directInputOpen) {
        var draft by remember(clamped) { mutableStateOf(clamped.toString()) }
        val parsed = draft.toIntOrNull()
        val valid = parsed != null && parsed in range
        AlertDialog(
            onDismissRequest = { directInputOpen = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = colors.surfaceElevated,
            title = {
                Text(
                    text = "输入$label",
                    style = BentoTheme.typography.cardTitle,
                    color = colors.textPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { raw -> draft = raw.filter(Char::isDigit).take(4) },
                        label = { Text("${range.first} ~ ${range.last}${if (unit.isNotBlank()) " $unit" else ""}") },
                        singleLine = true,
                        isError = draft.isNotEmpty() && !valid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = parsed != null,
                    onClick = {
                        val n = (parsed ?: clamped).coerceIn(range.first, range.last)
                        lastDir = if (n >= clamped) 1 else -1
                        onValueChange(n)
                        directInputOpen = false
                    },
                ) {
                    Text("确定", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { directInputOpen = false }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }
}

@Composable
private fun HoldRepeatStepButton(
    isPlus: Boolean,
    description: String,
    atLimit: Boolean,
    onStep: () -> Unit,
) {
    val colors = BentoTheme.colors
    val scope = rememberCoroutineScope()
    val latestOnStep by rememberUpdatedState(onStep)
    var pressed by remember { mutableStateOf(false) }

    val btnShape = RoundedCornerShape(10.dp)
    val glyphColor = if (pressed) colors.accent else colors.textPrimary

    Box(
        modifier = Modifier
            .size(32.dp)
            .graphicsLayer {
                val s = if (pressed) 0.88f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(btnShape)
            .background(if (pressed) colors.accentSoft else colors.surfaceElevated, btnShape)
            .border(1.dp, colors.borderHairline, btnShape)
            .alpha(if (atLimit) 0.38f else 1f)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    latestOnStep()
                    val repeatJob = scope.launch {
                        // 复刻 ui-moments 原生连发加速曲线：420ms -> 140ms × 0.86 -> 45ms
                        delay(420L)
                        var interval = 140f
                        while (true) {
                            latestOnStep()
                            delay(interval.roundToLong())
                            interval = (interval * 0.86f).coerceAtLeast(45f)
                        }
                    }
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        repeatJob.cancel()
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(12.dp)) {
            val stroke = 1.9.dp.toPx()
            val midY = size.height / 2f
            val midX = size.width / 2f
            drawLine(
                color = glyphColor,
                start = Offset(1f, midY),
                end = Offset(size.width - 1f, midY),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            if (isPlus) {
                drawLine(
                    color = glyphColor,
                    start = Offset(midX, 1f),
                    end = Offset(midX, size.height - 1f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
