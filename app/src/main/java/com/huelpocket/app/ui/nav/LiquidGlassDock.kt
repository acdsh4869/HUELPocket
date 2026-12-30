package com.huelpocket.app.ui.nav

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.glassui.GlassTheme
import com.huelpocket.glassui.LiquidBackdropState
import com.huelpocket.glassui.LiquidGlassStyle
import com.huelpocket.glassui.LiquidGlassSurface
import com.huelpocket.glassui.liquidGlassBackdrop
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 底部悬浮胶囊 Dock 的表面视觉风格抽象。
 *
 * 预留给后续「风格 + 调色盘」主题拆分：所有配色均由 [MaterialTheme.colorScheme] 与 [GlassTheme.colors]
 * 派生，不硬编码固定色值；切换风格无需改动 [AppNav] 导航骨架。
 */
@Immutable
sealed interface DockSurfaceStyle {
    /** 液态玻璃折射胶囊（API 33+ AGSL 透镜折射，API 31–32 平滑模糊/毛玻璃降级）。 */
    data object LiquidGlass : DockSurfaceStyle

    /** 预留扩展位：纯色扁平胶囊（Material 语义容器色 + 细描边）。 */
    data object Flat : DockSurfaceStyle

    /** 预留扩展位：极简轻透胶囊（高透明底色 + 细描边高亮环）。 */
    data object Minimal : DockSurfaceStyle
}

/** 当前生效的底部 Dock 风格；默认液态玻璃，后续由主题层按用户选择注入。 */
val LocalDockSurfaceStyle = staticCompositionLocalOf<DockSurfaceStyle> { DockSurfaceStyle.LiquidGlass }

/**
 * 纯逻辑的 Dock 拖动格位与松手提交决策（无 Compose 依赖，便于单测回归）。
 *
 * 设计要点：
 * - 拖动滑过中间 Tab 时**绝不切页**，仅更新视觉滑块位置与图标高亮；
 * - 仅在 [resolveCommitSlot]（`onDragEnd`）提交一次目标 Tab，彻底消除滑过 WebView Tab 时的反复挂卸与
 *   `CookieManager.flush()` 卡顿；
 * - 保留短距快甩（fling）补切一格的轻扫手感。
 */
internal object DockDragLogic {
    fun slotAt(x: Float, width: Float, count: Int): Int {
        if (count <= 1) return 0
        val safeWidth = width.coerceAtLeast(1f)
        return ((x / safeWidth) * count).toInt().coerceIn(0, count - 1)
    }

    fun fractionAt(x: Float, width: Float, count: Int): Float {
        if (count <= 1) return 0f
        val safeWidth = width.coerceAtLeast(1f)
        return ((x / safeWidth) * count - 0.5f).coerceIn(0f, (count - 1).toFloat())
    }

    /**
     * 松手时计算最终需要提交的 Tab 序号；若仍停留在原 Tab 则返回 `null`（无需触发 `switchTab`）。
     */
    fun resolveCommitSlot(
        startSlot: Int,
        hoveredSlot: Int,
        totalDragPx: Float,
        velocityPxPerSec: Float,
        flingThresholdPxPerSec: Float,
        count: Int,
    ): Int? {
        if (count <= 1) return null
        val target = if (hoveredSlot == startSlot && abs(velocityPxPerSec) > flingThresholdPxPerSec) {
            val dir = if (totalDragPx > 0f || (totalDragPx == 0f && velocityPxPerSec > 0f)) 1 else -1
            (startSlot + dir).coerceIn(0, count - 1)
        } else {
            hoveredSlot.coerceIn(0, count - 1)
        }
        return target.takeIf { it != startSlot }
    }
}

/**
 * 悬浮胶囊 Dock（独立隔离 Composable）。
 *
 * 所有高频动画状态（滑块位移动画、按压微缩放、拖拽折射增强与弹性拉伸）均仅在
 * `graphicsLayer` / `drawBehind` 阶段读取，拖拽与弹簧回弹期间不触发整棵导航树重组。
 */
