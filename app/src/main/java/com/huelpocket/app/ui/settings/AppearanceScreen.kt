package com.huelpocket.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.huelpocket.app.ui.components.InkDropIntensitySlider
import com.huelpocket.app.ui.components.LiquidInkSwitch
import com.huelpocket.app.ui.components.rememberIsResumed
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.theme.clampWallpaperIntensity
import com.huelpocket.app.ui.theme.rememberAppColorScheme
import com.huelpocket.app.ui.widget.Widgets
import com.huelpocket.glassui.GlassSegmentedControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private val DARK_MODE_ORDER = listOf(DarkMode.LIGHT, DarkMode.DARK, DarkMode.SYSTEM)

private fun DarkMode.segmentLabel(): String = when (this) {
    DarkMode.LIGHT -> "浅色"
    DarkMode.DARK -> "深色"
    DarkMode.SYSTEM -> "跟随系统"
}

class AppearanceViewModel : ViewModel() {

    private val store = AppGraph.uiPrefsStore

    private val _state = MutableStateFlow(UiPrefs())
    val state: StateFlow<UiPrefs> = _state.asStateFlow()

    /** 串行化外观写入与防抖小组件刷新：拖动转盘跨越色珠时不在每颗色珠上触发全量 DB + RemoteViews IPC。 */
    private var lastWriteJob: Job? = null
    private var widgetRefreshJob: Job? = null
    private var pendingWidgetRefresh: Boolean = false

    init {
        viewModelScope.launch { store.flow.collect { _state.value = it } }
    }

    fun setColorPalette(palette: ColorPalette, deferWidgetRefresh: Boolean = false) {
        pendingWidgetRefresh = true
        widgetRefreshJob?.cancel()
        val prev = lastWriteJob
        lastWriteJob = viewModelScope.launch {
            prev?.join()
            withContext(NonCancellable) {
                store.setColorPalette(palette)
            }
        }
        if (!deferWidgetRefresh) {
            scheduleWidgetRefresh(WIDGET_REFRESH_DEBOUNCE_MS)
        }
    }

    /** 转盘松手后立即排队一次小组件刷新（等待最近一次调色盘落盘完成后再刷）。 */
    fun flushWidgetRefresh() {
        if (!pendingWidgetRefresh) return
        scheduleWidgetRefresh(WIDGET_REFRESH_SETTLE_MS)
    }

    fun setDynamicWallpaper(enabled: Boolean) {
        pendingWidgetRefresh = true
        val prev = lastWriteJob
        lastWriteJob = viewModelScope.launch {
            prev?.join()
            withContext(NonCancellable) {
                store.setDynamicWallpaper(enabled)
            }
        }
        scheduleWidgetRefresh(WIDGET_REFRESH_DEBOUNCE_MS)
    }

    fun setDarkMode(mode: DarkMode) {
        pendingWidgetRefresh = true
        val prev = lastWriteJob
        lastWriteJob = viewModelScope.launch {
            prev?.join()
            withContext(NonCancellable) {
                store.setDarkMode(mode)
            }
        }
        scheduleWidgetRefresh(WIDGET_REFRESH_DEBOUNCE_MS)
    }

    fun setSerifHeadlines(enabled: Boolean) {
        viewModelScope.launch {
            store.setSerifHeadlines(enabled)
        }
    }

    /**
     * 柔雾氛围壁纸层开关。
     *
     * 不刷新桌面组件：壁纸层只活在 App 内，桌面组件有自己的底色。
     */
    fun setAmbientWallpaper(enabled: Boolean) {
        viewModelScope.launch {
            store.setAmbientWallpaper(enabled)
        }
    }

