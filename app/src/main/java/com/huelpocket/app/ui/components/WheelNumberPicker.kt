package com.huelpocket.app.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.huelpocket.glassui.GlassTheme
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * 统一的「仿苹果闹钟滚轮」数值选择组件。
 *
 * 三件套：
 *  - [WheelValueTile]：替代数字输入框的清爽数值卡片，只负责展示 + 点开面板；
 *  - [AppleWheelColumn]：核心滚轮列（磁性吸附 / 3D 景深 / 刻度震动 / 点选微调）；
 *  - [SingleWheelPickerSheet] / [RangeWheelPickerSheet]：底部面板（单列 / 双列联动）。
 *
 * 纯逻辑（取值、就近下标、区间夹紧、3D 参数）全部抽成顶层函数，单测见
 * `app/src/test/.../WheelNumberPickerTest.kt`。颜色一律取自 MaterialTheme，
 * 明暗档位来自 [GlassTheme.isDark]，不出现任何写死色值。
 */

// ── 纯逻辑（可单测，不依赖 Compose） ─────────────────────────────────────

/** 一行滚轮项的 3D 视觉参数。 */
data class WheelItemVisuals(
    val scale: Float,
    val alpha: Float,
    val rotationXDeg: Float,
)

/**
 * 生成滚轮可选值：升序、非空。
 *
 * step < 1 按 1 处理（0 或负步长会让 `.. step` 直接抛异常）；
 * max < min 时返回 `listOf(min)` —— 滚轮至少得有一项，不能渲染空列。
 */
fun buildWheelValues(min: Int, max: Int, step: Int = 1): List<Int> {
    val safeStep = if (step < 1) 1 else step
    if (max < min) return listOf(min)
    // 用 Long 累加：safeStep 极大时 Int 会溢出成负数，循环永远退不出去
    val out = ArrayList<Int>()
    var v = min.toLong()
    while (v <= max.toLong()) {
        out.add(v.toInt())
        v += safeStep
    }
    return out
}

/**
 * 目标值在滚轮列表里的下标：精确命中优先，否则取差值最小的那个。
 *
 * 空列表返回 0（调用方拿 0 去做 `coerceIn(indices)` 也不会炸）。
 */
fun nearestWheelIndex(values: List<Int>, target: Int): Int {
    if (values.isEmpty()) return 0
    val exact = values.indexOf(target)
    if (exact >= 0) return exact
    var best = 0
    var bestDiff = Long.MAX_VALUE
    values.forEachIndexed { index, value ->
        val diff = abs(value.toLong() - target.toLong())
        if (diff < bestDiff) {
            bestDiff = diff
            best = index
        }
    }
    return best
}

/**
 * 双列联动的区间夹紧。
 *
 * 先把 bounds 整理成 `safeMin..safeMax`（调用方传反了也不会崩），再把两个值各自夹进去；
 * 若出现 `min > max`，[changedMin] 决定牺牲哪一端：动的是左列就抬高右列，动的是右列就拉低左列。
 * 返回值恒满足 `boundsMin <= min <= max <= boundsMax`。
 */
fun clampRangePair(
    minVal: Int,
    maxVal: Int,
    changedMin: Boolean,
    boundsMin: Int,
    boundsMax: Int,
): Pair<Int, Int> {
    val safeMin = minOf(boundsMin, boundsMax)
    val safeMax = maxOf(boundsMin, boundsMax)
    var lo = minVal.coerceIn(safeMin, safeMax)
    var hi = maxVal.coerceIn(safeMin, safeMax)
    if (lo > hi) {
        if (changedMin) hi = lo else lo = hi
    }
    return lo to hi
}

/**
 * 仿 iOS 滚轮的 3D 参数，单位是「行高」。
 *
 * 锚点：中心 1f/1f/0°，±1 行 0.86f/0.48f/22°，±2 行 0.72f/0.22f/44°，
 * 再往外按斜率继续压扁压暗，alpha 下限 0.08f（不透明到 0 会让滚动时"闪烁消失"）。
 * 方向：顶部（distance < 0）向上倾斜 → rotationX > 0；底部向下倾斜 → rotationX < 0。
 */