@Composable
internal fun LiquidGlassDock(
    currentRoute: String?,
    hasUpdate: Boolean,
    backdrop: LiquidBackdropState?,
    onSelectTab: (String) -> Unit,
    modifier: Modifier = Modifier,
    style: DockSurfaceStyle = LocalDockSurfaceStyle.current,
) {
    val destinations = Destination.entries
    val selectedIndex = destinations
        .indexOfFirst { it.route == currentRoute }
        .coerceAtLeast(0)

    val latestSelectedIndex by rememberUpdatedState(selectedIndex)
    val latestOnSelectTab by rememberUpdatedState(onSelectTab)
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    fun triggerDockTick() {
        if (!view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val indicatorSlot = remember { Animatable(selectedIndex.toFloat()) }
    // 拖拽速度引起的液滴弹性拉伸改由 Animatable 驱动、仅在 graphicsLayer 内读取，
    // 彻底消除拖动期间每帧（120Hz）写 mutableFloatStateOf 触发整棵 Dock 重组。
    val stretchAnim = remember { Animatable(0f) }
    var isPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var hoveredSlot by remember { mutableStateOf<Int?>(null) }

    // 非拖拽态跟随目标 Tab 弹簧滑入
    LaunchedEffect(selectedIndex, isDragging) {
        if (!isDragging) {
            indicatorSlot.animateTo(
                targetValue = selectedIndex.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.74f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    // 按下微缩放（外框轻压 + 滑块液滴轻胀）—— 仅在 graphicsLayer lambda 内读取，零重组
    val pressProgress = animateFloatAsState(
        targetValue = if (isPressed || isDragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "dockPressProgress",
    )
    val dragProgress = animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow),
        label = "dockDragProgress",
    )

    val dockOuterModifier = modifier
        .navigationBarsPadding()
        .padding(horizontal = 20.dp, vertical = 8.dp)
        .fillMaxWidth()
        .height(64.dp)
        .graphicsLayer {
            // 保持克制的按下微缩放手感，拖拽时轻微回弹舒展
            val s = 1f - 0.014f * pressProgress.value + 0.008f * dragProgress.value
            scaleX = s
            scaleY = s
        }

    DockShell(
        style = style,
        backdrop = backdrop,
        modifier = dockOuterModifier,
    ) {
        val trackWindowPos = remember { mutableStateOf(Offset.Unspecified) }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    trackWindowPos.value = coords.positionInWindow()
                }
                // 仅监听按下/抬起用于微缩放，不消费事件，不影响子项点击与横向拖拽
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        isPressed = true
                        try {
                            while (true) {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                if (event.changes.none { it.pressed }) break
                            }
                        } finally {
                            isPressed = false
                        }
                    }
                }
                // key = Unit：拖拽中途绝不中断手势；仅在松手 onDragEnd 时提交一次 switchTab
                .pointerInput(Unit) {
                    val count = destinations.size
                    val tracker = VelocityTracker()
                    val flingVelocityPx = 500.dp.toPx()
                    var startSlot = 0
                    var lastHovered = 0
                    var currentX = 0f
                    var totalDrag = 0f

                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            tracker.resetTracking()
                            currentX = offset.x
                            totalDrag = 0f
                            startSlot = latestSelectedIndex
                            val initialHover = DockDragLogic.slotAt(currentX, size.width.toFloat(), count)
                            lastHovered = initialHover
                            isDragging = true
                            hoveredSlot = initialHover
                            val fraction = DockDragLogic.fractionAt(currentX, size.width.toFloat(), count)
                            scope.launch {
                                stretchAnim.snapTo(0f)
                                indicatorSlot.snapTo(fraction)
                            }
                            if (initialHover != startSlot) {
                                triggerDockTick()
                            }
                        },
                        onDragEnd = {
                            val velocity = tracker.calculateVelocity().x
                            val commitSlot = DockDragLogic.resolveCommitSlot(
                                startSlot = startSlot,
                                hoveredSlot = lastHovered,
                                totalDragPx = totalDrag,
                                velocityPxPerSec = velocity,
                                flingThresholdPxPerSec = flingVelocityPx,
                                count = count,
                            )
                            isDragging = false
                            hoveredSlot = null
                            tracker.resetTracking()
                            totalDrag = 0f
                            scope.launch {
                                stretchAnim.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = 0.68f,
                                        stiffness = Spring.StiffnessMedium,
                                    ),
                                )
                            }
                            if (commitSlot != null) {
                                if (commitSlot != lastHovered) {
                                    triggerDockTick()
                                }
                                latestOnSelectTab(destinations[commitSlot].route)
                            } else {
                                scope.launch {
                                    indicatorSlot.animateTo(
                                        targetValue = latestSelectedIndex.toFloat(),
                                        animationSpec = spring(
                                            dampingRatio = 0.74f,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    )
                                }
                            }
                        },
                        onDragCancel = {
                            isDragging = false
                            hoveredSlot = null
                            tracker.resetTracking()
                            totalDrag = 0f
                            scope.launch {
                                stretchAnim.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = 0.68f,
                                        stiffness = Spring.StiffnessMedium,
                                    ),
                                )
                            }
                            scope.launch {
                                indicatorSlot.animateTo(
                                    targetValue = latestSelectedIndex.toFloat(),
                                    animationSpec = spring(
                                        dampingRatio = 0.74f,
                                        stiffness = Spring.StiffnessMediumLow,
                                    ),
                                )
                            }
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        totalDrag += dragAmount
                        currentX = change.position.x
                        val targetStretch = (abs(dragAmount) / 28f).coerceIn(0f, 1f)
                        val fraction = DockDragLogic.fractionAt(currentX, size.width.toFloat(), count)
                        scope.launch { indicatorSlot.snapTo(fraction) }
                        scope.launch {
                            stretchAnim.animateTo(
                                targetValue = targetStretch,
                                animationSpec = spring(
                                    dampingRatio = 0.68f,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            )
                        }
                        val hovered = DockDragLogic.slotAt(currentX, size.width.toFloat(), count)
                        if (hovered != lastHovered) {
                            lastHovered = hovered
                            hoveredSlot = hovered
                            triggerDockTick()
                        }
                    }
                },
        ) {
            val density = LocalDensity.current
            val slotCount = destinations.size
            val trackWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val trackHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val slotWidthPx = trackWidthPx / slotCount
            val insetPx = with(density) { 5.dp.toPx() }
            val pillHeight = 54.dp
            val pillHeightPx = with(density) { pillHeight.toPx() }
            val pillWidthPx = (slotWidthPx - insetPx * 2f).coerceAtLeast(with(density) { 48.dp.toPx() })
            val pillWidthDp = with(density) { pillWidthPx.toDp() }
            val pillTopPx = ((trackHeightPx - pillHeightPx) / 2f).coerceAtLeast(0f)

            fun currentPillLeftPx(): Float {
                val centerX = (indicatorSlot.value + 0.5f) * slotWidthPx
                val maxLeft = (trackWidthPx - pillWidthPx - insetPx).coerceAtLeast(insetPx)
                return (centerX - pillWidthPx / 2f).coerceIn(insetPx, maxLeft)
            }

            // 选中滑块胶囊：置于图标底层，实时折射下方滚动内容，拖拽时液滴微胀与弹性拉伸
            DockSelectionIndicator(
                style = style,
                backdrop = backdrop,
                pillWidthDp = pillWidthDp,
                pillHeightDp = pillHeight,
                pillLeftProvider = ::currentPillLeftPx,
                pillTopPx = pillTopPx,
                trackWindowPosProvider = { trackWindowPos.value },
                dragProgressProvider = { dragProgress.value },
                stretchProvider = { stretchAnim.value },
            )

            // 视觉高亮在拖动期间跟随 hoveredSlot，松手后回到真实选中 Tab
            val visualSelectedIndex = hoveredSlot ?: selectedIndex

            Row(Modifier.fillMaxSize()) {
                destinations.forEachIndexed { index, destination ->
                    val isVisuallySelected = index == visualSelectedIndex
                    DockTabItem(
                        destination = destination,
                        selected = isVisuallySelected,
                        showUpdateDot = destination == Destination.MINE && hasUpdate,
                        onClick = {
                            if (index != selectedIndex) {
                                triggerDockTick()
                            }
                            onSelectTab(destination.route)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun DockShell(
    style: DockSurfaceStyle,
    backdrop: LiquidBackdropState?,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val capsule = GlassTheme.shapes.capsule
    val isDark = GlassTheme.isDark
    val colors = GlassTheme.colors
    val colorScheme = MaterialTheme.colorScheme

    when (style) {
        DockSurfaceStyle.LiquidGlass -> {
            val liquidStyle = remember(isDark, colors, colorScheme.surface) {
                LiquidGlassStyle(
                    blurRadius = 10.dp,
                    refractionHeight = 14.dp,
                    refractionAmount = 20.dp,
                    dispersion = 0.14f,
                    saturation = if (isDark) 1.32f else 1.42f,
                    tint = if (isDark) {
                        colorScheme.surfaceContainerHigh.copy(alpha = 0.44f)
                    } else {
                        colorScheme.surface.copy(alpha = 0.40f)
                    },
                    staticTint = if (isDark) {
                        colorScheme.surfaceContainerHigh.copy(alpha = 0.84f)
                    } else {
                        colorScheme.surface.copy(alpha = 0.80f)
                    },
                    rimLight = colors.rimLight,
                    rimShadow = colors.rimShadow,
                    innerShadowAlpha = if (isDark) 0.18f else 0.12f,
                    fallbackBackdropColor = colorScheme.surface,
                )
            }
            LiquidGlassSurface(
                backdrop = backdrop,
                modifier = modifier,
                shape = capsule,
                style = liquidStyle,
                contentColor = colors.textPrimary,
                content = content,
            )
        }

        DockSurfaceStyle.Flat -> {
            Box(
                modifier = modifier
                    .shadow(elevation = 6.dp, shape = capsule, clip = false)
                    .clip(capsule)
                    .background(colorScheme.surfaceContainerHigh)
                    .border(1.dp, colorScheme.outlineVariant.copy(alpha = 0.6f), capsule),
                content = content,
            )
        }

        DockSurfaceStyle.Minimal -> {
            Box(
                modifier = modifier
                    .clip(capsule)
                    .background(colorScheme.surface.copy(alpha = if (isDark) 0.82f else 0.86f))
                    .border(1.dp, colorScheme.outlineVariant.copy(alpha = 0.45f), capsule),
                content = content,
            )
        }
    }
}

@Composable
private fun DockSelectionIndicator(
    style: DockSurfaceStyle,
    backdrop: LiquidBackdropState?,
    pillWidthDp: androidx.compose.ui.unit.Dp,
    pillHeightDp: androidx.compose.ui.unit.Dp,
    pillLeftProvider: () -> Float,
    pillTopPx: Float,
    trackWindowPosProvider: () -> Offset,
    dragProgressProvider: () -> Float,
    stretchProvider: () -> Float,
) {
    val capsule = GlassTheme.shapes.capsule
    val isDark = GlassTheme.isDark
    val colors = GlassTheme.colors
    val colorScheme = MaterialTheme.colorScheme

    val transformModifier = Modifier
        .graphicsLayer {
            translationX = pillLeftProvider()
            translationY = pillTopPx
            val drag = dragProgressProvider()
            val stretch = stretchProvider()
            // 拖拽时液滴轻微放大并在滑动方向产生体积守恒的弹性微拉
            scaleX = 1f + 0.08f * drag + 0.06f * stretch
            scaleY = 1f + 0.06f * drag - 0.03f * stretch
        }
        .size(width = pillWidthDp, height = pillHeightDp)

    when (style) {
        DockSurfaceStyle.LiquidGlass -> {
            val pillStyle = remember(isDark, colors, colorScheme.surface, colorScheme.primary) {
                LiquidGlassStyle(
                    // 滑块液滴比外框更通透，折射感更强（静止微柔焦，拖动时自动进一步清澈放大）
                    blurRadius = 3.dp,
                    refractionHeight = 11.dp,
                    refractionAmount = 16.dp,
                    dispersion = 0.20f,
                    saturation = if (isDark) 1.40f else 1.48f,
                    tint = if (isDark) {
                        colors.selection.copy(alpha = 0.16f)
                    } else {
                        colors.selection.copy(alpha = 0.34f)
                    },
                    staticTint = if (isDark) {
                        colors.selection.copy(alpha = 0.22f)
                    } else {
                        colors.selection.copy(alpha = 0.72f)
                    },
                    rimLight = colors.rimLight,
                    rimShadow = colors.selectionStroke,
                    innerShadowAlpha = if (isDark) 0.22f else 0.14f,
                    fallbackBackdropColor = colorScheme.surface,
                )
            }
            Box(
                modifier = transformModifier.liquidGlassBackdrop(
                    backdrop = backdrop,
                    shape = capsule,
                    style = pillStyle,
                    windowPositionProvider = {
                        val origin = trackWindowPosProvider()
                        if (origin.isSpecified) {
                            Offset(origin.x + pillLeftProvider(), origin.y + pillTopPx)
                        } else {
                            Offset.Unspecified
                        }
                    },
                    refractionBoost = dragProgressProvider,
                ),
            )
        }

        DockSurfaceStyle.Flat -> {
            Box(
                modifier = transformModifier
                    .clip(capsule)
                    .background(colorScheme.primary.copy(alpha = if (isDark) 0.20f else 0.12f)),
            )
        }

        DockSurfaceStyle.Minimal -> {
            Box(
                modifier = transformModifier
                    .clip(capsule)
                    .background(colorScheme.primary.copy(alpha = if (isDark) 0.14f else 0.09f))
                    .border(1.dp, colorScheme.primary.copy(alpha = 0.28f), capsule),
            )
        }
    }
}

@Composable
private fun DockTabItem(
    destination: Destination,
    selected: Boolean,
    showUpdateDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlassTheme.colors
    val tint by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.textSecondary,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "dockIconTint",
    )
    val iconScale = animateFloatAsState(
        targetValue = if (selected) 1.04f else 1.0f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
        label = "dockIconScale",
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = destination.icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            val s = iconScale.value
                            scaleX = s
                            scaleY = s
                        },
                )
                if (showUpdateDot) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 3.dp, y = (-2).dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.danger),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = destination.label,
                color = tint,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
