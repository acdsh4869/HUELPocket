package com.huelpocket.app.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.huelpocket.app.ui.life.safeToast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 应用内提示条：替代系统 Toast，显示在 dock 之上。
 * 新消息直接顶掉正在显示的旧消息，不排队。
 * 弹窗内的校验 / 失败反馈不走这里（提示条在遮罩之下），在弹窗内联显示。
 */
class AppMessenger(
    private val host: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    private var current: Job? = null

    /** 显示一条提示；带 [actionLabel] 时停留更久，点击按钮后回调 [onAction] */
    fun show(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        // 取消上一条的协程：正在显示的会被收起，还在等锁、尚未显示的直接作废，不会排队
        current?.cancel()
        current = scope.launch {
            val result = host.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = if (actionLabel == null) SnackbarDuration.Short else SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }
}

/** 由 AppNav 提供；预览 / 没有宿主的场景为 null */
val LocalAppMessenger = staticCompositionLocalOf<AppMessenger?> { null }

/** 页面里用：拿到一个 (String) -> Unit；没有宿主时退回系统 Toast（复用 safeToast） */
@Composable
fun rememberShowMessage(): (String) -> Unit {
    val messenger = LocalAppMessenger.current
    val context = LocalContext.current
    return remember(messenger, context) {
        if (messenger != null) {
            { message: String -> messenger.show(message) }
        } else {
            { message: String -> context.safeToast(message) }
        }
    }
}
