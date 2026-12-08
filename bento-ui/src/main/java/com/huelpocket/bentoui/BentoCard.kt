package com.huelpocket.bentoui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class BentoCardStyle {
    /** 默认实体/透光白卡（壁纸开时自动透光） */
    Surface,
    /** 主题色浅底 Tint 卡（运行态 / 提醒态） */
    Tint,
    /** 品牌强调色高对比卡（主 CTA，如图书馆扫码入馆） */
    Accent,
    /** 无描边次级提示卡 */
    Subtle,
}

enum class BentoPillTone { Neutral, Accent, Ok, Warn, Danger }

/**
 * HUELPocket Bento 基础卡片。
 *
 * - 零厚重阴影、零廉价渐变，靠表面色阶与 1dp 极细描边构筑清爽层次
 * - 柔雾/自定义壁纸开启时自动切换半透明清透表层，保证背景氛围与正文对比度兼得
 * - 可点击时自带细腻按压缩放（0.985f）
 */
@Composable
fun BentoCard(
    modifier: Modifier = Modifier,
    style: BentoCardStyle = BentoCardStyle.Surface,
    shape: Shape = BentoTheme.shapes.card,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = BentoTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.984f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "bentoCardScale",
    )

    val bg = when (style) {
        BentoCardStyle.Surface -> colors.cardSurface
        BentoCardStyle.Tint -> colors.accentSoft
        BentoCardStyle.Accent -> colors.accent
        BentoCardStyle.Subtle -> colors.surfaceSubtle
    }
    val border = when (style) {
        BentoCardStyle.Surface -> colors.borderHairline
        BentoCardStyle.Tint -> colors.accent.copy(alpha = 0.22f)
        BentoCardStyle.Accent -> Color.Transparent
        BentoCardStyle.Subtle -> Color.Transparent
    }
    val contentColor = when (style) {
        BentoCardStyle.Accent -> colors.onAccent
        else -> colors.textPrimary
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg, shape)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, shape) else Modifier)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(contentPadding),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

/** 胶囊状态徽章（周次 / 倒计时 / 会话态 / 已结束） */
@Composable
fun BentoPill(
    text: String,
    modifier: Modifier = Modifier,
    tone: BentoPillTone = BentoPillTone.Neutral,
    showLiveDot: Boolean = false,
) {
    val colors = BentoTheme.colors
    val (bg, fg) = when (tone) {
        BentoPillTone.Neutral -> colors.surfaceSubtle to colors.textSecondary
        BentoPillTone.Accent -> colors.accentSoft to colors.accent
        BentoPillTone.Ok -> colors.okSoft to colors.ok
        BentoPillTone.Warn -> colors.warnSoft to colors.warn
        BentoPillTone.Danger -> colors.dangerSoft to colors.danger
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showLiveDot) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(fg),
            )
        }
        Text(
            text = text,
            color = fg,
            style = BentoTheme.typography.tabularCaption.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 弹性滑块分段选择器（日/周切换、浅/深/系统三态等） */
@Composable
fun BentoSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelectedChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 36.dp,
    pillStyle: Boolean = false,
) {
    if (options.isEmpty()) return
    val colors = BentoTheme.colors
    val outerShape = if (pillStyle) CircleShape else RoundedCornerShape(13.dp)
    val thumbShape = if (pillStyle) CircleShape else RoundedCornerShape(10.dp)
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex)

    BoxWithConstraints(
        modifier = modifier
            .height(height)
            .clip(outerShape)
            .background(colors.surfaceSubtle)
            .border(1.dp, colors.borderHairline, outerShape)
            .padding(3.dp),
    ) {
        val segmentWidth = maxWidth / options.size
        val indicatorOffset by animateDpAsState(
            targetValue = segmentWidth * safeIndex,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
            label = "bentoSegOffset",
        )

        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segmentWidth)
                .fillMaxHeight()
                .shadow(elevation = if (colors.isDark) 0.dp else 1.5.dp, shape = thumbShape, clip = false)
                .clip(thumbShape)
                .background(colors.surfaceElevated),
        )

        Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { idx, label ->
                val selected = idx == safeIndex
                val textColor by animateColorAsState(
                    targetValue = if (selected) colors.textPrimary else colors.textSecondary,
                    animationSpec = tween(180),
                    label = "bentoSegText",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(thumbShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelectedChange(idx) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = textColor,
                        style = BentoTheme.typography.caption.copy(
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 胶囊主按钮（主题色实心） */
@Composable
fun BentoPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 44.dp,
) {
    val colors = BentoTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "bentoPrimaryBtnScale",
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .heightIn(min = height)
            .clip(CircleShape)
            .background(colors.accent)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 22.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.onAccent,
            style = BentoTheme.typography.bodyMedium,
            maxLines = 1,
        )
    }
}

/** 胶囊次按钮（浅灰底） */
@Composable
fun BentoSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 44.dp,
) {
    val colors = BentoTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "bentoSecondaryBtnScale",
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .heightIn(min = height)
            .clip(CircleShape)
            .background(colors.surfaceSubtle)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.textPrimary,
            style = BentoTheme.typography.bodyMedium,
            maxLines = 1,
        )
    }
}

/** 卡片内圆角图标容器 */
@Composable
fun BentoIconBox(
    modifier: Modifier = Modifier,
    containerColor: Color = BentoTheme.colors.accentSoft,
    contentColor: Color = BentoTheme.colors.accent,
    size: Dp = 42.dp,
    cornerRadius: Dp = 14.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

/** 统一分组小标题 */
@Composable
fun BentoGroupLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = BentoTheme.colors.textTertiary,
        style = BentoTheme.typography.label,
        modifier = modifier.padding(start = 6.dp, top = 8.dp, bottom = 4.dp),
    )
}

/** 页面顶部标题栏（宋体大标题 + 副标题行 + 右侧操作槽） */
@Composable
fun BentoPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = BentoTheme.colors.textPrimary,
                style = BentoTheme.typography.pageTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Box(Modifier.padding(top = 4.dp)) {
                    subtitle()
                }
            }
        }
        if (trailing != null) {
            Box(Modifier.padding(start = 10.dp)) {
                trailing()
            }
        }
    }
}

/** 轻量圆形图标按钮（用于返回键、刷新键等），自带微缩按压反馈 */
@Composable
fun BentoIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 38.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = BentoTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.92f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "bentoIconBtnScale",
    )
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.42f
            }
            .clip(CircleShape)
            .background(if (pressed) colors.surfaceSubtle else Color.Transparent)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.textPrimary) {
            content()
        }
    }
}
