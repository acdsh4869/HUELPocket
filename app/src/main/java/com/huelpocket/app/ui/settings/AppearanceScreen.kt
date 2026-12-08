package com.huelpocket.app.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.DarkMode
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.ui.components.AppTopBar
import com.huelpocket.app.ui.widget.Widgets
import com.huelpocket.bentoui.BentoCard
import com.huelpocket.bentoui.BentoPill
import com.huelpocket.bentoui.BentoPillTone
import com.huelpocket.bentoui.BentoSecondaryButton
import com.huelpocket.bentoui.BentoTheme
import com.huelpocket.bentoui.HueOrbitPicker
import com.huelpocket.bentoui.InkSwitch
import com.huelpocket.bentoui.LeafTabs
import com.huelpocket.bentoui.NotchSlider
import com.huelpocket.bentoui.OklchColor
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppearanceViewModel : ViewModel() {

    private val store = AppGraph.uiPrefsStore

    private val _state = MutableStateFlow(UiPrefs())
    val state: StateFlow<UiPrefs> = _state.asStateFlow()

    init {
        viewModelScope.launch { store.flow.collect { _state.value = it } }
    }

    fun setAccentHue(hue: Float, context: android.content.Context? = null) {
        viewModelScope.launch {
            store.setAccentHue(hue)
            context?.let { runCatching { Widgets.refreshAll(it) } }
        }
    }

    fun setUseDynamicColor(enabled: Boolean, context: android.content.Context? = null) {
        viewModelScope.launch {
            store.setUseDynamicColor(enabled)
            context?.let { runCatching { Widgets.refreshAll(it) } }
        }
    }

    fun setDarkMode(mode: DarkMode, context: android.content.Context? = null) {
        viewModelScope.launch {
            store.setDarkMode(mode)
            context?.let { runCatching { Widgets.refreshAll(it) } }
        }
    }

    fun setSerifTitles(v: Boolean) {
        viewModelScope.launch { store.setSerifTitles(v) }
    }

    fun setAmbientWallpaper(enabled: Boolean) {
        viewModelScope.launch { store.setAmbientWallpaperEnabled(enabled) }
    }

    fun setBackgroundOpacity(v: Float) {
        viewModelScope.launch { store.setBackgroundOpacity(v) }
    }

    fun setBackgroundBlur(v: Float) {
        viewModelScope.launch { store.setBackgroundBlur(v) }
    }

    fun clearCustomBackground() {
        viewModelScope.launch { store.clearBackground() }
    }
}