fun wheelItemVisuals(distanceFromCenter: Float): WheelItemVisuals {
    val distance = if (distanceFromCenter.isNaN()) 0f else distanceFromCenter
    val d = abs(distance)
    val scale = when {
        d <= 1f -> 1f - 0.14f * d
        d <= 2f -> 0.86f - 0.14f * (d - 1f)
        else -> (0.72f - 0.14f * (d - 2f)).coerceAtLeast(0.58f)
    }
    val alpha = when {
        d <= 1f -> 1f - 0.52f * d
        d <= 2f -> 0.48f - 0.26f * (d - 1f)
        d <= 2.2f -> 0.22f - 0.14f * ((d - 2f) / 0.2f)
        else -> 0.08f
    }
    val tilt = when {
        d <= 1f -> 22f * d
        d <= 2f -> 22f + 22f * (d - 1f)
        else -> (44f + 6f * (d - 2f)).coerceAtMost(50f)
    }
    // 中心为 0，上方(distance<0)正向倾斜，下方(distance>0)反向倾斜
    val rotationXDeg = if (distance < 0f) tilt else -tilt
    return WheelItemVisuals(scale = scale, alpha = alpha, rotationXDeg = rotationXDeg)
}

// ── 尺寸 token ──────────────────────────────────────────────────────────

/** 单行高：与 Material 列表项的行高一致，5 行正好 220dp。 */
private val WheelItemHeight = 44.dp

/** 滚轮可见行数（奇数才能有正中间一行）。 */
private const val WheelVisibleRows = 5

/** 单列滚轮的宽度：够放 3 位数 + 单位，又不会把两侧微调按钮挤出去。 */
private val WheelColumnWidth = 96.dp

/** 双列面板里 separator / 单位列的固定宽度，保证列标题与滚轮对齐。 */
private val WheelSeparatorWidth = 28.dp
private val WheelUnitWidth = 40.dp

// ── 数值卡片（替代输入框） ───────────────────────────────────────────────

/**
 * 清爽数值卡片：点一下弹滚轮面板。
 *
 * 结构与排版对齐设置页里的卡片语言：顶行「标签 + 展开提示」，主行「大号数值 + 单位」，
 * 最右可挂一句补充说明（如「最短 – 最长」）。数值用 tabular figures，位数变化时不抖动。
 */
@Composable
fun WheelValueTile(
    label: String,
    valueText: String,
    unitText: String = "",
    supportingText: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val dark = GlassTheme.isDark
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(scheme.surfaceContainerHighest.copy(alpha = if (dark) 0.42f else 0.48f))
            .border(
                width = 1.dp,
                color = scheme.outlineVariant.copy(alpha = if (dark) 0.42f else 0.50f),
                shape = shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Rounded.UnfoldMore,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.42f),
                    maxLines = 1,
                )
                if (unitText.isNotEmpty()) {
                    Text(
                        text = unitText,
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 4.dp, bottom = 3.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                supportingText?.let { hint ->
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
            }
        }
    }
}

// ── 核心滚轮列 ───────────────────────────────────────────────────────────

/**
 * 仿苹果闹钟滚轮列。
 *
 * 关键实现点（每一条都是踩过坑的）：
 *  - 磁性吸附：`rememberSnapFlingBehavior(snapPosition = SnapPosition.Center)`，
 *    contentPadding 上下各留两行，于是「静止时正中间那行」就是选中行；
 *  - 零每帧重组：`distanceFromCenter` 在 `graphicsLayer {}` 里读 `layoutInfo` 现算，
 *    滚动时只有图层参数变，行内容不重组；
 *  - 触感：中心项变化时打一次 `CLOCK_TICK`（跳过首次组合，开面板不震）；
 *  - 外部值同步（预设胶囊 / 双列联动）：程序化滚动途中的中间下标不回调、不震动，
 *    抵达目标才轻震一次；跨度 > 12 项先 `scrollToItem` 到目标附近再 `animateScrollToItem`，
 *    避免长距离动画拖沓；
 *  - 点任意可见项平滑滚到它，等于「拨一下 + 点几下微调」两种手感并存；
 *  - 外层 `nestedScroll` 把剩余纵向滑动全部吃掉，否则在 ModalBottomSheet 里拨轮子
 *    会把整张面板拖下去。
 */
