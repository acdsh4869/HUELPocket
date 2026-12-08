package com.huelpocket.app.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.DialogProperties
import com.huelpocket.bentoui.BentoTheme

/**
 * 全 App 统一的对话框：参数与 M3 [AlertDialog] 一致，只改默认外观
 * （28dp 连续曲率圆角、surfaceContainerHigh 底、标题 22sp、正文 onSurfaceVariant）。
 */
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title?.let { t ->
            {
                ProvideTextStyle(MaterialTheme.typography.titleLarge) { t() }
            }
        },
        text = text,
        shape = RoundedCornerShape(26.dp),
        containerColor = BentoTheme.colors.surfaceElevated,
        tonalElevation = 0.dp,
        textContentColor = BentoTheme.colors.textSecondary,
        properties = properties,
    )
}
