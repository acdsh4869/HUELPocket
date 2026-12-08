package com.huelpocket.bentoui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
data class BentoDockTab(
    val key: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val showBadge: Boolean = false,
)

/** 底栏为页面滚动区预留的底部空间（供各 Tab 列表末尾避让浮空胶囊） */
val BENTO_DOCK_CLEARANCE: Dp = 104.dp

/**
 * 悬浮「极清液态」4-Tab 底部导航栏（纯两态零频闪版）：
 *
 * - 几何：左右 22.dp、高 58.dp、圆角 29.dp、离底 `maxOf(navBarBottom + 10.dp, 26.dp)`。
 * - 纯两态视觉（杜绝 3 层叠加频闪）：
 *   1. **按下 / 拖动中**：胶囊直接转为饱和深色主题底（轻盈放大），无中间透明/白玻璃闪变；
 *   2. **松开 / 静止确认态**：柔和过渡回极清透浅色主题雾底，零外阴影、绝不发灰。
 * - 交互模型：
 *   - 拖动时上方页面完全静止，跨 Tab 触发轻震反馈（`CLOCK_TICK`）；
 *   - **松手瞬间才触发独立路由跳转**（[onSelect]）。
 */
@Composable
fun LiquidLensDock(
    tabs: List<BentoDockTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onReselect: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    val colors = BentoTheme.colors
    val view = LocalView.current
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val scope = rememberCoroutineScope()

    val safeSelected = selectedIndex.coerceIn(0, tabs.lastIndex)

    // 黄金离底高度：全面屏无小白条时也有 >= 26.dp 的舒展浮空感
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dockBottomPadding = maxOf(navBottom + 10.dp, 26.dp)

    var dockPressed by remember { mutableStateOf(false) }
    var dockDragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableFloatStateOf(safeSelected.toFloat()) }
    var hoverIndex by remember { mutableIntStateOf(safeSelected) }

    // 纯两态：仅在手指按住/拖动期间加深颜色，松手立刻回归浅色，零二次频闪
    val isActive = dockPressed || dockDragging

    val latestSelected by rememberUpdatedState(safeSelected)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnReselect by rememberUpdatedState(onReselect)

    // 滑块位置（仅在 graphicsLayer 绘图阶段读取，零高频重组）
    val settledPos = remember { Animatable(safeSelected.toFloat()) }
    val lastIdx = remember { intArrayOf(safeSelected) }
    LaunchedEffect(safeSelected) {
        val dist = abs(safeSelected - lastIdx[0])
        lastIdx[0] = safeSelected
        if (dist > 0 && !dockDragging) {
            settledPos.animateTo(
                targetValue = safeSelected.toFloat(),
                animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMediumLow),
            )
        } else if (!dockDragging) {
            settledPos.snapTo(safeSelected.toFloat())
        }
    }

    // 仅在按下/拖动时轻微舒展放大，松手平稳复原
    val pillScaleX by animateFloatAsState(
        targetValue = if (dockDragging) 1.09f else if (dockPressed) 1.04f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "dockPillScaleX",
    )
    val pillScaleY by animateFloatAsState(
        targetValue = if (dockDragging) 1.10f else if (dockPressed) 1.04f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "dockPillScaleY",
    )

    val dockShape = RoundedCornerShape(29.dp)
    val pillShape = RoundedCornerShape(25.dp)

    val dockBg = if (colors.isDark) {
        Color(0xFF161A24).copy(alpha = 0.90f)
    } else {
        Color.White.copy(alpha = 0.90f)
    }
    val dockBorderColor = if (colors.isDark) {
        Color.White.copy(alpha = 0.13f)
    } else {
        Color.White.copy(alpha = 0.94f)
    }

    // 纯两态配色：按下直接深色，松开回归极清透浅色（彻底消除白层/灰影三段频闪）
    val pillBg by animateColorAsState(
        targetValue = if (isActive) {
            if (colors.isDark) {
                colors.accent.copy(alpha = 0.34f)
            } else {
                colors.accent.copy(alpha = 0.25f)
            }
        } else {
            if (colors.isDark) {
                colors.accent.copy(alpha = 0.16f)
            } else {
                colors.accent.copy(alpha = 0.10f)
            }
        },
        animationSpec = tween(durationMillis = if (isActive) 90 else 190),
        label = "dockPillBg",
    )
    val pillBorder by animateColorAsState(
        targetValue = if (isActive) {
            colors.accent.copy(alpha = if (colors.isDark) 0.36f else 0.22f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = if (isActive) 90 else 190),
        label = "dockPillBorder",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 22.dp, end = 22.dp, bottom = dockBottomPadding),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp),
        ) {
            val padDp = 4.dp
            val slotWidthDp = (maxWidth - padDp * 2) / tabs.size
            val slotWidthPx = with(density) { slotWidthDp.toPx() }

            // 1. 外壳清透胶囊
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .shadow(
                        elevation = if (colors.isDark) 14.dp else 10.dp,
                        shape = dockShape,
                        ambientColor = Color.Black.copy(alpha = if (colors.isDark) 0.50f else 0.09f),
                        spotColor = Color.Black.copy(alpha = if (colors.isDark) 0.50f else 0.11f),
                    )
                    .clip(dockShape)
                    .background(dockBg, dockShape)
                    .border(1.dp, dockBorderColor, dockShape),
            )

            // 2. 纯两态指示胶囊（无外阴影、无额外白玻璃/渐变叠加层，零频闪）
            Box(
                modifier = Modifier
                    .padding(vertical = padDp, horizontal = padDp)
                    .width(slotWidthDp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val p = if (dockDragging) dragPos else settledPos.value
                        translationX = p * slotWidthPx
                        scaleX = pillScaleX
                        scaleY = pillScaleY
                    }
                    .clip(pillShape)
                    .background(pillBg, pillShape)
                    .then(
                        if (pillBorder != Color.Transparent) {
                            Modifier.border(1.dp, pillBorder, pillShape)
                        } else {
                            Modifier
                        },
                    ),
            )

            // 3. 4 个 Tab 图标文案 + 统一轻触/拖滑手势（坐标已在 padding(padDp) 内，不再二次减 padPx）
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padDp)
                    .pointerInput(tabs.size, slotWidthPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            dockPressed = true
                            val startX = down.position.x
                            val startY = down.position.y
                            val downSlot = (startX / slotWidthPx)
                                .toInt()
                                .coerceIn(0, tabs.lastIndex)
                            var hasDragged = false
                            var lastHapticIdx = latestSelected
                            dragPos = latestSelected.toFloat()
                            hoverIndex = latestSelected

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    dockPressed = false
                                    if (hasDragged) {
                                        val target = dragPos.roundToInt().coerceIn(0, tabs.lastIndex)
                                        val releaseFrom = dragPos
                                        dockDragging = false
                                        scope.launch {
                                            settledPos.snapTo(releaseFrom)
                                            settledPos.animateTo(
                                                targetValue = target.toFloat(),
                                                animationSpec = spring(
                                                    dampingRatio = 0.74f,
                                                    stiffness = Spring.StiffnessMediumLow,
                                                ),
                                            )
                                        }
                                        // 松手瞬间才触发独立路由跳转 + 轻震动确认
                                        if (target != latestSelected) {
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            latestOnSelect(target)
                                        } else {
                                            latestOnReselect(target)
                                        }
                                    } else {
                                        val clicked = (change.position.x / slotWidthPx)
                                            .toInt()
                                            .coerceIn(0, tabs.lastIndex)
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        if (clicked == latestSelected) {
                                            latestOnReselect(clicked)
                                        } else {
                                            latestOnSelect(clicked)
                                        }
                                    }
                                    break
                                }

                                val dx = change.position.x - startX
                                val dy = change.position.y - startY
                                if (!hasDragged && abs(dx) > touchSlop * 0.75f && abs(dx) > abs(dy)) {
                                    hasDragged = true
                                    dockDragging = true
                                    lastHapticIdx = downSlot
                                    hoverIndex = downSlot
                                }
                                if (hasDragged) {
                                    change.consume()
                                    val raw = (change.position.x - slotWidthPx / 2f) / slotWidthPx
                                    val maxP = tabs.lastIndex.toFloat()
                                    val rubber = when {
                                        raw < 0f -> raw * 0.22f
                                        raw > maxP -> maxP + (raw - maxP) * 0.22f
                                        else -> raw
                                    }
                                    dragPos = rubber

                                    val nearest = rubber.roundToInt().coerceIn(0, tabs.lastIndex)
                                    if (nearest != lastHapticIdx) {
                                        lastHapticIdx = nearest
                                        hoverIndex = nearest
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                }
                            }
                        }
                    },
            ) {
                val activeDisplayIdx = if (dockDragging) hoverIndex else safeSelected

                tabs.forEachIndexed { idx, tab ->
                    val isSelected = idx == activeDisplayIdx
                    val tint by animateColorAsState(
                        targetValue = if (isSelected) {
                            colors.accent
                        } else if (colors.isDark) {
                            colors.textSecondary
                        } else {
                            Color(0xFF333D4B)
                        },
                        animationSpec = tween(160),
                        label = "dockTabTint$idx",
                    )
                    val itemScale by animateFloatAsState(
                        targetValue = if (isSelected && dockDragging) 1.11f else if (isSelected) 1.03f else 1f,
                        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
                        label = "dockTabScale$idx",
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics(mergeDescendants = true) {
                                role = Role.Tab
                                selected = isSelected
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.graphicsLayer {
                                scaleX = itemScale
                                scaleY = itemScale
                            },
                        ) {
                            Box {
                                Icon(
                                    imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label,
                                    tint = tint,
                                    modifier = Modifier.size(21.dp),
                                )
                                if (tab.showBadge) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(colors.danger)
                                            .border(1.5.dp, colors.surface, CircleShape),
                                    )
                                }
                            }
                            Text(
                                text = tab.label,
                                color = tint,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