@Composable
fun AppleWheelColumn(
    values: List<Int>,
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    itemHeight: Dp = WheelItemHeight,
    visibleRows: Int = WheelVisibleRows,
    enabled: Boolean = true,
) {
    if (values.isEmpty()) return

    val view = LocalView.current
    val density = LocalDensity.current
    val scheme = MaterialTheme.colorScheme
    val selectedColor = scheme.onSurface
    val normalColor = scheme.onSurfaceVariant
    val scope = rememberCoroutineScope()

    val listState: LazyListState = rememberLazyListState(
        initialFirstVisibleItemIndex = nearestWheelIndex(values, value),
    )
    val flingBehavior = rememberSnapFlingBehavior(
        lazyListState = listState,
        snapPosition = SnapPosition.Center,
    )

    // 中心下标：取「项中心」离「视口中心」最近的可见项。
    // 视口中心用 viewportStartOffset / viewportEndOffset 算，能自然吸收 contentPadding。
    val centeredIndex by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
            info.visibleItemsInfo
                .minByOrNull { item -> abs(item.offset + item.size / 2f - center) }
                ?.index ?: -1
        }
    }

    // 上一次真正"对外生效"的下标：首次组合就等于初始下标，避免开面板时误震一下
    var lastIndex by remember { mutableIntStateOf(nearestWheelIndex(values, value)) }
    // 非 null = 正在被外部值驱动滚动，途中的中心项变化不算用户选择
    var programmaticTarget by remember { mutableStateOf<Int?>(null) }

    /** 现算中心下标（effect 里用；derivedState 在协程中读是快照值，另算一份更直观） */
    fun centeredIndexNow(): Int {
        val info = listState.layoutInfo
        if (info.visibleItemsInfo.isEmpty()) return -1
        val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
        return info.visibleItemsInfo
            .minByOrNull { item -> abs(item.offset + item.size / 2f - center) }
            ?.index ?: -1
    }

    // 外部值变了（预设胶囊 / 另一列联动把这一列推走）→ 程序化滚动过去
    LaunchedEffect(value, values) {
        val target = nearestWheelIndex(values, value)
        val current = centeredIndexNow()
        if (current < 0) {
            // 还没排版：initialFirstVisibleItemIndex 已经把它放到位了
            lastIndex = target
            return@LaunchedEffect
        }
        if (current == target) {
            lastIndex = target
            return@LaunchedEffect
        }
        programmaticTarget = target
        try {
            if (abs(target - current) > 12) {
                val sign = if (target > current) 1 else -1
                listState.scrollToItem((target - sign * 8).coerceIn(values.indices))
            }
            listState.animateScrollToItem(target)
        } finally {
            // 用户中途抓住滚轮会取消动画，这里必须复位，否则这一列从此不再回调
            if (programmaticTarget == target) programmaticTarget = null
        }
    }

    // 中心项变化：用户拨动 / 点选 / 程序化抵达
    LaunchedEffect(centeredIndex) {
        val index = centeredIndex
        if (index !in values.indices) return@LaunchedEffect
        val pending = programmaticTarget
        val arrived = pending != null && index == pending
        if (pending != null && !arrived) {
            // 程序化滚动途中：不回调、不刷屏震动
            return@LaunchedEffect
        }
        if (arrived) {
            programmaticTarget = null
            lastIndex = index
            return@LaunchedEffect
        }
        if (index == lastIndex) return@LaunchedEffect
        lastIndex = index
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onValueChange(values[index])
    }

    // 面板防误拖：滚轮吃掉多余的纵向滑动，不往 ModalBottomSheet 的拖拽手柄传
    val sheetDragGuard = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset = Offset(0f, available.y)
        }
    }

    LazyColumn(
        state = listState,
        flingBehavior = flingBehavior,
        userScrollEnabled = enabled,
        contentPadding = PaddingValues(vertical = itemHeight * (visibleRows / 2)),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .height(itemHeight * visibleRows)
            .nestedScroll(sheetDragGuard),
    ) {
        items(count = values.size, key = { index -> values[index] }) { index ->
            val number = values[index]
            val itemInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(itemHeight)
                    .clickable(
                        interactionSource = itemInteraction,
                        indication = null,
                        enabled = enabled,
                    ) {
                        if (index != centeredIndex) {
                            scope.launch { listState.animateScrollToItem(index) }
                        }
                    }
                    .graphicsLayer {
                        val info = listState.layoutInfo
                        val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
                        val item = info.visibleItemsInfo.firstOrNull { it.index == index }
                        val distance = if (item == null) {
                            // 屏外的行按最远处处理，进场第一帧不会突然"跳"成实体
                            if (index < (info.visibleItemsInfo.firstOrNull()?.index ?: index)) -2.5f else 2.5f
                        } else {
                            (item.offset + item.size / 2f - center) / item.size.toFloat()
                        }
                        val visuals = wheelItemVisuals(distance)
                        scaleX = visuals.scale
                        scaleY = visuals.scale
                        alpha = visuals.alpha
                        rotationX = visuals.rotationXDeg
                        cameraDistance = 12f * density.density
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = number.toString(),
                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = if (index == centeredIndex) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (index == centeredIndex) selectedColor else normalColor,
                    maxLines = 1,
                )
            }
        }
    }
}