    /**
     * 氛围壁纸浓淡。
     *
     * 拖动时会被频繁调用 —— DataStore 能接住高频 edit，而 `AppNav` 直接读 `store.flow`，
     * 所以这里一写，**整页背景（包括外观页自己）实时跟着变**，不需要另做一套预览。
     * 落盘频率由调用方（[AppearanceScreen]）按 2% 粒度 + 松手再提交控制。
     */
    fun setAmbientWallpaperIntensity(intensity: Float) {
        viewModelScope.launch {
            store.setAmbientWallpaperIntensity(intensity)
        }
    }

    private fun scheduleWidgetRefresh(delayMs: Long) {
        widgetRefreshJob?.cancel()
        widgetRefreshJob = viewModelScope.launch {
            if (delayMs > 0L) delay(delayMs)
            lastWriteJob?.join()
            pendingWidgetRefresh = false
            refreshWidgets()
        }
    }

    override fun onCleared() {
        super.onCleared()
        if (pendingWidgetRefresh) {
            pendingWidgetRefresh = false
            val pendingWrite = lastWriteJob
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                pendingWrite?.join()
                refreshWidgets()
            }
        }
    }

    private suspend fun refreshWidgets() {
        AppGraph.appContextOrNull()?.let { ctx ->
            runCatching { Widgets.refreshAll(ctx) }
        }
    }

    private companion object {
        const val WIDGET_REFRESH_DEBOUNCE_MS = 350L
        const val WIDGET_REFRESH_SETTLE_MS = 120L
    }
}

