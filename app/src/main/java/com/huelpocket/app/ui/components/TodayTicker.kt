package com.huelpocket.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.delay

/**
 * 「今天是哪天」的可组合状态，跨零点自动推进。
 *
 * ## 为什么需要它
 *
 * 首页热力图、时间轴这类卡片都用 `LocalDate.now()` 算「今天」。如果写成
 * `remember { LocalDate.now() }`，它没有 key，进程不重启就永远停在**首次组合那天** ——
 * 用户熬夜过了零点，「今天」的格子、连续打卡天数、时间轴上的「现在」全都还指着昨天。
 *
 * ## 实现
 *
 * 不用「每秒 tick 一次」的轮询：那样一天里要空转 86400 次。
 * 而是精确睡到下一个零点（多给 1 秒余量，避开边界上毫秒级的抖动），
 * 醒来后更新日期、再睡到下一个零点。整个进程内只有一个协程在等。
 *
 * 跨时区/改系统时间：`LocalDate.now()` 每次醒来重新取，所以即使中途换了时区，
 * 下一个零点后也会自愈。
 */
@Composable
fun rememberToday(): State<LocalDate> {
    val today = remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(millisUntilNextMidnight())
            today.value = LocalDate.now()
        }
    }
    return today
}

/**
 * 距离下一个零点还有多少毫秒。
 *
 * +1000ms 是余量：正好睡到 00:00:00.000 时，某些设备上 `LocalDate.now()`
 * 可能还没翻页（时钟精度/调度延迟），多睡一秒保证一定跨过去。
 * 下限 1s 兜底，避免系统时间被往回调时算出 0 或负数导致忙等。
 */
private fun millisUntilNextMidnight(): Long {
    val now = LocalDateTime.now()
    val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay()
    val millis = Duration.between(now, nextMidnight).toMillis() + 1_000L
    return millis.coerceAtLeast(1_000L)
}