/**
 * 「外观与色彩」页：
 * - Hue Orbit OKLCH 12 档色环（支持拖转与点击，实时重塑全应用主色与桌面小组件）
 * - 可选「跟随系统壁纸动态色（Material You）」
 * - 深浅色三态切换（浅色 / 深色 / 跟随系统）
 * - Ink Switch 墨水开关控制：衬线大标题（思源宋体）+ 柔雾氛围壁纸层 + 自定义壁纸选图裁剪
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(
    onBack: () -> Unit,
    onOpenBgCrop: ((Uri?) -> Unit)? = null,
    vm: AppearanceViewModel = viewModel(),
) {
    val prefs by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = BentoTheme.colors
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onOpenBgCrop?.invoke(uri)
    }

    val darkModes = listOf(DarkMode.LIGHT, DarkMode.DARK, DarkMode.SYSTEM)
    val darkModeLabels = listOf("浅色", "深色", "跟随系统")
    val selectedDarkIdx = darkModes.indexOf(prefs.darkMode).coerceAtLeast(0)

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = Color.Transparent,
        topBar = {
            AppTopBar(
                title = "外观与色彩",
                onBack = onBack,
                scrollBehavior = scrollBehavior,
                actions = {
                    val badgeText = if (prefs.useDynamicColor) {
                        "系统动态色"
                    } else {
                        "${OklchColor.snapHue(prefs.accentHue)}° ${OklchColor.hueLabel(prefs.accentHue)}"
                    }
                    BentoPill(
                        text = badgeText,
                        tone = BentoPillTone.Accent,
                        modifier = Modifier.padding(end = 12.dp),
                    )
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
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(2.dp))

            // 1. Hue Orbit 色环主卡
            BentoCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "旋转或点按色珠 · 实时重塑全站主色",
                        color = colors.textTertiary,
                        style = BentoTheme.typography.label,
                    )
                    Spacer(Modifier.height(14.dp))
                    HueOrbitPicker(
                        hueDegrees = prefs.accentHue,
                        onHueChange = { hue ->
                            if (prefs.useDynamicColor) vm.setUseDynamicColor(false, context)
                            vm.setAccentHue(hue, context)
                        },
                        enabled = !prefs.useDynamicColor,
                        size = 180.dp,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "采用 OKLCH 感知均匀色域，自动校准浅 / 深色文字对比度",
                        color = colors.textSecondary,
                        style = BentoTheme.typography.caption,
                    )
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = colors.borderHairline)
                    Spacer(Modifier.height(12.dp))
                    SettingSwitchRow(
                        title = "跟随系统壁纸动态色",
                        subtitle = "开启后改用 Android Material You 主题主色",
                        checked = prefs.useDynamicColor,
                        onCheckedChange = { vm.setUseDynamicColor(it, context) },
                    )
                }
            }

            // 2. 深浅色切换卡
            BentoCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "深浅色外观",
                        color = colors.textTertiary,
                        style = BentoTheme.typography.label,
                    )
                    LeafTabs(
                        labels = darkModeLabels,
                        selectedIndex = selectedDarkIdx,
                        onSelected = { idx -> vm.setDarkMode(darkModes[idx], context) },
                        modifier = Modifier.fillMaxWidth(),
                        height = 42.dp,
                    )
                }
            }

            // 3. 排版与壁纸质感卡（Ink Switch + 浓淡模糊调节 + 本地选图）
            BentoCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingSwitchRow(
                        title = "衬线大标题",
                        subtitle = "页面主标题使用思源宋体（推荐开启）",
                        checked = prefs.serifTitles,
                        onCheckedChange = vm::setSerifTitles,
                    )
                    HorizontalDivider(color = colors.borderHairline)
                    SettingSwitchRow(
                        title = "柔雾氛围壁纸层",
                        subtitle = "背景柔光随主题色联动，卡片自动切为透光白",
                        checked = prefs.ambientWallpaperEnabled,
                        onCheckedChange = vm::setAmbientWallpaper,
                    )

                    if (prefs.ambientWallpaperEnabled || prefs.backgroundPath != null) {
                        HorizontalDivider(color = colors.borderHairline)
                        val opacitySteps = listOf(0.25f, 0.45f, 0.65f, 0.85f, 1.0f)
                        val opacityLabels = listOf("25%", "45%", "65%", "85%", "100%")
                        val opacityIdx = opacitySteps.indices.minByOrNull { abs(opacitySteps[it] - prefs.backgroundOpacity) } ?: 2

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            NotchSlider(
                                title = "壁纸浓淡",
                                summary = "${(prefs.backgroundOpacity * 100).roundToInt()}%",
                                labels = opacityLabels,
                                selectedIndex = opacityIdx,
                                onSelectedIndexChange = { idx -> vm.setBackgroundOpacity(opacitySteps[idx]) },
                            )

                            if (prefs.backgroundPath != null) {
                                val blurSteps = listOf(0f, 6f, 12f, 18f, 24f)
                                val blurLabels = listOf("无", "轻", "中", "柔", "强")
                                val blurIdx = blurSteps.indices.minByOrNull { abs(blurSteps[it] - prefs.backgroundBlur) } ?: 2

                                NotchSlider(
                                    title = "图片模糊度",
                                    summary = "${prefs.backgroundBlur.roundToInt()} dp",
                                    labels = blurLabels,
                                    selectedIndex = blurIdx,
                                    onSelectedIndexChange = { idx -> vm.setBackgroundBlur(blurSteps[idx]) },
                                )
                            }

                            if (onOpenBgCrop != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    BentoSecondaryButton(
                                        text = if (prefs.backgroundPath != null) "更换自定义壁纸" else "选择本地壁纸图",
                                        onClick = { pickImage.launch("image/*") },
                                        modifier = Modifier.weight(1f),
                                        height = 38.dp,
                                    )
                                    if (prefs.backgroundPath != null) {
                                        BentoSecondaryButton(
                                            text = "恢复柔雾",
                                            onClick = vm::clearCustomBackground,
                                            height = 38.dp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = BentoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(
                text = title,
                color = colors.textPrimary,
                style = BentoTheme.typography.bodyMedium,
            )
            Text(
                text = subtitle,
                color = colors.textSecondary,
                style = BentoTheme.typography.caption,
            )
        }
        InkSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            contentDescription = title,
        )
    }
}