/**
 * 「外观与主题」页：
 * 1. 横向三段式胶囊（浅色 / 深色 / 跟随系统）
 * 2. 独立「跟随系统壁纸」开关
 * 3. 12 色珠交互转盘（直接映射 12 套精调液态玻璃主题）
 * 4. 「衬线大标题」+「柔雾氛围壁纸层」两个开关，后者展开时带一条浓淡墨滴滑杆
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(
    onBack: () -> Unit,
    vm: AppearanceViewModel = viewModel(),
) {
    val prefs by vm.state.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val isResumed = rememberIsResumed()

    // 浓淡滑杆的本地草稿：拖动时先用本地值渲染（零延迟），只在变化 ≥ 2% 时才写一次 DataStore。
    // 这样整页背景依然会实时跟着变（AppNav 直接读 store.flow），又不会把磁盘写满。
    var sliderValue by remember { mutableFloatStateOf(clampWallpaperIntensity(prefs.ambientWallpaperIntensity)) }
    var sliderDragging by remember { mutableStateOf(false) }
    var sliderCommitted by remember { mutableFloatStateOf(clampWallpaperIntensity(prefs.ambientWallpaperIntensity)) }
    // 只有「没在拖」且「库里的值不是我们刚提交的那个」时才把滑杆拉回库里的值：
    // 否则松手瞬间会用上一帧的旧值把滑杆抽回去，看起来像卡了一下。
    LaunchedEffect(prefs.ambientWallpaperIntensity, sliderDragging) {
        val synced = clampWallpaperIntensity(prefs.ambientWallpaperIntensity)
        if (!sliderDragging && abs(synced - sliderCommitted) > 0.0001f) {
            sliderValue = synced
            sliderCommitted = synced
        }
    }

    val systemDark = isSystemInDarkTheme()
    val effectiveDark = when (prefs.darkMode) {
        DarkMode.SYSTEM -> systemDark
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }

    val darkModeOptions = remember { DARK_MODE_ORDER.map { it.segmentLabel() } }
    val darkModeIndex = DARK_MODE_ORDER.indexOf(prefs.darkMode).coerceAtLeast(0)
    val isDynamic = prefs.colorPalette == ColorPalette.DYNAMIC

    // 顶栏右侧胶囊：当前生效调色盘的主色相 + 主题名（与转盘中心盘同一份文案）
    val activePalette = if (isDynamic) ColorPalette.DYNAMIC else prefs.colorPalette
    val activeScheme = rememberAppColorScheme(palette = activePalette, dark = effectiveDark)
    val badgeText = remember(activeScheme.primary, activePalette) {
        formatPaletteBadge(activeScheme.primary, activePalette)
    }

    Scaffold(
        // 背景透明：让底下的柔雾氛围壁纸层真正透上来（否则外观页会自己盖一层 surface）
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("外观与主题") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                ),
                actions = {
                    Row(
                        modifier = Modifier
                            .padding(end = UiTokens.Spacing.Lg)
                            .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(UiTokens.Spacing.Sm)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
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
                .padding(horizontal = UiTokens.Spacing.Lg)
                .padding(bottom = UiTokens.Spacing.Xl),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            // ── 1. 12 色珠悬浮转盘 + 跟随系统壁纸开关（无虚线无多余说明）──
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(UiTokens.Spacing.Lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                ) {
                    Text(
                        text = if (isDynamic) "已跟随系统壁纸取色" else "旋转或点按色珠",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    PaletteOrbitWheel(
                        selectedPalette = if (isDynamic) prefs.lastStaticPalette else prefs.colorPalette,
                        effectiveDark = effectiveDark,
                        dynamicWallpaperActive = isDynamic,
                        enabled = isResumed && !isDynamic,
                        onSelectPalette = { palette, fromDrag ->
                            if (!isResumed) return@PaletteOrbitWheel
                            if (prefs.colorPalette != palette) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.setColorPalette(palette, deferWidgetRefresh = fromDrag)
                            }
                        },
                        onDragSettled = { vm.flushWidgetRefresh() },
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "跟随系统壁纸",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        LiquidInkSwitch(
                            checked = isDynamic,
                            enabled = isResumed,
                            onCheckedChange = { checked ->
                                if (!isResumed) return@LiquidInkSwitch
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.setDynamicWallpaper(checked)
                            },
                        )
                    }
                }
            }

            // ── 2. 深浅色外观（放到转盘下方：浅色 / 深色 / 跟随系统）──
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(UiTokens.Spacing.Lg),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                ) {
                    Text(
                        text = "深浅色外观",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    GlassSegmentedControl(
                        options = darkModeOptions,
                        selectedIndex = darkModeIndex,
                        onSelectedChange = { index ->
                            if (!isResumed) return@GlassSegmentedControl
                            val mode = DARK_MODE_ORDER.getOrNull(index) ?: return@GlassSegmentedControl
                            if (mode != prefs.darkMode) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.setDarkMode(mode)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // ── 3. 衬线大标题 + 柔雾氛围壁纸层（带浓淡墨滴滑杆）──
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "衬线大标题",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "页面主标题使用衬线体",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LiquidInkSwitch(
                            checked = prefs.serifHeadlines,
                            enabled = isResumed,
                            onCheckedChange = { checked ->
                                if (!isResumed) return@LiquidInkSwitch
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.setSerifHeadlines(checked)
                            },
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "柔雾氛围壁纸层",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "背景柔光随主题色联动，卡片通透立体",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LiquidInkSwitch(
                            checked = prefs.ambientWallpaper,
                            enabled = isResumed,
                            onCheckedChange = { checked ->
                                if (!isResumed) return@LiquidInkSwitch
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.setAmbientWallpaper(checked)
                            },
                        )
                    }

                    AnimatedVisibility(
                        visible = prefs.ambientWallpaper,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        InkDropIntensitySlider(
                            value = sliderValue,
                            enabled = isResumed,
                            onValueChange = { v ->
                                if (!isResumed) return@InkDropIntensitySlider
                                val next = clampWallpaperIntensity(v)
                                sliderDragging = true
                                // 本地先上屏（零延迟），只在 2% 粒度以上才写库，避免拖一下写几十次
                                sliderValue = next
                                if (abs(next - sliderCommitted) >= 0.02f) {
                                    sliderCommitted = next
                                    vm.setAmbientWallpaperIntensity(next)
                                }
                            },
                            onValueChangeFinished = {
                                sliderDragging = false
                                sliderCommitted = sliderValue
                                vm.setAmbientWallpaperIntensity(sliderValue)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

