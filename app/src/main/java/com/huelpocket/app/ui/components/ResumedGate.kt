package com.huelpocket.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 当前页面是否处于 `RESUMED`（即「用户真的在看的这一页」）。
 *
 * ## 为什么需要它
 *
 * NavHost 给二级页用的是默认淡入淡出（700ms）。**退场动画期间退场页并没有被移除**：
 * 它还在组合树里、而且绘制在入场页的上层，于是手指点下去命中的是那张正在淡出的旧页面。
 *
 * 实测复现（模拟器 1080×2400）：
 * 1. 设置 → 主题 → 选「紫」，此时 theme_preset = PURPLE；
 * 2. 返回，**立刻**点一下 y=1057。这个位置在设置页是「关于」，在正在淡出的主题页是「蓝」行；
 * 3. 结果 theme_preset 变成 BLUE —— 那一下点到了主题页里早已看不见的行。
 *
 * 等 5 秒（过渡结束、退场页被移除）再点同一位置就完全正常，所以这不是
 * `onPause`/`onDestroy` 没注销监听、也不是 `LaunchedEffect`/`DisposableEffect` 没 dispose，
 * 更不是 `StateFlow` 泄漏 —— 主题状态本身没有任何问题，是**触摸落到了错误的页面**上。
 *
 * ## 用法
 *
 * NavHost 会把每个 destination 的 `NavBackStackEntry` 作为 `LocalLifecycleOwner` 提供下来，
 * 所以这里读到的就是「本页」的生命周期，粒度正好：退场页在返回的瞬间就不再是 RESUMED。
 *
 * ```kotlin
 * val isResumed = rememberIsResumed()
 * Modifier.clickable(enabled = isResumed, onClick = ...)
 * ```
 *
 * 只对**有副作用的点击**做这层门禁（改主题、改深浅色、提交表单这类），
 * 纯导航的点击不必加 —— 多点到一下只是多跳一次，用户看得见、也退得回来。
 */
@Composable
fun rememberIsResumed(): Boolean {
    val owner = LocalLifecycleOwner.current
    var isResumed by remember(owner) {
        mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE -> isResumed = false
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        // 兜底：订阅前可能已经错过 ON_RESUME，先按当前状态同步一次
        isResumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return isResumed
}
