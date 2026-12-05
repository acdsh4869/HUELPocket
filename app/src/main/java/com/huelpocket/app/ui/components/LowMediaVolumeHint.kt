package com.huelpocket.app.ui.components

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * 「媒体音量过低」提醒。
 *
 * ## 为什么阈值要克制
 *
 * 早先阈值定在 60%，结果适得其反：提示音确实需要一点音量才听得清，
 * 用户照提示把媒体音量拉满，**切去看网课/视频就炸耳**。
 * 这等于把「听不清提示音」的小问题，换成了「戴耳机被吓一跳」的大问题。
 *
 * 现在的分级：
 *
 * | 媒体音量 | 表现 |
 * | --- | --- |
 * | `== 0%` | 明确的静音警告：这时**一定**听不到，必须说 |
 * | `1% ~ 15%` | 轻量提示：确实偏低，但不必渲染成故障 |
 * | `> 15%` | 不提示。素材峰值已归一到约 -2.5dB，正常音量下足够清楚 |
 *
 * 15% 这个界取自实测：15 档机型第 3 档是 20%，第 2 档是 13% —— 从第 2 档起
 * 就该提醒，第 3 档（20%）已经是「小声但能听清」的区间，不必再劝。
 */
@Composable
fun LowMediaVolumeHint(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val percent = rememberMediaVolumePercent(context) ?: return

    val level = MediaVolumeLevel.of(percent)
    if (level == MediaVolumeLevel.OK) return

    val muted = level == MediaVolumeLevel.MUTED

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (muted) {
                // 静音是真的听不到，用 error 容器把这件事说清楚
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
        ),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (muted) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (muted) "媒体音量已静音" else "媒体音量偏低（$percent%）",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (muted) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (muted) {
                    "当前媒体音量为 0，提示音完全听不到。请调高「媒体」音量后再开始。"
                } else {
                    "提示音可能偏轻。调到能听清即可，不必拉满 —— 拉太高会让网课和视频很吵。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (muted) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
            )
            TextButton(
                onClick = { runCatching { context.openVolumeSettings() } },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 8.dp,
                    vertical = 4.dp,
                ),
            ) {
                Text(
                    text = "去调音量",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (muted) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                )
            }
        }
    }
}

/** 媒体音量的三档分级；纯函数，方便单测钉住阈值 */
enum class MediaVolumeLevel {
    /** 0%：一定听不到 */
    MUTED,

    /** 1%–15%：偏低，轻量提示 */
    LOW,

    /** >15%：不提示 */
    OK,
    ;

    companion object {
        /** 低于等于这个百分比算「偏低」 */
        const val LOW_MAX_PERCENT = 15

        fun of(percent: Int): MediaVolumeLevel = when {
            percent <= 0 -> MUTED
            percent <= LOW_MAX_PERCENT -> LOW
            else -> OK
        }
    }
}

/**
 * 订阅媒体音量百分比（0–100），随系统音量变化实时更新。
 *
 * 用音量变化广播而不是轮询：用户按音量键时能立刻反映到界面上，不用等下一次重组。
 */
@Composable
private fun rememberMediaVolumePercent(context: Context): Int? {
    val am = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    } ?: return null

    var percent by remember(am) {
        mutableIntStateOf(am.readMusicVolumePercent())
    }

    DisposableEffect(am) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == VOLUME_CHANGED_ACTION) {
                    val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                    // 只关心媒体流：调铃声/通知音量不该让这里的提示跳动
                    if (stream == AudioManager.STREAM_MUSIC) {
                        percent = am.readMusicVolumePercent()
                    }
                }
            }
        }
        val filter = android.content.IntentFilter(VOLUME_CHANGED_ACTION)
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    return percent
}

private fun AudioManager.readMusicVolumePercent(): Int {
    val cur = getStreamVolume(AudioManager.STREAM_MUSIC)
    val max = getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    return if (max > 0) (cur * 100 / max).coerceIn(0, 100) else 100
}

private fun Context.openVolumeSettings() {
    runCatching {
        startActivity(
            Intent(Settings.ACTION_SOUND_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/**
 * 音量变化广播。
 *
 * `AudioManager.VOLUME_CHANGED_ACTION` 与 `EXTRA_VOLUME_STREAM_TYPE` 在 SDK 里是
 * @hide 的，编译期拿不到，但运行时确实会发出 —— 所以这里用字面量。
 * 值取自 AOSP `AudioManager.java`，多年未变。
 */
private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
