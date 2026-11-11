package com.huelpocket.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.huelpocket.app.ui.theme.AppMotion
import com.huelpocket.glassui.GlassTheme

/** 与 glass-ui 按压手感一致的进度（0 = 松开，1 = 按下）；glass-ui 的实现是 internal，这里自备等价版本，AppChip 等同样复用 */
@Composable
internal fun rememberButtonPress(interaction: MutableInteractionSource, enabled: Boolean): State<Float> {
    val pressed by interaction.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = AppMotion.pressSpring(),
        label = "appButtonPress",
    )
}

/**
 * 三级按钮共用的实现：形状、尺寸、按压、禁用、加载都在这里。
 * [container] 为 [Color.Transparent] 时即文字按钮（按压时才出现内容色 8% 底）。
 */
@Composable
private fun AppButtonImpl(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    loading: Boolean,
    compact: Boolean,
    leadingIcon: ImageVector?,
    container: Color,
    contentColor: Color,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val clickable = enabled && !loading
    val press = rememberButtonPress(interaction, clickable)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val resolvedContainer = if (!enabled && container != Color.Transparent) {
        onSurface.copy(alpha = 0.12f)
    } else {
        container
    }
    val resolvedContent = if (enabled) contentColor else onSurface.copy(alpha = 0.38f)
    val horizontal = if (compact) 16.dp else 20.dp

    Box(
        modifier = modifier
            .heightIn(min = if (compact) 40.dp else 48.dp)
            .graphicsLayer {
                val scale = 1f - (1f - AppMotion.BUTTON_PRESSED_SCALE) * press.value
                scaleX = scale
                scaleY = scale
            }
            .clip(GlassTheme.shapes.button)
            .background(resolvedContainer)
            .drawWithContent {
                drawContent()
                val p = press.value
                if (p > 0f) {
                    drawRect(resolvedContent.copy(alpha = AppMotion.BUTTON_PRESSED_OVERLAY_ALPHA * p))
                }
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = clickable,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontal),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides resolvedContent) {
            ProvideTextStyle(GlassTheme.typography.body.copy(fontWeight = FontWeight.SemiBold)) {
                // 加载时文字行保持布局（alpha = 0），按钮宽度不跳
                Row(
                    modifier = Modifier.alpha(if (loading) 0f else 1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (leadingIcon != null) {
                        Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    content()
                }
            }
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = resolvedContent,
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

/** 主要按钮：primary 实色；[danger] 时改 error 实色 */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    danger: Boolean = false,
    compact: Boolean = false,
    leadingIcon: ImageVector? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AppButtonImpl(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        loading = loading,
        compact = compact,
        leadingIcon = leadingIcon,
        container = if (danger) scheme.error else scheme.primary,
        contentColor = if (danger) scheme.onError else scheme.onPrimary,
        content = content,
    )
}

/** 次要按钮：secondaryContainer 实色；[danger] 时内容色改 error，容器不变 */
@Composable
fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    danger: Boolean = false,
    compact: Boolean = false,
    leadingIcon: ImageVector? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AppButtonImpl(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        loading = loading,
        compact = compact,
        leadingIcon = leadingIcon,
        container = scheme.secondaryContainer,
        contentColor = if (danger) scheme.error else scheme.onSecondaryContainer,
        content = content,
    )
}

/**
 * 文字按钮：无底色（按压时内容色 8% 底）。默认内容色 primary，可传 [contentColor]；
 * [danger] 时内容色改 error。无 loading，compact 默认 true。
 */
@Composable
fun TertiaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    compact: Boolean = true,
    leadingIcon: ImageVector? = null,
    contentColor: Color = Color.Unspecified,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AppButtonImpl(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        loading = false,
        compact = compact,
        leadingIcon = leadingIcon,
        container = Color.Transparent,
        contentColor = when {
            danger -> scheme.error
            contentColor != Color.Unspecified -> contentColor
            else -> scheme.primary
        },
        content = content,
    )
}
