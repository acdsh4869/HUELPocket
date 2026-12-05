package com.huelpocket.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.ColorPalette
import com.huelpocket.app.data.prefs.DarkMode
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.rememberIsResumed
import com.huelpocket.app.ui.theme.rememberAppColorScheme
import com.huelpocket.app.ui.widget.Widgets
import com.huelpocket.glassui.GlassSegmentedControl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private fun ColorPalette.label(): String = when (this) {
    ColorPalette.NEUTRAL -> "中性灰"
    ColorPalette.DYNAMIC -> "跟随壁纸"
    ColorPalette.NORD_BLUE -> "北欧霜蓝"
    ColorPalette.LINEAR_INDIGO -> "暗夜靛紫"
    ColorPalette.CLAUDE_CLAY -> "陶土橙"
    ColorPalette.BURGUNDY_RED -> "勃艮第酒红"
    ColorPalette.LAMBORGHINI_GOLD -> "流光黑金"
    ColorPalette.MOCHA_BROWN -> "拿铁棕"
    ColorPalette.PURPLE -> "紫罗兰"
    ColorPalette.GREEN -> "松柏绿"
    ColorPalette.TEAL -> "海盐青"
    ColorPalette.ROSE_PINE -> "烟灰粉"
}

private fun DarkMode.segmentLabel(): String = when (this) {
    DarkMode.SYSTEM -> "跟随系统"
    DarkMode.LIGHT -> "浅色"
    DarkMode.DARK -> "深色"
}

class AppearanceViewModel : ViewModel() {

    private val store = AppGraph.uiPrefsStore

    private val _state = MutableStateFlow(UiPrefs())
    val state: StateFlow<UiPrefs> = _state.asStateFlow()

    init {
        viewModelScope.launch { store.flow.collect { _state.value = it } }
    }

    fun setColorPalette(palette: ColorPalette) {
        viewModelScope.launch {
            store.setColorPalette(palette)
            refreshWidgets()
        }
    }

    fun setDarkMode(mode: DarkMode) {
        viewModelScope.launch {
            store.setDarkMode(mode)
            refreshWidgets()
        }
    }

    private suspend fun refreshWidgets() {
        AppGraph.appContextOrNull()?.let { ctx ->
            runCatching { Widgets.refreshAll(ctx) }
        }
    }
}

/**
 * 「外观与主题」页：顶部紧凑深浅色切换 + 默认折叠的调色盘选择面板。
 *
 * 点选后立刻全局生效，并同步刷新桌面小组件。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(
    onBack: () -> Unit,
    vm: AppearanceViewModel = viewModel(),
) {
    val prefs by vm.state.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current

    // 退场淡出期间本页仍在组合树里，必须仅在 RESUMED 状态响应点击，防止返回时穿透误改主题。
    val isResumed = rememberIsResumed()

    // 与 Theme.kt 保持同一套生效明暗判断，修复「跟随系统 + 深色模式」下预览错显浅色的问题。
    val systemDark = isSystemInDarkTheme()
    val effectiveDark = when (prefs.darkMode) {
        DarkMode.SYSTEM -> systemDark
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }

    val darkModeOptions = remember { DarkMode.entries.map { it.segmentLabel() } }
    val darkModeIndex = DarkMode.entries.indexOf(prefs.darkMode).coerceAtLeast(0)

    // 默认折叠，且用 rememberSaveable 保持展开态，切深浅色或连点对比配色时不会意外合上。
    var paletteExpanded by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("外观与主题") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ── 1. 深浅色模式（顶部紧凑分段控制） ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "深浅色",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GlassSegmentedControl(
                    options = darkModeOptions,
                    selectedIndex = darkModeIndex,
                    onSelectedChange = { index ->
                        if (!isResumed) return@GlassSegmentedControl
                        val mode = DarkMode.entries.getOrNull(index) ?: return@GlassSegmentedControl
                        if (mode != prefs.darkMode) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            vm.setDarkMode(mode)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // ── 2. 调色盘（默认折叠，展开为 4×2 三色拼圆网格） ──
            CollapsiblePaletteCard(
                selectedPalette = prefs.colorPalette,
                effectiveDark = effectiveDark,
                expanded = paletteExpanded,
                enabled = isResumed,
                onToggleExpand = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    paletteExpanded = !paletteExpanded
                },
                onSelectPalette = { palette ->
                    if (prefs.colorPalette != palette) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        vm.setColorPalette(palette)
                    }
                },
            )
        }
    }
}

/**
 * 默认折叠的调色盘设置卡片：
 * - 折叠态标题行：左「调色盘」，右「当前 3 色拼圆 + 名称 + 旋转箭头」，整行可点；
 * - 展开态：平滑展开 4×2 调色盘网格，连点切换配色时不自动收起，方便横向对比效果。
 */
