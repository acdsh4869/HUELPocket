package com.huelpocket.app.ui.components

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.huelpocket.app.reminder.ReminderNotifications
import com.huelpocket.app.ui.today.resolveNowAccentColor
import com.huelpocket.glassui.GlassLevel
import com.huelpocket.glassui.GlassSurface
import com.huelpocket.glassui.GlassTheme
import kotlin.math.cos
import kotlin.math.sin

/**
 * 权限弹窗的两种「拟物场景」——外形轮廓与图标跟着场景走，文案规则也跟着场景走。
 *
 * 只表达"为什么需要这个权限"，不承载任何系统 API：真正申请权限的是
 * [CameraPermissionGate] / [AlarmPermissionGate]，它们保证「点一下就有结果」。
 */
enum class PermissionScene { CAMERA, ALARM }

/** 一个场景在某个权限状态下的四条文案（标题 / 说明 / 取消 / 确认）。 */
internal data class ScenePermissionCopy(
    val title: String,
    val description: String,
    val cancelLabel: String,
    val confirmLabel: String,
)

/**
 * 场景 × 权限状态 → 文案。
 *
 * `permanentlyDenied` = 系统已经不弹授权框了，此时唯一出路是「去设置」，
 * 说明文案也要改成"请在系统设置中…"，否则用户点「去开启」什么都没发生。
 *
 * `notificationOnly` 只对闹钟场景有意义：精准闹钟已给，但通知权限还缺 ——
 * 这时候不该再讲"精准闹钟"，讲的是状态栏提醒。
 */
internal fun resolveScenePermissionCopy(
    scene: PermissionScene,
    permanentlyDenied: Boolean,
    notificationOnly: Boolean = false,
): ScenePermissionCopy = when (scene) {
    PermissionScene.CAMERA -> if (permanentlyDenied) {
        ScenePermissionCopy(
            title = "需要相机权限",
            description = "请在系统设置中开启相机权限",
            cancelLabel = "暂不",
            confirmLabel = "去设置",
        )
    } else {
        ScenePermissionCopy(
            title = "需要相机权限",
            description = "用于图书馆扫码占座/签到与快速扫码洗衣",
            cancelLabel = "暂不",
            confirmLabel = "去开启",
        )
    }

    PermissionScene.ALARM -> when {
        notificationOnly && permanentlyDenied -> ScenePermissionCopy(
            title = "需要通知权限",
            description = "请在系统设置中开启通知权限",
            cancelLabel = "暂不",
            confirmLabel = "去设置",
        )

        notificationOnly -> ScenePermissionCopy(
            title = "需要通知权限",
            description = "用于在状态栏显示计时与响铃提醒",
            cancelLabel = "暂不",
            confirmLabel = "去开启",
        )

        permanentlyDenied -> ScenePermissionCopy(
            title = "需要精准闹钟",
            description = "请在系统设置中允许精准闹钟",
            cancelLabel = "暂不",
            confirmLabel = "去设置",
        )

        else -> ScenePermissionCopy(
            title = "需要精准闹钟",
            description = "确保番茄钟与提示音准时响铃",
            cancelLabel = "暂不",
            confirmLabel = "去开启",
        )
    }
}

/**
 * 弹窗右上角状态圆点是否显示。
 *
 * 只有相机场景（扫码入馆 / 扫码洗衣）用这枚圆点暗示「取景器正在待命」；
 * 闹钟场景右上角保持干净，视觉重点交给表盘与指针本身。
 */
internal fun shouldShowSceneStatusDot(scene: PermissionScene): Boolean =
    scene == PermissionScene.CAMERA

/**
 * 「永久拒绝」判定：问过、系统不再给理由框、当前又没授权 → 只能去设置。
 *
 * 三个条件缺一不可：第一次申请（`askedBefore = false`）时 `shouldShowRationale`
 * 也是 false，但那时系统**还会**弹框，误判成永久拒绝会让用户直接跳设置页。
 */
internal fun isPermissionPermanentlyDenied(
    askedBefore: Boolean,
    shouldShowRationale: Boolean,
    granted: Boolean,
): Boolean = !granted && askedBefore && !shouldShowRationale

