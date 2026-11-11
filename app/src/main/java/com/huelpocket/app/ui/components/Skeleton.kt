package com.huelpocket.app.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.huelpocket.app.ui.theme.AppMotion
import com.huelpocket.glassui.GlassTheme

/**
 * 骨架块：onSurface 8% 填充，透明度在 0.5 与 1 之间呼吸（不做扫光，省 GPU）。
 * 尺寸由调用方通过 [modifier] 给出。
 */
@Composable
fun SkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = GlassTheme.shapes.tag,
) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(AppMotion.SKELETON_BREATH, easing = AppMotion.Standard),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeletonAlpha",
    )
    Spacer(
        modifier
            .graphicsLayer { this.alpha = alpha }
            .clip(shape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
    )
}

/** 骨架整体的无障碍描述：合并子节点，读屏只念一句「正在加载」 */
private fun Modifier.skeletonSemantics(): Modifier =
    semantics(mergeDescendants = true) { contentDescription = "正在加载" }

/** 骨架 ↔ 真内容的切换：[AppMotion.MEDIUM] 淡入淡出，不硬切 */
fun <S> AnimatedContentTransitionScope<S>.skeletonFadeTransition(): ContentTransform =
    fadeIn(tween(AppMotion.MEDIUM)) togetherWith fadeOut(tween(AppMotion.MEDIUM))

/** 一卡通余额首次加载的骨架 */
@Composable
fun CardBalanceSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .skeletonSemantics()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeletonBlock(Modifier.size(width = 120.dp, height = 14.dp))
        SkeletonBlock(Modifier.size(width = 160.dp, height = 32.dp))
        SkeletonBlock(Modifier.fillMaxWidth(0.6f).height(12.dp))
    }
}

/** 生活页洗衣机列表首次加载的骨架（2 行） */
@Composable
fun WashMachineSkeleton(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().skeletonSemantics()) {
        repeat(2) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkeletonBlock(Modifier.size(40.dp), shape = GlassTheme.shapes.capsule)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkeletonBlock(Modifier.fillMaxWidth(0.5f).height(14.dp))
                    SkeletonBlock(Modifier.fillMaxWidth(0.3f).height(12.dp))
                }
            }
        }
    }
}

/** 课表首次加载的骨架：表头 7 块 + 7 列错落的课程块 */
@Composable
fun ScheduleSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .skeletonSemantics()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(7) {
                SkeletonBlock(Modifier.weight(1f).height(32.dp), shape = GlassTheme.shapes.compact)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(7) { column ->
                Column(Modifier.weight(1f)) {
                    if (column % 2 == 0) {
                        ScheduleSkeletonCell(96)
                        Spacer(Modifier.height(64.dp))
                        ScheduleSkeletonCell(64)
                    } else {
                        Spacer(Modifier.height(96.dp))
                        ScheduleSkeletonCell(64)
                        Spacer(Modifier.height(48.dp))
                        ScheduleSkeletonCell(96)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduleSkeletonCell(heightDp: Int) {
    SkeletonBlock(Modifier.fillMaxWidth().height(heightDp.dp), shape = GlassTheme.shapes.compact)
}