// ── 面板公共件 ───────────────────────────────────────────────────────────

/** 中央那条贯穿的圆角选中底条（单列铺满、双列连成一条）。 */
@Composable
private fun WheelSelectionBar(modifier: Modifier = Modifier) {
    val dark = GlassTheme.isDark
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .height(WheelItemHeight)
            .clip(shape)
            .background(scheme.primary.copy(alpha = if (dark) 0.16f else 0.10f))
            .border(
                width = 0.75.dp,
                color = scheme.primary.copy(alpha = if (dark) 0.24f else 0.14f),
                shape = shape,
            ),
    )
}

/** 圆形柔底微调按钮（− / +）。 */
@Composable
private fun WheelStepButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val dark = GlassTheme.isDark
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(scheme.surfaceContainerHighest.copy(alpha = if (dark) 0.46f else 0.52f))
            .border(
                width = 1.dp,
                color = scheme.outlineVariant.copy(alpha = if (dark) 0.40f else 0.46f),
                shape = CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.30f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 双列滚轮下方那组 `[ − | + ]` 胶囊。 */
@Composable
private fun WheelStepPill(
    minusEnabled: Boolean,
    plusEnabled: Boolean,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = GlassTheme.isDark
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(scheme.surfaceContainerHighest.copy(alpha = if (dark) 0.46f else 0.52f))
            .border(
                width = 1.dp,
                color = scheme.outlineVariant.copy(alpha = if (dark) 0.40f else 0.46f),
                shape = RoundedCornerShape(50),
            )
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillIcon(Icons.Rounded.Remove, "减一", minusEnabled, onMinus)
        Box(
            Modifier
                .width(1.dp)
                .height(14.dp)
                .background(scheme.outlineVariant.copy(alpha = 0.45f)),
        )
        PillIcon(Icons.Rounded.Add, "加一", plusEnabled, onPlus)
    }
}

@Composable
private fun PillIcon(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.30f),
            modifier = Modifier.size(15.dp),
        )
    }
}

/** 面板顶栏：左「取消」/ 中标题 + 可选副标题 / 右确认。 */
@Composable
private fun WheelSheetHeader(
    title: String,
    subtitle: String?,
    confirmText: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onCancel) {
            Text("取消", style = MaterialTheme.typography.labelLarge)
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        TextButton(onClick = onConfirm) {
            Text(
                text = confirmText,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.primary,
            )
        }
    }
}

/** 横向可滚动的常用预设胶囊。 */
@Composable
private fun WheelPresetRow(
    labels: List<String>,
    selectedIndex: Int,
    enabledFlags: List<Boolean>,
    onPick: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            FilterChip(
                selected = index == selectedIndex,
                onClick = { onPick(index) },
                enabled = enabledFlags.getOrElse(index) { true },
                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
            )
        }
    }
}

// ── 单列面板 ─────────────────────────────────────────────────────────────