/** 点击「开始专注 / 开始提示音 / 长按开番茄钟」时，闹钟链路下一步该做什么。 */
internal enum class AlarmGateAction {
    /** 权限齐了，或者用户本次会话已选择「暂不」——直接跑。 */
    PROCEED,

    /** 缺精准闹钟授权：只能跳系统设置页。 */
    REQUEST_EXACT_ALARM,

    /** 精准闹钟 OK 但通知权限缺：先问 POST_NOTIFICATIONS，拿不到再去设置。 */
    REQUEST_NOTIFICATION_ONLY,
}

/**
 * 闹钟链路的闸门决策（纯函数，可单测）。
 *
 * `skippedThisSession` 放最前面：用户点过「暂不」之后，本次会话不再拦截，
 * 直接放行 —— 降级路径（[ReminderNotifications.scheduleAlarmSafely] 的非精确闹钟）
 * 已经保证不会崩，弹窗反复出现只会让人烦。
 */
internal fun resolveAlarmGateAction(
    hasNotification: Boolean,
    canExactAlarm: Boolean,
    skippedThisSession: Boolean,
): AlarmGateAction = when {
    skippedThisSession -> AlarmGateAction.PROCEED
    !canExactAlarm -> AlarmGateAction.REQUEST_EXACT_ALARM
    !hasNotification -> AlarmGateAction.REQUEST_NOTIFICATION_ONLY
    else -> AlarmGateAction.PROCEED
}

// ── 弹窗本体 ──────────────────────────────────────────────────────────────

/**
 * 场景化权限弹窗（276.dp 迷你液态玻璃卡 + 硬件拟物轮廓）。
 *
 * 轮廓（相机快门/取景器弧顶、闹钟双耳/小脚垫）画在卡片**下面**，外层留出
 * 上下各 10~14.dp 的空间，所以凸出部分永远不会被 Dialog 窗口裁掉。
 *
 * 所有颜色都来自 [MaterialTheme.colorScheme] / [GlassTheme]，主题切换自动跟随。
 */
