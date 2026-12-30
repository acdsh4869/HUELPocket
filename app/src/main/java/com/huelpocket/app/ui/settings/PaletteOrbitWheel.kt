package com.huelpocket.app.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.huelpocket.app.data.prefs.ColorPalette
import com.huelpocket.app.ui.theme.rememberAppColorScheme
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ColorPalette.wheelLabel(): String = when (this) {
    ColorPalette.NEUTRAL -> "中性灰"
    ColorPalette.DYNAMIC -> "跟随壁纸"
    ColorPalette.CLAUDE_CLAY -> "陶土橙"
    ColorPalette.MOCHA_BROWN -> "拿铁棕"
    ColorPalette.LAMBORGHINI_GOLD -> "流光黑金"
    ColorPalette.SAGE_GREEN -> "青苔鼠尾草"
    ColorPalette.GREEN -> "松柏绿"
    ColorPalette.TEAL -> "海盐青"
    ColorPalette.NORD_BLUE -> "北欧霜蓝"
    ColorPalette.LINEAR_INDIGO -> "暗夜靛紫"
    ColorPalette.PURPLE -> "紫罗兰"
    ColorPalette.ROSE_PINE -> "烟灰粉"
    ColorPalette.BURGUNDY_RED -> "勃艮第酒红"
}

/**
 * 纯 RGB → 色相（度）。无彩色（灰度 / 近灰 / 极暗）返回 `null`：
 * 中性灰主题没有可展示的色相，界面上用「—」而不是编一个 0°。
 */
