package com.huelpocket.app.ui.components

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
 * ## 为什么需要它
 *
 * 实测机型（vivo PD2307，15 档音量）第 5 档的线性幅度只有约 2%（-33dB）。
 * 提示音本身只有 0.25–1.65 秒、峰值 -2.4~-7.6dB，叠在 2% 上几乎听不见，
 * 用户很容易判定成「功能坏了」—— 而实际代码、解码、播放链路全都正常。
 *
 * 所以这里不是「锦上添花的提示」，而是把「没声音」这件事从
 * **无从判断的沉默** 变成 **一眼能看懂的原因**。
 *
 * ## 判定阈值
 *
 * 低于 [LOW_VOLUME_PERCENT] 才提示。取 60% 而不是 50%：
 * 15 档下的第 9 档是 60%，再低（第 8 档 = 8.9% 幅度）提示音在户外基本听不清。
 */
@Composable
fun LowMediaVolumeHint(
    modifier: Modifier = Modifier,
    /** 低于这个百分比就显示提醒 */
    thresholdPercent: Int = LOW_VOLUME_PERCENT,
) {
    val context = LocalContext.current
    val percent = rememberMediaVolumePercent(context)

    if (percent == null || percent >= thresholdPercent) return

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.VolumeOff,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "媒体音量仅 $percent%",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "提示音很轻，这个音量下可能几乎听不见。请按音量键调高「媒体」音量，或点下方试听确认。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            TextButton(
                onClick = { runCatching { context.openVolumeSettings() } },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 8.dp,
                    vertical = 4.dp,
                ),
            ) {
                Text("去调音量", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * 订阅媒体音量百分比（0–100），随系统音量变化实时更新。
 *
 * 用 [AudioManager] 的 `VOLUME_CHANGED_ACTION` 广播而不是轮询：
 * 用户按音量键时能立刻反映到界面上，不用等下一次重组。
 */
@Composable
private fun rememberMediaVolumePercent(context: Context): Int? {
    val am = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    } ?: return null

    var percent by remember(am) {
        mutableStateOf(am.readMusicVolumePercent())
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
        // Android 14+ 对未注册的 receiver 要求显式导出标志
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

/** 低于这个百分比就认为提示音可能听不清 */
const val LOW_VOLUME_PERCENT = 60

/**
 * 音量变化广播。
 *
 * `AudioManager.VOLUME_CHANGED_ACTION` 与 `EXTRA_VOLUME_STREAM_TYPE` 在 SDK 里是
 * @hide 的，编译期拿不到，但运行时确实会发出 —— 所以这里用字面量。
 * 值取自 AOSP `AudioManager.java`，多年未变。
 */
private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
