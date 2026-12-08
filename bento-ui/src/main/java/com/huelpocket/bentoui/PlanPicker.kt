package com.huelpocket.bentoui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class PlanOption(
    val title: String,
    val subtitle: String = "",
)

/**
 * 方案卡片选框环（复刻 `guanmo-ai/ui-moments` `#plan-picker`）。
 *
 * 选中时，一根带右上角 `✓` 圆形角标的主题色选框环以弹簧曲线滑移至目标卡片，
 * 并伴随横向撑开/纵向压扁的挤压回弹（squash-bounce），彻底替代拥挤的 M3 分段按钮。
 */
@Composable
fun PlanPicker(
    options: List<PlanOption>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    itemHeight: Dp = 62.dp,
    gap: Dp = 7.dp,
) {
    if (options.isEmpty()) return
    val colors = BentoTheme.colors
    val view = LocalView.current
    val density = LocalDensity.current
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex)

    val animatedIndex by animateFloatAsState(
        targetValue = safeIndex.toFloat(),
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "planPickerIdx",
    )

    // 切换时播放一次挤压回弹（首帧不播放，防首屏乱跳）
    val squash = remember { Animatable(0f) }
    val prevIdx = remember { intArrayOf(safeIndex) }
    LaunchedEffect(safeIndex) {
        if (prevIdx[0] != safeIndex) {
            prevIdx[0] = safeIndex
            squash.snapTo(0f)
            squash.animateTo(1f, tween(150))
            squash.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium))
        }
    }

    val cardShape = RoundedCornerShape(15.dp)

    // 顶部/右侧留 7dp/6dp 余白，确保最右卡片的悬浮 ✓ 角标永不被裁切
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 7.dp, end = 6.dp),
    ) {
        val count = options.size
        val slotWidthDp = (maxWidth - gap * (count - 1)) / count
        val stepPx = with(density) { (slotWidthDp + gap).toPx() }

        // 1. 底层卡片行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(itemHeight),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            options.forEachIndexed { idx, opt ->
                val isSelected = idx == safeIndex
                val titleColor by animateColorAsState(
                    targetValue = if (isSelected) colors.accent else colors.textPrimary,
                    animationSpec = tween(180),
                    label = "planTitle$idx",
                )
                val subColor by animateColorAsState(
                    targetValue = if (isSelected) colors.accent.copy(alpha = 0.85f) else colors.textTertiary,
                    animationSpec = tween(180),
                    label = "planSub$idx",
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(cardShape)
                        .background(colors.surfaceSubtle, cardShape)
                        .border(1.dp, colors.borderHairline, cardShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.RadioButton,
                            onClick = {
                                if (idx != safeIndex) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onSelected(idx)
                                }
                            },
                        )
                        .semantics(mergeDescendants = true) {
                            role = Role.RadioButton
                            selected = isSelected
                        }
                        .padding(horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = opt.title,
                        color = titleColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (opt.subtitle.isNotBlank()) {
                        Text(
                            text = opt.subtitle,
                            color = subColor,
                            style = BentoTheme.typography.tabularCaption.copy(
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 2. 顶层弹簧滑移选框环 + 右上角 ✓ 圆形角标
        Box(
            modifier = Modifier
                .width(slotWidthDp)
                .height(itemHeight)
                .graphicsLayer {
                    translationX = animatedIndex * stepPx
                    scaleX = 1f + squash.value * 0.075f
                    scaleY = 1f - squash.value * 0.065f
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.accentSoft, cardShape)
                    .border(2.dp, colors.accent, cardShape),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 5.dp, y = (-6).dp)
                    .size(18.dp)
                    .shadow(3.dp, CircleShape)
                    .clip(CircleShape)
                    .background(colors.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
    }
}