internal fun colorHueDegrees(color: Color): Int? {
    val r = color.red
    val g = color.green
    val b = color.blue
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    if (delta < 0.02f || maxC == 0f || delta / maxC < 0.05f) return null
    val hue = when (maxC) {
        r -> 60f * (((g - b) / delta) % 6f)
        g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    val normalized = ((hue % 360f) + 360f) % 360f
    return normalized.roundToInt() % 360
}

/** 「343°」/「—」：中心圆盘与顶栏胶囊共用同一份色相文案。 */
internal fun formatPaletteHue(color: Color): String =
    colorHueDegrees(color)?.let { "$it°" } ?: "—"

/** 「343° 烟灰粉」：顶栏胶囊的完整徽标文案。 */
internal fun formatPaletteBadge(color: Color, palette: ColorPalette): String =
    "${formatPaletteHue(color)} ${palette.wheelLabel()}"

/** 色珠命中区固定 40dp：珠体缩放动画只在内部绘制层做，布局坐标永不抖动。 */
private val HIT_TARGET_SIZE = 40.dp

/** 内部可缩放珠体（未选中时也是 31dp 的占位，保证命中区与视觉中心一致）。 */
private val BEAD_BODY_SIZE = 31.dp

/** 内部实色色珠直径。 */
private val BEAD_COLOR_SIZE = 23.dp

/**
 * 无边框 12 色珠悬浮转盘：
 * - 无圆形底框、无虚线轨道与外圈线条，12 颗纯色色珠直接映射现有的 12 套精调主题；
 * - 选中色珠弹簧放大 1.15×，带白色间隙环 + 同色细描边，中心柔和光晕包裹实色主圆盘，
 *   实时显示当前主题色相与名称。
 */
@Composable
internal fun PaletteOrbitWheel(
    selectedPalette: ColorPalette,
    effectiveDark: Boolean,
    dynamicWallpaperActive: Boolean,
    enabled: Boolean,
    onSelectPalette: (palette: ColorPalette, fromDrag: Boolean) -> Unit,
    onDragSettled: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palettes = ColorPalette.CURATED_WHEEL_ORDER
    val count = palettes.size
    val activePalette = if (dynamicWallpaperActive) ColorPalette.DYNAMIC else selectedPalette
    val activeScheme = rememberAppColorScheme(palette = activePalette, dark = effectiveDark)
    val schemes = palettes.map { rememberAppColorScheme(palette = it, dark = effectiveDark) }

    // 中心盘颜色随选择平滑过渡：硬切换会闪一下，尤其在深浅色同时变化的边界
    val animatedPrimary by animateColorAsState(
        targetValue = activeScheme.primary,
        animationSpec = tween(220),
        label = "wheelPrimary",
    )
    val animatedOnPrimary by animateColorAsState(
        targetValue = activeScheme.onPrimary,
        animationSpec = tween(220),
        label = "wheelOnPrimary",
    )

    val latestSelected by rememberUpdatedState(selectedPalette)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnSelect by rememberUpdatedState(onSelectPalette)
    val latestOnDragSettled by rememberUpdatedState(onDragSettled)
    val scope = rememberCoroutineScope()
    val rotationDeg = remember { Animatable(0f) }

    val wheelSize = 216.dp

    BoxWithConstraints(
        modifier = modifier
            .size(wheelSize)
            .alpha(if (dynamicWallpaperActive) 0.42f else 1f)
            .pointerInput(count) {
                var lastAngleDeg = 0f
                var activeIndex = palettes.indexOf(latestSelected).coerceAtLeast(0)
                val cx = size.width / 2f
                val cy = size.height / 2f

                fun angleOf(pos: Offset): Float =
                    (atan2(pos.y - cy, pos.x - cx) * (180.0 / PI)).toFloat()

                detectDragGestures(
                    onDragStart = { startPos ->
                        if (!latestEnabled) return@detectDragGestures
                        lastAngleDeg = angleOf(startPos)
                        activeIndex = palettes.indexOf(latestSelected).coerceAtLeast(0)
                    },
                    onDragEnd = {
                        if (!latestEnabled) return@detectDragGestures
                        latestOnDragSettled()
                        scope.launch {
                            val snapped = (rotationDeg.value / 30f).roundToInt() * 30f
                            rotationDeg.animateTo(
                                targetValue = snapped,
                                animationSpec = spring(
                                    dampingRatio = 0.76f,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            )
                        }
                    },
                    onDragCancel = {
                        if (!latestEnabled) return@detectDragGestures
                        latestOnDragSettled()
                        scope.launch {
                            rotationDeg.animateTo(
                                targetValue = (rotationDeg.value / 30f).roundToInt() * 30f,
                                animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMediumLow),
                            )
                        }
                    },
                ) { change, _ ->
                    if (!latestEnabled) return@detectDragGestures
                    change.consume()
                    val currentAngle = angleOf(change.position)
                    var delta = currentAngle - lastAngleDeg
                    if (delta > 180f) delta -= 360f
                    if (delta < -180f) delta += 360f
                    lastAngleDeg = currentAngle

                    val nextRot = rotationDeg.value + delta
                    scope.launch { rotationDeg.snapTo(nextRot) }

                    val stepAngle = 360f / count
                    val norm = (((-nextRot) % 360f) + 360f) % 360f
                    val nextIdx = (norm / stepAngle).roundToInt() % count
                    if (nextIdx != activeIndex) {
                        activeIndex = nextIdx
                        latestOnSelect(palettes[nextIdx], true)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val boxPx = with(density) { wheelSize.toPx() }
        val cxPx = boxPx / 2f
        val cyPx = boxPx / 2f
        val orbitRadiusPx = with(density) { 78.dp.toPx() }
        val hitTargetPx = with(density) { HIT_TARGET_SIZE.toPx() }
        val spacerColor = if (effectiveDark) MaterialTheme.colorScheme.surface else Color.White

        // 外圈 12 颗悬浮纯色色珠（无线条边框；rotationDeg 仅在 offset 布局阶段读取，旋转零重组）
        palettes.forEachIndexed { index, palette ->
            val scheme = schemes[index]
            val selected = !dynamicWallpaperActive && palette == selectedPalette
            val baseAngleDeg = index * (360f / count) - 90f
            val beadScale by animateFloatAsState(
                targetValue = if (selected) 1.15f else 1f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                label = "beadScale",
            )
            val selectionProgress by animateFloatAsState(
                targetValue = if (selected) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
                label = "beadSelection",
            )
            val clampedSelection = selectionProgress.coerceIn(0f, 1f)

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset {
                        val angleRad = (baseAngleDeg + rotationDeg.value) * (PI / 180.0)
                        IntOffset(
                            x = (cxPx + orbitRadiusPx * cos(angleRad) - hitTargetPx / 2f).roundToInt(),
                            y = (cyPx + orbitRadiusPx * sin(angleRad) - hitTargetPx / 2f).roundToInt(),
                        )
                    }
                    .size(HIT_TARGET_SIZE)
                    .semantics { this.selected = selected }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelectPalette(palette, false) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(BEAD_BODY_SIZE)
                        .graphicsLayer {
                            scaleX = beadScale
                            scaleY = beadScale
                        }
                        .shadow(
                            elevation = (5f * clampedSelection).dp,
                            shape = CircleShape,
                            ambientColor = scheme.primary.copy(alpha = 0.45f),
                            spotColor = scheme.primary.copy(alpha = 0.45f),
                        )
                        .border(
                            width = 1.5.dp,
                            color = scheme.primary.copy(alpha = clampedSelection),
                            shape = CircleShape,
                        )
                        .padding(1.5.dp)
                        .background(spacerColor.copy(alpha = clampedSelection), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(BEAD_COLOR_SIZE)
                            .clip(CircleShape)
                            .background(scheme.primary),
                    )
                }
            }
        }

        // 中心光晕 + 实色圆盘（色相度数 + 主题名）
        Box(
            modifier = Modifier
                .size(156.dp)
                .background(
                    brush = Brush.radialGradient(
                        0.00f to animatedPrimary.copy(alpha = if (effectiveDark) 0.44f else 0.34f),
                        0.64f to animatedPrimary.copy(alpha = if (effectiveDark) 0.30f else 0.22f),
                        0.82f to animatedPrimary.copy(alpha = if (effectiveDark) 0.12f else 0.08f),
                        1.00f to Color.Transparent,
                    ),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .size(104.dp)
                    .shadow(
                        elevation = 10.dp,
                        shape = CircleShape,
                        ambientColor = animatedPrimary,
                        spotColor = animatedPrimary,
                    )
                    .clip(CircleShape)
                    .background(animatedPrimary)
                    .padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = formatPaletteHue(activeScheme.primary),
                    style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = animatedOnPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (dynamicWallpaperActive) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = animatedOnPrimary.copy(alpha = 0.9f),
                            modifier = Modifier.size(12.dp),
                        )
                    }
                    Text(
                        text = activePalette.wheelLabel(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = animatedOnPrimary.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
