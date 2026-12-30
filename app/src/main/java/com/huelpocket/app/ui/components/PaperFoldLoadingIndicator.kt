package com.huelpocket.app.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Three-leaf 3D book-page fold loading indicator.
 *
 * Adapted for Jetpack Compose from "Paper Fold · UI Moments":
 * Original by UI Moments · MIT (Copyright (c) 2026 guanmo-ai)
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files to deal in the Software
 * without restriction under MIT terms.
 */

private val PaperLeafEasing = CubicBezierEasing(0.58f, 0.03f, 0.24f, 0.99f)
private val LeafShape = RoundedCornerShape(
    topStartPercent = 8,
    topEndPercent = 18,
    bottomEndPercent = 16,
    bottomStartPercent = 9,
)

private data class LeafPose(
    val translateXFrac: Float,
    val translateYFrac: Float,
    val rotationZ: Float,
    val rotationY: Float,
)

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private fun evaluateLeafPose(phase: Float, shift: Float): LeafPose {
    val p = ((phase % 1f) + 1f) % 1f
    val restX = 0.18f
    val peakX = 0.22f
    val peakY = shift * 1.55f - 0.12f
    return when {
        p < 0.15f || p >= 0.90f -> LeafPose(restX, shift, -38f, 0f)
        p < 0.49f -> {
            val t = PaperLeafEasing.transform((p - 0.15f) / 0.34f)
            LeafPose(
                translateXFrac = lerpFloat(restX, peakX, t),
                translateYFrac = lerpFloat(shift, peakY, t),
                rotationZ = lerpFloat(-38f, -52f, t),
                rotationY = lerpFloat(0f, -68f, t),
            )
        }
        p < 0.72f -> {
            val t = PaperLeafEasing.transform((p - 0.49f) / 0.23f)
            LeafPose(
                translateXFrac = lerpFloat(peakX, restX, t),
                translateYFrac = lerpFloat(peakY, shift, t),
                rotationZ = lerpFloat(-52f, -34f, t),
                rotationY = lerpFloat(-68f, 8f, t),
            )
        }
        else -> {
            val t = PaperLeafEasing.transform((p - 0.72f) / 0.18f)
            LeafPose(
                translateXFrac = restX,
                translateYFrac = shift,
                rotationZ = lerpFloat(-34f, -38f, t),
                rotationY = lerpFloat(8f, 0f, t),
            )
        }
    }
}

/**
 * 三叶书页翻折加载动效：直接取用当前主题 [color]，用于全页及异步加载居中提示。
 */
@Composable
fun PaperFoldLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val transition = rememberInfiniteTransition(label = "paperFoldLoader")
    val progress = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "paperFoldProgress",
    )

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "加载中" },
        contentAlignment = Alignment.Center,
    ) {
        val leafWidth = size * 0.55f
        val leafHeight = size * 0.65f

        PaperFoldLeaf(
            progressProvider = { progress.value },
            phaseLead = 0.0125f,
            shift = 0.14f,
            inkAlpha = 0.20f,
            color = color,
            leafWidth = leafWidth,
            leafHeight = leafHeight,
            isFront = false,
        )
        PaperFoldLeaf(
            progressProvider = { progress.value },
            phaseLead = 0.065f,
            shift = 0f,
            inkAlpha = 0.37f,
            color = color,
            leafWidth = leafWidth,
            leafHeight = leafHeight,
            isFront = false,
        )
        PaperFoldLeaf(
            progressProvider = { progress.value },
            phaseLead = 0.13f,
            shift = -0.14f,
            inkAlpha = 0.67f,
            color = color,
            leafWidth = leafWidth,
            leafHeight = leafHeight,
            isFront = true,
        )
    }
}

@Composable
private fun PaperFoldLeaf(
    progressProvider: () -> Float,
    phaseLead: Float,
    shift: Float,
    inkAlpha: Float,
    color: Color,
    leafWidth: Dp,
    leafHeight: Dp,
    isFront: Boolean,
) {
    Box(
        modifier = Modifier
            .size(width = leafWidth, height = leafHeight)
            .graphicsLayer {
                val pose = evaluateLeafPose(progressProvider() + phaseLead, shift)
                transformOrigin = TransformOrigin(0.08f, 0.88f)
                cameraDistance = 10f * density
                translationX = size.width * pose.translateXFrac
                translationY = size.height * pose.translateYFrac
                rotationZ = pose.rotationZ
                rotationY = pose.rotationY
            }
            .background(color = color.copy(alpha = inkAlpha), shape = LeafShape)
            .border(width = 1.dp, color = color, shape = LeafShape)
            .then(
                if (isFront) {
                    Modifier.drawBehind {
                        val lineColor = color.copy(alpha = 0.55f)
                        val strokePx = 1.dp.toPx()
                        val left = size.width * 0.20f
                        val right = size.width * 0.80f
                        val topY = size.height * 0.16f
                        val bottomY = size.height * 0.34f
                        drawLine(lineColor, Offset(left, topY), Offset(right, topY), strokePx)
                        drawLine(lineColor, Offset(left, bottomY), Offset(right, bottomY), strokePx)
                    }
                } else {
                    Modifier
                },
            ),
    )
}