/**
 * 单列仿苹果滚轮底部面板：数值卡片点开后就是它。
 *
 * @param initialValue 打开时的值（会先夹进 [min]..[max]）
 * @param unit 显示在滚轮右侧的单位，如「分钟」「秒」「个」
 * @param presets 常用预设胶囊，空列表则不显示这一行
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SingleWheelPickerSheet(
    title: String,
    initialValue: Int,
    min: Int,
    max: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
    unit: String = "",
    subtitle: String? = null,
    presets: List<Int> = emptyList(),
    confirmText: String = "完成",
) {
    val scheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val view = LocalView.current
    val safeMin = minOf(min, max)
    val safeMax = maxOf(min, max)
    val values = remember(safeMin, safeMax) { buildWheelValues(safeMin, safeMax) }
    var draft by remember(initialValue, safeMin, safeMax) {
        mutableIntStateOf(initialValue.coerceIn(safeMin, safeMax))
    }
    val presetsInRange = remember(presets, safeMin, safeMax) {
        presets.filter { it in safeMin..safeMax }
    }

    fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = scheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            WheelSheetHeader(
                title = title,
                subtitle = subtitle,
                confirmText = confirmText,
                onCancel = onDismiss,
                onConfirm = { onConfirm(draft) },
            )

            if (presetsInRange.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                WheelPresetRow(
                    labels = presetsInRange.map { if (unit.isEmpty()) "$it" else "$it $unit" },
                    selectedIndex = presetsInRange.indexOf(draft),
                    enabledFlags = presetsInRange.map { true },
                    onPick = { index ->
                        val picked = presetsInRange[index]
                        if (picked != draft) {
                            draft = picked
                            tick()
                        }
                    },
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WheelStepButton(
                    icon = Icons.Rounded.Remove,
                    contentDescription = "减一",
                    enabled = draft > safeMin,
                ) {
                    if (draft > safeMin) {
                        draft -= 1
                        tick()
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(WheelItemHeight * WheelVisibleRows),
                    contentAlignment = Alignment.Center,
                ) {
                    WheelSelectionBar(Modifier.fillMaxWidth().padding(horizontal = 4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (unit.isNotEmpty()) {
                            // 左右配平，让滚轮数字视觉上严格居中在 −/+ 之间
                            Spacer(Modifier.width(24.dp))
                        }
                        AppleWheelColumn(
                            values = values,
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier.width(WheelColumnWidth),
                        )
                        if (unit.isNotEmpty()) {
                            Text(
                                text = unit,
                                style = MaterialTheme.typography.labelMedium,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }
                WheelStepButton(
                    icon = Icons.Rounded.Add,
                    contentDescription = "加一",
                    enabled = draft < safeMax,
                ) {
                    if (draft < safeMax) {
                        draft += 1
                        tick()
                    }
                }
            }
        }
    }
}

// ── 双列联动面板 ─────────────────────────────────────────────────────────

/**
 * 双列联动仿苹果滚轮底部面板（如「最短 – 最长」「起始周 – 结束周」）。
 *
 * 两列共用一条贯穿的选中底条（像苹果闹钟的 `时 : 分`），改动任一列都用
 * [clampRangePair] 把另一列一起夹紧，永远保证 `minBound <= lo <= hi <= maxBound`。
 *
 * @param subtitle 动态副标题，随当前草稿值变化（如「第 3 周至第 9 周」）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RangeWheelPickerSheet(
    title: String,
    leftLabel: String,
    rightLabel: String,
    initialMin: Int,
    initialMax: Int,
    minBound: Int,
    maxBound: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
    leftMaxBound: Int = maxBound,
    unit: String = "",
    separator: String = "至",
    presets: List<Pair<Int, Int>> = emptyList(),
    presetLabel: (Int, Int) -> String = { lo, hi -> "$lo – $hi" },
    confirmText: String = "完成",
    subtitle: ((Int, Int) -> String)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val view = LocalView.current
    val safeMin = minOf(minBound, maxBound)
    val safeMax = maxOf(minBound, maxBound)
    val safeLeftMax = leftMaxBound.coerceIn(safeMin, safeMax)
    val leftValues = remember(safeMin, safeLeftMax) { buildWheelValues(safeMin, safeLeftMax) }
    val rightValues = remember(safeMin, safeMax) { buildWheelValues(safeMin, safeMax) }
    val startPair = remember(initialMin, initialMax, safeMin, safeLeftMax, safeMax) {
        val (lo, hi) = clampRangePair(initialMin, initialMax, changedMin = true, boundsMin = safeMin, boundsMax = safeMax)
        val clampedLo = lo.coerceIn(safeMin, safeLeftMax)
        clampedLo to hi.coerceIn(clampedLo, safeMax)
    }
    var draftMin by remember(startPair, safeMin, safeLeftMax, safeMax) { mutableIntStateOf(startPair.first) }
    var draftMax by remember(startPair, safeMin, safeLeftMax, safeMax) { mutableIntStateOf(startPair.second) }
    val presetsInRange = remember(presets, safeMin, safeLeftMax, safeMax) {
        presets.filter { (lo, hi) -> lo in safeMin..safeLeftMax && hi in lo..safeMax }
    }

    fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun applyLeft(next: Int) {
        val boundedLeft = next.coerceIn(safeMin, safeLeftMax)
        val (lo, hi) = clampRangePair(boundedLeft, draftMax, changedMin = true, boundsMin = safeMin, boundsMax = safeMax)
        draftMin = lo.coerceIn(safeMin, safeLeftMax)
        if (hi != draftMax) draftMax = hi
    }

    fun applyRight(next: Int) {
        val (lo, hi) = clampRangePair(draftMin, next, changedMin = false, boundsMin = safeMin, boundsMax = safeMax)
        val clampedLo = lo.coerceIn(safeMin, safeLeftMax)
        if (clampedLo != draftMin) draftMin = clampedLo
        draftMax = hi.coerceIn(clampedLo, safeMax)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = scheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            WheelSheetHeader(
                title = title,
                subtitle = subtitle?.invoke(draftMin, draftMax),
                confirmText = confirmText,
                onCancel = onDismiss,
                onConfirm = { onConfirm(draftMin, draftMax) },
            )

            if (presetsInRange.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                WheelPresetRow(
                    labels = presetsInRange.map { (lo, hi) -> presetLabel(lo, hi) },
                    selectedIndex = presetsInRange.indexOfFirst { it.first == draftMin && it.second == draftMax },
                    enabledFlags = presetsInRange.map { true },
                    onPick = { index ->
                        val (lo, hi) = presetsInRange[index]
                        if (lo != draftMin || hi != draftMax) {
                            draftMin = lo
                            draftMax = hi
                            tick()
                        }
                    },
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = leftLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(WheelSeparatorWidth))
                Text(
                    text = rightLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (unit.isNotEmpty()) Spacer(Modifier.width(WheelUnitWidth))
            }

            Spacer(Modifier.height(2.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(WheelItemHeight * WheelVisibleRows),
                contentAlignment = Alignment.Center,
            ) {
                RimSelectionBar()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        AppleWheelColumn(
                            values = leftValues,
                            value = draftMin,
                            onValueChange = { applyLeft(it) },
                        )
                    }
                    Text(
                        text = separator,
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.width(WheelSeparatorWidth),
                    )
                    Box(Modifier.weight(1f)) {
                        AppleWheelColumn(
                            values = rightValues,
                            value = draftMax,
                            onValueChange = { applyRight(it) },
                        )
                    }
                    if (unit.isNotEmpty()) {
                        Text(
                            text = unit,
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.width(WheelUnitWidth),
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    WheelStepPill(
                        minusEnabled = draftMin > safeMin,
                        plusEnabled = draftMin < safeLeftMax,
                        onMinus = {
                            if (draftMin > safeMin) {
                                applyLeft(draftMin - 1)
                                tick()
                            }
                        },
                        onPlus = {
                            if (draftMin < safeLeftMax) {
                                applyLeft(draftMin + 1)
                                tick()
                            }
                        },
                    )
                }
                Spacer(Modifier.width(WheelSeparatorWidth))
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    WheelStepPill(
                        minusEnabled = draftMax > safeMin,
                        plusEnabled = draftMax < safeMax,
                        onMinus = {
                            if (draftMax > safeMin) {
                                applyRight(draftMax - 1)
                                tick()
                            }
                        },
                        onPlus = {
                            if (draftMax < safeMax) {
                                applyRight(draftMax + 1)
                                tick()
                            }
                        },
                    )
                }
                if (unit.isNotEmpty()) Spacer(Modifier.width(WheelUnitWidth))
            }
        }
    }
}

/** 双列面板的选中底条：一条贯穿整个宽度的圆角条。 */
@Composable
private fun RimSelectionBar() {
    WheelSelectionBar(Modifier.fillMaxWidth())
}