@Composable
private fun CollapsiblePaletteCard(
    selectedPalette: ColorPalette,
    effectiveDark: Boolean,
    expanded: Boolean,
    enabled: Boolean,
    onToggleExpand: () -> Unit,
    onSelectPalette: (ColorPalette) -> Unit,
) {
    val selectedScheme = rememberAppColorScheme(palette = selectedPalette, dark = effectiveDark)
    val arrowRotation = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220),
        label = "paletteExpandArrow",
    )
    val outlineHairline = MaterialTheme.colorScheme.outlineVariant

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 折叠态 / 标题行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled, role = Role.Button, onClick = onToggleExpand)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "调色盘",
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    modifier = Modifier.weight(1f),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PaletteTriCircle(
                        scheme = selectedScheme,
                        outlineColor = outlineHairline,
                        size = 24.dp,
                    )
                    Text(
                        text = selectedPalette.label(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = if (expanded) "收起调色盘" else "展开调色盘",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = arrowRotation.value },
                    )
                }
            }

            // 展开态：平滑展开 4×2 调色盘网格
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = tween(220)) + fadeIn(animationSpec = tween(180)),
                exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(animationSpec = tween(140)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        color = outlineHairline.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        ColorPalette.entries.chunked(4).forEach { rowPalettes ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowPalettes.forEach { palette ->
                                    PaletteDotItem(
                                        palette = palette,
                                        effectiveDark = effectiveDark,
                                        selected = selectedPalette == palette,
                                        enabled = enabled,
                                        onClick = { onSelectPalette(palette) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(4 - rowPalettes.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 3 色拼圆：上半主色 / 左下辅色 / 右下表面底色 + 细描边。
 */
@Composable
private fun PaletteTriCircle(
    scheme: ColorScheme,
    outlineColor: Color,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val diameter = this.size.minDimension
        val arcSize = Size(diameter, diameter)
        val topLeft = Offset((this.size.width - diameter) / 2f, (this.size.height - diameter) / 2f)

        drawArc(
            color = scheme.primary,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = topLeft,
            size = arcSize,
        )
        drawArc(
            color = scheme.secondary,
            startAngle = 90f,
            sweepAngle = 90f,
            useCenter = true,
            topLeft = topLeft,
            size = arcSize,
        )
        drawArc(
            color = scheme.surface,
            startAngle = 0f,
            sweepAngle = 90f,
            useCenter = true,
            topLeft = topLeft,
            size = arcSize,
        )
        drawCircle(
            color = outlineColor.copy(alpha = 0.85f),
            radius = diameter / 2f - 0.5.dp.toPx(),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

/**
 * 单个调色盘色点：3 色拼圆 + 选中外环与轻缩放 + 简短中文名。
 */
@Composable
private fun PaletteDotItem(
    palette: ColorPalette,
    effectiveDark: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = rememberAppColorScheme(palette = palette, dark = effectiveDark)
    val ringColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(180),
        label = "paletteRing",
    )
    val dotScale = animateFloatAsState(
        targetValue = if (selected) 1.07f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "paletteDotScale",
    )
    val outlineHairline = MaterialTheme.colorScheme.outlineVariant
    val surfaceHalo = MaterialTheme.colorScheme.surface
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .graphicsLayer {
                    val s = dotScale.value
                    scaleX = s
                    scaleY = s
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .border(width = 2.dp, color = ringColor, shape = CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                PaletteTriCircle(
                    scheme = scheme,
                    outlineColor = outlineHairline,
                    size = 36.dp,
                )
            }

            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(17.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(1.5.dp, surfaceHalo, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "已选中",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }

            if (palette == ColorPalette.DYNAMIC) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.dp, outlineHairline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = "动态取色",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
        }

        Text(
            text = palette.label(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
