package com.huelpocket.app.ui.focus

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.huelpocket.app.focus.StandaloneUi
import com.huelpocket.app.focus.StandaloneUiFactory
import com.huelpocket.glassui.GlassLevel
import com.huelpocket.glassui.GlassSurface
import com.huelpocket.glassui.GlassTheme

/**
 * 迷你悬浮条：会话在跑、但用户不在全屏倒计时页时，贴在 dock 上方的一条胶囊。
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
) {
    GlassSurface(
        shape = GlassTheme.shapes.capsule,
        level = GlassLevel.Chrome,
        contentColor = GlassTheme.colors.textPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(40.dp)
            .clickable { onOpen() },
    ) {
        Row(
            Modifier
                .fillMaxSize()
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
}
