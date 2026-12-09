package com.huelpocket.app.ui.focus

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.StandaloneUiFactory
import com.huelpocket.glassui.GlassLevel
import com.huelpocket.glassui.GlassSurface
import com.huelpocket.glassui.GlassTheme
import com.huelpocket.glassui.LiquidBackdropState
import com.huelpocket.glassui.LiquidGlassStyle
import com.huelpocket.glassui.LiquidGlassSurface

/**
 * 迷你悬浮条：会话在跑、但用户不在全屏倒计时页时，贴在 dock 上方的一条液态玻璃胶囊。
 *
 * 只负责"看得见 + 一键暂停/停止 + 点开全屏页"，不持有任何状态。
 */
@Composable
fun PromptMiniBar(
    ui: StandaloneUi,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    backdrop: LiquidBackdropState? = null,
) {
    val capsule = GlassTheme.shapes.capsule
    val barModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp)
        .height(40.dp)

    val content: @Composable BoxScope.() -> Unit = {
        Row(
            Modifier
                .fillMaxSize()
                .clip(capsule)
                .clickable { onOpen() }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = GlassTheme.colors.accent,
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = if (ui.paused) "已暂停" else "随机提示音运行中",
                style = MaterialTheme.typography.labelMedium,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = StandaloneUiFactory.formatHms(ui.remainingSeconds),
                style = MaterialTheme.typography.labelLarge,
            )
            IconButton(
                onClick = if (ui.paused) onResume else onPause,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    if (ui.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    contentDescription = if (ui.paused) "继续" else "暂停",
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onStop, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "停止",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }

    if (backdrop != null) {
        val isDark = GlassTheme.isDark
        val colors = GlassTheme.colors
        val surfaceColor = MaterialTheme.colorScheme.surface
        val containerHigh = MaterialTheme.colorScheme.surfaceContainerHigh
        val miniStyle = remember(isDark, colors, surfaceColor, containerHigh) {
            LiquidGlassStyle(
                blurRadius = 10.dp,
                refractionHeight = 11.dp,
                refractionAmount = 14.dp,
                dispersion = 0.10f,
                saturation = if (isDark) 1.30f else 1.38f,
                tint = if (isDark) containerHigh.copy(alpha = 0.48f) else surfaceColor.copy(alpha = 0.44f),
                staticTint = if (isDark) containerHigh.copy(alpha = 0.86f) else surfaceColor.copy(alpha = 0.82f),
                rimLight = colors.rimLight,
                rimShadow = colors.rimShadow,
                innerShadowAlpha = if (isDark) 0.16f else 0.10f,
                fallbackBackdropColor = surfaceColor,
            )
        }
        LiquidGlassSurface(
            backdrop = backdrop,
            shape = capsule,
            style = miniStyle,
            contentColor = colors.textPrimary,
            modifier = barModifier,
            content = content,
        )
    } else {
        GlassSurface(
            shape = capsule,
            level = GlassLevel.Chrome,
            contentColor = GlassTheme.colors.textPrimary,
            modifier = barModifier,
            content = content,
        )
    }
}