@Composable
fun ScenePermissionDialog(
    scene: PermissionScene,
    title: String,
    description: String,
    confirmLabel: String,
    cancelLabel: String = "暂不",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        // 柔和遮罩（对齐规范的 ~36% 暗幕，不把底层页面压成死黑）
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.setDimAmount(0.36f)
        }

        val isDark = GlassTheme.isDark
        val primary = MaterialTheme.colorScheme.primary
        val silhouetteTint = primary.copy(alpha = if (isDark) 0.22f else 0.16f)
        val cardTint = MaterialTheme.colorScheme.surfaceContainerHigh
            .copy(alpha = if (isDark) 0.92f else 0.95f)
        val rimColor = GlassTheme.colors.rimLight

        // 入场：0.90 → 1 的轻微回弹 + 180ms 淡入（先淡入后弹，视觉上不会"从硬边里蹦出来"）
        val scale = remember { Animatable(0.90f) }
        val fade = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            scale.animateTo(targetValue = 1f, animationSpec = spring(dampingRatio = 0.78f))
        }
        LaunchedEffect(Unit) {
            fade.animateTo(targetValue = 1f, animationSpec = tween(durationMillis = 180))
        }

        Box(
            modifier = Modifier
                // 留足四周余量：闹钟双耳旋转 28° 顶部会探出约 17.5dp，同时给玻璃阴影留呼吸边
                .padding(top = 22.dp, bottom = 14.dp, start = 12.dp, end = 12.dp)
                .width(276.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    alpha = fade.value
                },
        ) {
            when (scene) {
                PermissionScene.CAMERA -> CameraSilhouette(silhouetteTint, cardTint, rimColor)
                PermissionScene.ALARM -> AlarmSilhouette(silhouetteTint, cardTint, rimColor)
            }

            // 卡片本体在轮廓之后绘制 → 轮廓被压在下面，只露出凸出去的那一截
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                level = GlassLevel.Overlay,
                tint = cardTint,
                shadow = true,
            ) {
                Box(Modifier.fillMaxWidth()) {
                    // 状态圆点只在相机场景出现；颜色复用首页时间轴「现在」节点的对撞强调色，
                    // 随深浅主题与 12 套配色自动适配（不写死色值）。
                    if (shouldShowSceneStatusDot(scene)) {
                        val tertiary = MaterialTheme.colorScheme.tertiary
                        val surface = MaterialTheme.colorScheme.surface
                        val indicatorColor = remember(primary, tertiary, surface) {
                            resolveNowAccentColor(primary = primary, tertiary = tertiary, surface = surface)
                        }
                        Canvas(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 16.dp, end = 16.dp)
                                .size(13.dp),
                        ) {
                            drawCircle(
                                color = indicatorColor.copy(alpha = 0.25f),
                                radius = 6.5.dp.toPx(),
                            )
                            drawCircle(color = indicatorColor, radius = 3.dp.toPx())
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 22.dp, start = 20.dp, end = 20.dp, bottom = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(primary.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            SceneGlyph(
                                scene = scene,
                                color = primary,
                                // 闹钟表盘细节更多（刻度 / 双针 / 轴心），给稍大的画布才不糊
                                modifier = Modifier.size(
                                    if (scene == PermissionScene.ALARM) 26.dp else 24.dp,
                                ),
                            )
                        }

                        Spacer(Modifier.height(14.dp))

                        Text(
                            text = title,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(Modifier.height(6.dp))

                        Text(
                            text = description,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(Modifier.height(20.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DialogPill(
                                label = cancelLabel,
                                container = if (isDark) {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f)
                                } else {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                                },
                                content = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                                onClick = onDismiss,
                            )
                            DialogPill(
                                label = confirmLabel,
                                container = MaterialTheme.colorScheme.primary,
                                content = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.weight(1f),
                                onClick = onConfirm,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 相机轮廓：左侧快门微凸 + 中央取景器弧顶。 */
@Composable
private fun BoxScope.CameraSilhouette(silhouetteTint: Color, cardTint: Color, rimColor: Color) {
    Silhouette(
        width = 32.dp,
        height = 7.dp,
        shape = RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp),
        brush = Brush.verticalGradient(listOf(silhouetteTint, cardTint)),
        rimColor = rimColor,
        alignment = Alignment.TopStart,
        offsetX = 28.dp,
        offsetY = (-6).dp,
    )
    Silhouette(
        width = 84.dp,
        height = 11.dp,
        shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
        brush = Brush.verticalGradient(listOf(silhouetteTint, cardTint)),
        rimColor = rimColor,
        alignment = Alignment.TopCenter,
        offsetX = 0.dp,
        offsetY = (-10).dp,
    )
}

/** 闹钟轮廓：顶部对称双耳（±28°）+ 底部对称小脚垫（∓14°）。 */
@Composable
private fun BoxScope.AlarmSilhouette(silhouetteTint: Color, cardTint: Color, rimColor: Color) {
    val earShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = 4.dp,
        bottomEnd = 4.dp,
    )
    val footShape = RoundedCornerShape(
        topStart = 2.dp,
        topEnd = 2.dp,
        bottomStart = 8.dp,
        bottomEnd = 8.dp,
    )
    Silhouette(
        width = 44.dp,
        height = 14.dp,
        shape = earShape,
        brush = Brush.verticalGradient(listOf(silhouetteTint, cardTint)),
        rimColor = rimColor,
        alignment = Alignment.TopStart,
        offsetX = 16.dp,
        offsetY = (-8).dp,
        rotation = -28f,
    )
    Silhouette(
        width = 44.dp,
        height = 14.dp,
        shape = earShape,
        brush = Brush.verticalGradient(listOf(silhouetteTint, cardTint)),
        rimColor = rimColor,
        alignment = Alignment.TopEnd,
        offsetX = (-16).dp,
        offsetY = (-8).dp,
        rotation = 28f,
    )
    Silhouette(
        width = 20.dp,
        height = 6.dp,
        shape = footShape,
        brush = Brush.verticalGradient(listOf(cardTint, silhouetteTint)),
        rimColor = rimColor,
        alignment = Alignment.BottomStart,
        offsetX = 34.dp,
        offsetY = 5.dp,
        rotation = 14f,
    )
    Silhouette(
        width = 20.dp,
        height = 6.dp,
        shape = footShape,
        brush = Brush.verticalGradient(listOf(cardTint, silhouetteTint)),
        rimColor = rimColor,
        alignment = Alignment.BottomEnd,
        offsetX = (-34).dp,
        offsetY = 5.dp,
        rotation = -14f,
    )
}

/** 一块拟物轮廓：渐变底 + 1.dp 描边，对齐到卡片边缘后整体位移/旋转。 */
@Composable
private fun BoxScope.Silhouette(
    width: Dp,
    height: Dp,
    shape: Shape,
    brush: Brush,
    rimColor: Color,
    alignment: Alignment,
    offsetX: Dp,
    offsetY: Dp,
    rotation: Float = 0f,
) {
    Box(
        modifier = Modifier
            .align(alignment)
            .offset(x = offsetX, y = offsetY)
            .size(width = width, height = height)
            .graphicsLayer { rotationZ = rotation }
            .clip(shape)
            .background(brush, shape)
            .border(1.dp, rimColor, shape),
    )
}

/** 24.dp 线性场景图标（1.9.dp 圆头描边），路径与 HTML 规范里的 SVG 1:1 对应。 */
@Composable
private fun SceneGlyph(scene: PermissionScene, color: Color, modifier: Modifier = Modifier) {
    // 只有闹钟场景跑极轻柔的指针微动；相机场景不启动任何无限动画（省电、省重组）。
    val swayDeg = if (scene == PermissionScene.ALARM) {
        val transition = rememberInfiniteTransition(label = "alarmHandSway")
        val sway by transition.animateFloat(
            initialValue = -5f,
            targetValue = 5f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "alarmHandSwayDegrees",
        )
        sway
    } else {
        0f
    }

    Canvas(modifier) {
        val s = size.minDimension / 24f
        val stroke = Stroke(
            width = 1.9.dp.toPx() / s.coerceAtLeast(0.01f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        withTransform({ scale(s, s, pivot = Offset.Zero) }) {
            when (scene) {
                PermissionScene.CAMERA -> {
                    // M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2z
                    val body = Path().apply {
                        moveTo(23f, 19f)
                        arcTo(Rect(19f, 17f, 23f, 21f), 0f, 90f, false)
                        lineTo(3f, 21f)
                        arcTo(Rect(1f, 17f, 5f, 21f), 90f, 90f, false)
                        lineTo(1f, 8f)
                        arcTo(Rect(1f, 6f, 5f, 10f), 180f, 90f, false)
                        lineTo(7f, 6f)
                        lineTo(9f, 3f)
                        lineTo(15f, 3f)
                        lineTo(17f, 6f)
                        lineTo(21f, 6f)
                        arcTo(Rect(19f, 6f, 23f, 10f), 270f, 90f, false)
                        close()
                    }
                    drawPath(body, color, style = stroke)
                    drawCircle(color, radius = 4f, center = Offset(12f, 13f), style = stroke)
                }

                PermissionScene.ALARM -> AlarmGlyph(color = color, stroke = stroke, swayDeg = swayDeg)
            }
        }
    }
}

/**
 * 闹钟表盘：圆圈 + 12/3/6/9 微刻度 + 双铃锤 + 双小脚 + 时/分针 + 轴心。
 *
 * 全部颜色都来自传入的 [color]（含 alpha），不写死任何色值。
 * 坐标系固定为 24f×24f，外层 Canvas 负责缩放。
 */
private fun DrawScope.AlarmGlyph(color: Color, stroke: Stroke, swayDeg: Float) {
    val center = Offset(12f, 13f)
    val tickColor = color.copy(alpha = 0.52f)

    // 表盘圆圈：细净圆润描边
    drawCircle(color, radius = 7.6f, center = center, style = stroke)

    // 12 / 3 / 6 / 9 四个方向精致微刻度（位于表盘圆环内缘，避免被外圈描边遮挡）
    val tickOuter = 6.35f
    val tickInner = 5.25f
    listOf(0f, 90f, 180f, 270f).forEach { degrees ->
        val rad = Math.toRadians(degrees.toDouble())
        val cosRad = cos(rad).toFloat()
        val sinRad = sin(rad).toFloat()
        val outer = Offset(center.x + cosRad * tickOuter, center.y + sinRad * tickOuter)
        val inner = Offset(
            center.x + cosRad * tickInner,
            center.y + sinRad * tickInner,
        )
        drawLine(
            color = tickColor,
            start = inner,
            end = outer,
            strokeWidth = stroke.width * 0.48f,
            cap = StrokeCap.Round,
        )
    }

    // 双铃锤：左上 / 右上精致短斜线
    drawLine(
        color = color,
        start = Offset(5.4f, 3.4f),
        end = Offset(2.6f, 6.0f),
        strokeWidth = stroke.width,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(18.6f, 3.4f),
        end = Offset(21.4f, 6.0f),
        strokeWidth = stroke.width,
        cap = StrokeCap.Round,
    )

    // 底部极细双小脚短线
    drawLine(
        color = color,
        start = Offset(7.4f, 19.4f),
        end = Offset(5.6f, 21.6f),
        strokeWidth = stroke.width * 0.75f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(16.6f, 19.4f),
        end = Offset(18.4f, 21.6f),
        strokeWidth = stroke.width * 0.75f,
        cap = StrokeCap.Round,
    )

    // 时针：较短略粗，指向约 10 点方向（-145°）
    val hourRad = Math.toRadians(-145.0)
    drawLine(
        color = color,
        start = center,
        end = Offset(
            center.x + cos(hourRad).toFloat() * 3.5f,
            center.y + sin(hourRad).toFloat() * 3.5f,
        ),
        strokeWidth = stroke.width * 1.1f,
        cap = StrokeCap.Round,
    )

    // 分针：较长偏细，指向约 2 点方向（-35° + 微动）
    val minuteRad = Math.toRadians((-35f + swayDeg).toDouble())
    drawLine(
        color = color,
        start = center,
        end = Offset(
            center.x + cos(minuteRad).toFloat() * 5.1f,
            center.y + sin(minuteRad).toFloat() * 5.1f,
        ),
        strokeWidth = stroke.width * 0.8f,
        cap = StrokeCap.Round,
    )

    // 中心轴心实心小圆点，衔接两针
    drawCircle(color = color, radius = 1.15f, center = center)
}

/** 等宽胶囊按钮：按压 0.96 回弹，与首页 Bento 卡的手感一致。 */
@Composable
private fun DialogPill(
    label: String,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "scenePermissionPillScale",
    )
    Box(
        modifier = modifier
            .height(40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(container)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
        )
    }
}

// ── 原地权限闸门 ──────────────────────────────────────────────────────────

/**
 * 相机权限闸门：调用方只管 `gate.requestOrRun()`，剩下的（已授权直接跑 / 弹窗 / 去设置）
 * 全在这里闭环。授权成功后**一定**回到调用方给的 `onGranted`，不会停在半路。
 */
class CameraPermissionGate(val requestOrRun: () -> Unit)

/**
 * 相机闸门的记忆化实现。
 *
 * `camera_asked` 落 SharedPreferences 的原因：`shouldShowRequestPermissionRationale`
 * 只在「问过一次且被拒」后才可能为 false，但进程重启后 Activity 重建、我们自己的
 * 记录也跟着没了 —— 不落盘就会把"永久拒绝"误判成"首次申请"，弹出一个点了没反应的
 * 「去开启」。这里用一次很小的持久化把误判率压到零。
 */
@Composable
fun rememberCameraPermissionGate(onGranted: () -> Unit): CameraPermissionGate {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val prefs = remember(context) {
        context.getSharedPreferences(SCENE_PERM_PREFS, Context.MODE_PRIVATE)
    }
    val latestOnGranted by rememberUpdatedState(onGranted)

    var askedBefore by remember { mutableStateOf(prefs.getBoolean(KEY_CAMERA_ASKED, false)) }
    var showDialog by remember { mutableStateOf(false) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    var awaitingSettings by remember { mutableStateOf(false) }

    fun cameraGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    fun rationale(): Boolean = activity?.let {
        ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
    } ?: false

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            showDialog = false
            permanentlyDenied = false
            latestOnGranted()
        } else {
            // 刚问完仍然被拒：此时 rationale 为 false 就说明系统不再给框了
            permanentlyDenied = isPermissionPermanentlyDenied(
                askedBefore = true,
                shouldShowRationale = rationale(),
                granted = false,
            )
            showDialog = true
        }
    }

    // 从系统设置页返回：给过就直接跑，没给就切到「去设置」文案（用户还能点「暂不」继续）
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!awaitingSettings) return@LifecycleEventEffect
        awaitingSettings = false
        if (cameraGranted()) {
            showDialog = false
            permanentlyDenied = false
            latestOnGranted()
        } else {
            permanentlyDenied = true
        }
    }

    val requestOrRun: () -> Unit = {
        if (cameraGranted()) {
            showDialog = false
            latestOnGranted()
        } else {
            permanentlyDenied = isPermissionPermanentlyDenied(
                askedBefore = askedBefore,
                shouldShowRationale = rationale(),
                granted = false,
            )
            showDialog = true
        }
    }

    if (showDialog) {
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.CAMERA,
            permanentlyDenied = permanentlyDenied,
        )
        ScenePermissionDialog(
            scene = PermissionScene.CAMERA,
            title = copy.title,
            description = copy.description,
            confirmLabel = copy.confirmLabel,
            cancelLabel = copy.cancelLabel,
            onDismiss = { showDialog = false },
            onConfirm = {
                if (!permanentlyDenied) {
                    showDialog = false
                    askedBefore = true
                    prefs.edit().putBoolean(KEY_CAMERA_ASKED, true).apply()
                    runCatching { launcher.launch(Manifest.permission.CAMERA) }
                } else {
                    awaitingSettings = true
                    runCatching {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null),
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            },
        )
    }

    val latestRequestOrRun = rememberUpdatedState(requestOrRun)
    return remember { CameraPermissionGate { latestRequestOrRun.value() } }
}

/**
 * 闹钟/通知权限闸门：`gate.runWithPermission { ... }` 里的动作要么立刻跑，
 * 要么在用户处理完权限（或选择「暂不」）后跑 —— 调用方永远不用自己判断权限。
 */
class AlarmPermissionGate(val runWithPermission: (onProceed: () -> Unit) -> Unit)

/**
 * 闹钟闸门的记忆化实现。
 *
 * 三个刻意的设计：
 * 1. `skippedThisSession` 只在内存里：点过「暂不」本次会话不再打扰，重启 App 才重新提示；
 * 2. 「暂不」**照样执行**动作 —— 非精确闹钟降级路径不会崩，卡住用户才是更差的结果；
 * 3. 精准闹钟第一次显示「去开启」、从设置页空手回来才变「去设置」（`exactAlarmAskedOnce`），
 *    因为系统那个页面没有"拒绝"的概念，只能靠"去过一次"来推断。
 */
@Composable
fun rememberAlarmPermissionGate(): AlarmPermissionGate {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val prefs = remember(context) {
        context.getSharedPreferences(SCENE_PERM_PREFS, Context.MODE_PRIVATE)
    }

    var showDialogState by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var activeAction by remember { mutableStateOf<AlarmGateAction?>(null) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    var awaitingSettings by remember { mutableStateOf(false) }
    var skippedThisSession by remember { mutableStateOf(false) }
    var exactAlarmAskedOnce by remember { mutableStateOf(false) }

    fun notificationRationale(): Boolean = activity?.let {
        ActivityCompat.shouldShowRequestPermissionRationale(
            it,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    } ?: false

    fun notifGranted(): Boolean = ReminderNotifications.hasNotificationPermission(context)

    fun exactGranted(): Boolean = ReminderNotifications.canScheduleExactAlarms(context)

    /** 通知权限：33 以下没有运行时权限，缺了只能是"系统设置里关掉了" → 按永久拒绝处理。 */
    fun notificationPermanentlyDenied(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return isPermissionPermanentlyDenied(
            askedBefore = prefs.getBoolean(KEY_NOTIF_ASKED, false),
            shouldShowRationale = notificationRationale(),
            granted = false,
        )
    }

    fun openAppNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(intent) }.isSuccess
        if (!ok) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    fun openExactAlarmSettings() {
        val intent = ReminderNotifications.exactAlarmSettingsIntent(context)
        val ok = intent != null &&
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!ok) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            showDialogState = false
            activeAction = null
            permanentlyDenied = false
            val action = pendingAction
            pendingAction = null
            action?.invoke()
        } else {
            // 被拒后保留弹窗：文案切到「去设置」，用户还有第二条路
            permanentlyDenied = isPermissionPermanentlyDenied(
                askedBefore = true,
                shouldShowRationale = notificationRationale(),
                granted = false,
            )
        }
    }

    // 从系统设置页返回：补齐了就放行，没补齐就切「去设置」文案（仍然允许「暂不」继续）
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!awaitingSettings) return@LifecycleEventEffect
        awaitingSettings = false
        val action = activeAction ?: return@LifecycleEventEffect
        when {
            action == AlarmGateAction.REQUEST_EXACT_ALARM && exactGranted() -> {
                if (notifGranted()) {
                    showDialogState = false
                    activeAction = null
                    permanentlyDenied = false
                    val next = pendingAction
                    pendingAction = null
                    next?.invoke()
                } else {
                    // 精准闹钟已补齐，顺滑切到通知权限引导，避免仍停在「精准闹钟」文案里
                    activeAction = AlarmGateAction.REQUEST_NOTIFICATION_ONLY
                    permanentlyDenied = notificationPermanentlyDenied()
                }
            }

            action == AlarmGateAction.REQUEST_NOTIFICATION_ONLY && notifGranted() -> {
                showDialogState = false
                activeAction = null
                permanentlyDenied = false
                val next = pendingAction
                pendingAction = null
                next?.invoke()
            }

            action == AlarmGateAction.PROCEED -> {
                showDialogState = false
                activeAction = null
                permanentlyDenied = false
                val next = pendingAction
                pendingAction = null
                next?.invoke()
            }

            else -> {
                permanentlyDenied = true
            }
        }
    }

    val runWithPermission: (() -> Unit) -> Unit = { onProceed ->
        val action = resolveAlarmGateAction(
            hasNotification = notifGranted(),
            canExactAlarm = exactGranted(),
            skippedThisSession = skippedThisSession,
        )
        if (action == AlarmGateAction.PROCEED) {
            onProceed()
        } else {
            pendingAction = onProceed
            activeAction = action
            permanentlyDenied = when (action) {
                AlarmGateAction.REQUEST_NOTIFICATION_ONLY -> notificationPermanentlyDenied()
                AlarmGateAction.REQUEST_EXACT_ALARM -> exactAlarmAskedOnce
                AlarmGateAction.PROCEED -> false
            }
            showDialogState = true
        }
    }

    if (showDialogState) {
        val action = activeAction ?: AlarmGateAction.REQUEST_EXACT_ALARM
        val notificationOnly = action == AlarmGateAction.REQUEST_NOTIFICATION_ONLY
        val copy = resolveScenePermissionCopy(
            scene = PermissionScene.ALARM,
            permanentlyDenied = permanentlyDenied,
            notificationOnly = notificationOnly,
        )
        ScenePermissionDialog(
            scene = PermissionScene.ALARM,
            title = copy.title,
            description = copy.description,
            confirmLabel = copy.confirmLabel,
            cancelLabel = copy.cancelLabel,
            onDismiss = {
                // 「暂不」= 本次会话不再问，但动作照跑（降级闹钟由调用方兜底）
                skippedThisSession = true
                showDialogState = false
                activeAction = null
                val action2 = pendingAction
                pendingAction = null
                action2?.invoke()
            },
            onConfirm = {
                when (action) {
                    AlarmGateAction.REQUEST_EXACT_ALARM -> {
                        exactAlarmAskedOnce = true
                        awaitingSettings = true
                        openExactAlarmSettings()
                    }

                    AlarmGateAction.REQUEST_NOTIFICATION_ONLY -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !permanentlyDenied) {
                            prefs.edit().putBoolean(KEY_NOTIF_ASKED, true).apply()
                            runCatching { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        } else {
                            awaitingSettings = true
                            openAppNotificationSettings()
                        }
                    }

                    AlarmGateAction.PROCEED -> {
                        showDialogState = false
                        activeAction = null
                        val action2 = pendingAction
                        pendingAction = null
                        action2?.invoke()
                    }
                }
            },
        )
    }

    val latestRunWithPermission = rememberUpdatedState(runWithPermission)
    return remember { AlarmPermissionGate { proceed -> latestRunWithPermission.value(proceed) } }
}

private const val SCENE_PERM_PREFS = "scene_perm_flags"
private const val KEY_CAMERA_ASKED = "camera_asked"
private const val KEY_NOTIF_ASKED = "notif_asked"

/** 安全地把任意 [Context] 解包成 [Activity]（Compose 里拿到的常常是 ContextWrapper）。 */
internal fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return ctx as? Activity
}
