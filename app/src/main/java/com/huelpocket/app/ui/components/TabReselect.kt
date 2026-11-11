package com.huelpocket.app.ui.components

import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.rememberUpdatedState
import com.huelpocket.app.ui.theme.AppMotion
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 「再点当前 tab」事件流（值为被点的 tab 路由）；由 AppNav 提供，默认值永不发射 */
val LocalTabReselect = staticCompositionLocalOf<SharedFlow<String>> {
    MutableSharedFlow<String>().asSharedFlow()
}

/** 收到本 tab（[route]）被再次点击的事件时，把 [state] 平滑滚回顶部 */
@Composable
fun ScrollToTopOnReselect(route: String, state: ScrollState) {
    val reselect = LocalTabReselect.current
    val currentState = rememberUpdatedState(state)
    LaunchedEffect(reselect, route) {
        reselect.collect { reselected ->
            if (reselected == route) {
                currentState.value.animateScrollTo(0, tween(AppMotion.LONG, easing = AppMotion.EmphasizedDecelerate))
            }
        }
    }
}
