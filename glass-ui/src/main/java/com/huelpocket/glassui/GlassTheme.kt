package com.huelpocket.glassui

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalContext

/** 明暗模式。 */
public enum class GlassThemeMode {
    /** 跟随系统。 */
    System,

    /** 锁定浅色。 */
    Light,

    /** 锁定深色。 */
    Dark,
}

/** 背景模糊策略（降级开关）。 */
public enum class GlassBlurMode {
    /**
     * 自动：Android 12L（API 32）及以上、且不是低内存设备时用实时模糊，否则用静态降级。
     * Android 12（API 31）上 RenderEffect 与 GraphicsLayer 组合存在已知问题，haze 官方在该版本默认关闭模糊。
     */
    Auto,

    /** 强制实时模糊 / 液态玻璃折射（API 33+ AGSL 透镜折射，API 32 RenderEffect 模糊）。 */
    Live,

    /**
     * 强制静态降级：关闭实时 GPU 模糊与折射，使用更实的半透明底色 + 方向光描边。
     * 几乎不占 GPU，适合低端机 / API 31 / 省电模式。
     */
    Static,
}

/**
 * 液态玻璃主题。为所有 Glass* 组件提供设计 token。
 *
 * 不会修改 MaterialTheme，可以放在主 App 已有的 MaterialTheme 内外任意位置。
 *
 * @param themeMode 跟随系统，或手动锁定浅色 / 深色。
 * @param blurMode 背景模糊策略，见 [GlassBlurMode]。
 * @param accentColor 覆盖强调色；默认使用 iOS 系统蓝（浅色 #007AFF / 深色 #0A84FF）。
 * @param typography 排版 token；默认用 glass-ui 自带的系统字体方案，App 可传入自己的字体。
 */
@Composable
public fun GlassTheme(
    themeMode: GlassThemeMode = GlassThemeMode.System,
    blurMode: GlassBlurMode = GlassBlurMode.Auto,
    accentColor: Color = Color.Unspecified,
    typography: GlassTypography = DefaultGlassTypography,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        GlassThemeMode.System -> isSystemInDarkTheme()
        GlassThemeMode.Light -> false
        GlassThemeMode.Dark -> true
    }
    val context = LocalContext.current
    var powerSave by remember(context) { mutableStateOf(isPowerSaveMode(context)) }
    DisposableEffect(blurMode, context) {
        if (blurMode != GlassBlurMode.Auto) {
            onDispose { }
        } else {
            powerSave = isPowerSaveMode(context)
            val appCtx = context.applicationContext ?: context
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    powerSave = isPowerSaveMode(appCtx)
                }
            }
            val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            val registered = runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    appCtx.registerReceiver(receiver, filter)
                }
                true
            }.getOrDefault(false)
            onDispose {
                if (registered) {
                    runCatching { appCtx.unregisterReceiver(receiver) }
                }
            }
        }
    }
    val resolvedBlur = remember(blurMode, context, powerSave) {
        resolveBlurMode(blurMode, context, powerSave)
    }
    val colors = remember(dark, accentColor) {
        val base = if (dark) DarkGlassColors else LightGlassColors
        if (accentColor.isSpecified) base.copy(accent = accentColor) else base
    }
    CompositionLocalProvider(
        LocalGlassColors provides colors,
        LocalGlassMaterials provides if (dark) DarkGlassMaterials else LightGlassMaterials,
        LocalGlassIsDark provides dark,
        LocalGlassBlurMode provides resolvedBlur,
        LocalGlassTypography provides typography,
        content = content,
    )
}

/** 在 Composable 中读取当前玻璃主题 token。 */
public object GlassTheme {
    public val colors: GlassColors
        @Composable @ReadOnlyComposable get() = LocalGlassColors.current

    public val materials: GlassMaterials
        @Composable @ReadOnlyComposable get() = LocalGlassMaterials.current

    public val shapes: GlassShapes
        @Composable @ReadOnlyComposable get() = DefaultGlassShapes

    public val typography: GlassTypography
        @Composable @ReadOnlyComposable get() = LocalGlassTypography.current

    /** 当前是否为深色。 */
    public val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalGlassIsDark.current

    /** 实际生效的模糊策略（[GlassBlurMode.Auto] 已解析为 Live 或 Static）。 */
    public val blurMode: GlassBlurMode
        @Composable @ReadOnlyComposable get() = LocalGlassBlurMode.current
}

internal val LocalGlassColors = staticCompositionLocalOf { LightGlassColors }
internal val LocalGlassMaterials = staticCompositionLocalOf { LightGlassMaterials }
internal val LocalGlassIsDark = staticCompositionLocalOf { false }
internal val LocalGlassBlurMode = staticCompositionLocalOf { GlassBlurMode.Static }

/**
 * 排版 token。默认用 [DefaultGlassTypography]（系统字体），
 * App 可通过 `GlassTheme(typography = ...)` 灌入自己的字体家族。
 */
internal val LocalGlassTypography = staticCompositionLocalOf { DefaultGlassTypography }

internal fun resolveBlurMode(
    mode: GlassBlurMode,
    context: Context,
    powerSave: Boolean = isPowerSaveMode(context),
): GlassBlurMode = when (mode) {
    GlassBlurMode.Live, GlassBlurMode.Static -> mode
    GlassBlurMode.Auto -> if (Build.VERSION.SDK_INT >= 32 && !powerSave && !isLowEndDevice(context)) {
        GlassBlurMode.Live
    } else {
        GlassBlurMode.Static
    }
}

private fun isPowerSaveMode(context: Context): Boolean {
    val pm = context.getSystemService(PowerManager::class.java) ?: return false
    return pm.isPowerSaveMode
}

private fun isLowEndDevice(context: Context): Boolean {
    val am = context.getSystemService(ActivityManager::class.java) ?: return false
    if (am.isLowRamDevice) return true
    val info = ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    return info.totalMem in 1 until LOW_END_TOTAL_MEMORY
}

private const val LOW_END_TOTAL_MEMORY = 3L * 1024 * 1024 * 1024
