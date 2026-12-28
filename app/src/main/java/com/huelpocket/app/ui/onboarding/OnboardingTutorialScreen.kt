package com.huelpocket.app.ui.onboarding

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.app.data.prefs.ColorPalette
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.theme.rememberAppColorScheme
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 新手引导持久化标记：仅在全新设备首次安装同意用户须知后自动展示一次；
 * 老用户覆盖升级不打扰，随时可在「设置 → 使用指南」重看。
 */
object OnboardingPrefs {
    private const val PREFS = "onboarding_tutorial"
    private const val KEY_COMPLETED = "tutorial_completed_v1"

    fun isCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_COMPLETED, false)

    fun markCompleted(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_COMPLETED, true).apply()
    }
}

private data class GuideRow(
    val icon: ImageVector,
    val title: String,
    val desc: String,
)

private data class GuideSlide(
    val eyebrow: String,
    val title: String,
    val rows: List<GuideRow>,
)

private val GUIDE_SLIDES = listOf(
    GuideSlide(
        eyebrow = "SCHEDULE",
        title = "自由调课，同步不覆盖",
        rows = listOf(
            GuideRow(
                icon = Icons.Outlined.Sync,
                title = "教务一键同步与自动续登",
                desc = "在「设置 → 教务账号」登录，自动拉取本学期完整课表与成绩。",
            ),
            GuideRow(
                icon = Icons.Outlined.Edit,
                title = "点课即可调课、停课与备注",
                desc = "所有手动调整独立存储，重新同步教务不会被覆盖。",
            ),
            GuideRow(
                icon = Icons.Outlined.CalendarMonth,
                title = "日周视图切换与导出日历",
                desc = "支持按天查看或整周总览，也可导出 .ics 进系统日历。",
            ),
        ),
    ),
    GuideSlide(
        eyebrow = "FOCUS & TEMPO",
        title = "专注计时，随机轻响记忆",
        rows = listOf(
            GuideRow(
                icon = Icons.Outlined.Schedule,
                title = "番茄钟与独立随机提示音",
                desc = "均支持息屏后台发声；每隔几分钟轻响一声，闭眼 10 秒巩固记忆。",
            ),
            GuideRow(
                icon = Icons.Outlined.LocalOffer,
                title = "关联课表标签与手动补录",
                desc = "可直接从课表选科目当标签，忘开计时器随时补录时长。",
            ),
            GuideRow(
                icon = Icons.Outlined.NightsStay,
                title = "凌晨 4 点跨天统计",
                desc = "熬夜学到凌晨 1 点仍计入前一天晚上，贴合真实学习作息。",
            ),
        ),
    ),
    GuideSlide(
        eyebrow = "REMINDERS",
        title = "课前准点醒，不再漏课",
        rows = listOf(
            GuideRow(
                icon = Icons.Outlined.NotificationsActive,
                title = "在「设置 → 课表显示」开启",
                desc = "支持自定义提前提醒分钟数，系统自动预排未来 5 档课程闹钟。",
            ),
            GuideRow(
                icon = Icons.Outlined.BatteryChargingFull,
                title = "2 步防国产手机杀后台",
                desc = "允许通知与精确闹钟，并在电池管理设为「无限制 / 允许后台高耗电」。",
            ),
            GuideRow(
                icon = Icons.Outlined.VerifiedUser,
                title = "重启与升级自动重排",
                desc = "手机重启或覆盖安装新版本后自动恢复所有提醒，无需重设。",
            ),
        ),
    ),
    GuideSlide(
        eyebrow = "WEBDAV SYNC",
        title = "一次配置，自动同步网盘",
        rows = listOf(
            GuideRow(
                icon = Icons.Outlined.Key,
                title = "坚果云客户端 2 步生成应用密码",
                desc = "装坚果云客户端 →「设置 → 第三方应用管理」添加应用；配完可卸载客户端，也支持 InfiniCLOUD / NAS。",
            ),
            GuideRow(
                icon = Icons.Outlined.CloudUpload,
                title = "全自动上传与多端无损合并",
                desc = "在「设置 → 学习记录备份」绑定一次，之后静默备份、断网自动补传。",
            ),
            GuideRow(
                icon = Icons.Outlined.Description,
                title = "本地 JSON 离线兜底",
                desc = "不配网盘也能导出 .json 存微信收藏，换机导入自动去重。",
            ),
        ),
    ),
)

/**
 * 4 页全屏新手引导（Apple / Linear 杂志级无框细线排版 + 4 套软件内置主题色 + 立体微动效舞台 + 弹性胶囊指示器）。
 */
@Composable
fun OnboardingTutorialScreen(
    initialPage: Int = 0,
    isReplay: Boolean = false,
    onFinish: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.5f

    // 4 页分别采用软件内置 4 套精选主题色（拿铁棕 / 海盐青 / 北欧霜蓝 / 紫罗兰），深浅色全自动精校
    val accent0 = rememberAppColorScheme(ColorPalette.MOCHA_BROWN, isDark).primary
    val accent1 = rememberAppColorScheme(ColorPalette.TEAL, isDark).primary
    val accent2 = rememberAppColorScheme(ColorPalette.NORD_BLUE, isDark).primary
    val accent3 = rememberAppColorScheme(ColorPalette.PURPLE, isDark).primary
    val pageAccents = listOf(accent0, accent1, accent2, accent3)

    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, GUIDE_SLIDES.lastIndex),
        pageCount = { GUIDE_SLIDES.size },
    )
    val scope = rememberCoroutineScope()

    val currentAccent by animateColorAsState(
        targetValue = pageAccents[pagerState.currentPage],
        animationSpec = tween(420),
        label = "onboardingAccent",
    )

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = cs.surface,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 顶部随页缓变的柔和氛围色晕
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                currentAccent.copy(alpha = if (isDark) 0.18f else 0.11f),
                                currentAccent.copy(alpha = if (isDark) 0.05f else 0.03f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // ── 顶部栏：极简品牌点标 + 胶囊关闭/跳过按钮 ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UiTokens.Spacing.Xl, vertical = UiTokens.Spacing.Md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(currentAccent),
                        )
                        Text(
                            text = "HUELPocket",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.2).sp,
                            color = cs.onSurface.copy(alpha = 0.8f),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                            .background(cs.surfaceVariant.copy(alpha = 0.72f))
                            .border(
                                width = 1.dp,
                                color = cs.outlineVariant.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(UiTokens.Radius.Pill),
                            )
                            .clickable(role = Role.Button, onClick = onFinish)
                            .padding(horizontal = 15.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (isReplay) "关闭" else "跳过",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                // ── 横向滑动舞台 + 错峰视差要点区 ──
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) { page ->
                    val slide = GUIDE_SLIDES[page]
                    val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                    val absOffset = abs(pageOffset).coerceIn(0f, 1f)
                    val slideAccent = pageAccents[page]

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = UiTokens.Spacing.Xl),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        // 雕塑感动态舞台（带内部聚光径向柔光 + 精致描边）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(246.dp)
                                .graphicsLayer {
                                    val s = 1f - absOffset * 0.055f
                                    scaleX = s
                                    scaleY = s
                                    alpha = 1f - absOffset * 0.45f
                                }
                                .clip(RoundedCornerShape(UiTokens.Radius.CardOuter))
                                .background(cs.surfaceVariant.copy(alpha = if (isDark) 0.36f else 0.46f))
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            slideAccent.copy(alpha = if (isDark) 0.16f else 0.11f),
                                            Color.Transparent,
                                        ),
                                        radius = 480f,
                                    ),
                                )
                                .border(
                                    width = 1.dp,
                                    color = cs.outlineVariant.copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(UiTokens.Radius.CardOuter),
                                )
                                .padding(UiTokens.Spacing.Lg),
                            contentAlignment = Alignment.Center,
                        ) {
                            when (page) {
                                0 -> ScheduleHeroStage(accent = slideAccent)
                                1 -> TempoHeroStage(accent = slideAccent)
                                2 -> ReminderHeroStage(accent = slideAccent)
                                else -> WebDavHeroStage(accent = slideAccent)
                            }
                        }

                        Spacer(Modifier.height(UiTokens.Spacing.Xl))

                        // 精致胶囊眉标
                        Box(
                            modifier = Modifier
                                .graphicsLayer {
                                    translationX = -pageOffset * 20f
                                    alpha = 1f - absOffset * 0.7f
                                }
                                .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                                .background(slideAccent.copy(alpha = 0.11f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = slide.eyebrow,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                color = slideAccent,
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        Text(
                            text = slide.title,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 24.sp,
                                lineHeight = 32.sp,
                                letterSpacing = (-0.5).sp,
                            ),
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.graphicsLayer {
                                translationX = -pageOffset * 36f
                                alpha = 1f - absOffset * 0.75f
                            },
                        )

                        Spacer(Modifier.height(UiTokens.Spacing.Lg))

                        slide.rows.forEachIndexed { idx, row ->
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.42f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 13.dp)
                                    .graphicsLayer {
                                        translationX = -pageOffset * (48f + idx * 16f)
                                        alpha = 1f - absOffset * 0.8f
                                    },
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(UiTokens.Size.ContainerSm)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(slideAccent.copy(alpha = 0.12f))
                                        .border(
                                            width = 0.75.dp,
                                            color = slideAccent.copy(alpha = 0.2f),
                                            shape = RoundedCornerShape(10.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = row.icon,
                                        contentDescription = null,
                                        tint = slideAccent,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = row.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onSurface,
                                    )
                                    Text(
                                        text = row.desc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        lineHeight = 18.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                // ── 底部精致操作栏（细线分隔 + 弹性胶囊圆点 + 立体主题主按钮）──
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.3f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = UiTokens.Spacing.Xl,
                            end = UiTokens.Spacing.Xl,
                            top = UiTokens.Spacing.Md,
                            bottom = UiTokens.Spacing.Lg,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(GUIDE_SLIDES.size) { index ->
                            val selected = index == pagerState.currentPage
                            val width by animateDpAsState(
                                targetValue = if (selected) 26.dp else 6.dp,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                                label = "dotWidth",
                            )
                            Box(
                                modifier = Modifier
                                    .height(6.dp)
                                    .width(width)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) currentAccent else cs.outlineVariant,
                                    )
                                    .clickable {
                                        scope.launch { pagerState.animateScrollToPage(index) }
                                    },
                            )
                        }
                    }

                    val isLast = pagerState.currentPage == GUIDE_SLIDES.lastIndex
                    Button(
                        onClick = {
                            if (!isLast) {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                            } else {
                                onFinish()
                            }
                        },
                        modifier = Modifier.height(46.dp),
                        shape = RoundedCornerShape(UiTokens.Radius.Pill),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 0.dp),
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = 2.dp,
                            pressedElevation = 0.dp,
                        ),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = currentAccent,
                            contentColor = cs.surface,
                        ),
                    ) {
                        Text(
                            text = when {
                                isLast && isReplay -> "完成"
                                isLast -> "开始使用"
                                else -> "继续"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (!isLast) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(UiTokens.Size.IconSm),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ── 4 组立体雕塑感微动效舞台 ─────────────────────────────────────────────

@Composable
private fun ScheduleHeroStage(accent: Color) {
    val cs = MaterialTheme.colorScheme
    val inf = rememberInfiniteTransition(label = "sched")
    val progress by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "schedMove",
    )

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Spacer(Modifier.width(26.dp))
            Text("TUE", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("WED", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        ) {
            Column(
                modifier = Modifier.width(26.dp),
                verticalArrangement = Arrangement.SpaceAround,
            ) {
                Text("01", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = cs.onSurfaceVariant.copy(alpha = 0.7f))
                Text("03", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = cs.onSurfaceVariant.copy(alpha = 0.7f))
            }

            // 左列：固定教务课卡 + 空位
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    shape = RoundedCornerShape(UiTokens.Radius.CardInnerCompact),
                    color = cs.surface,
                    shadowElevation = 2.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .border(1.dp, cs.outlineVariant.copy(alpha = 0.4f), RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("大学英语", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                            Text("慎思楼 204", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                                .background(cs.surfaceVariant.copy(alpha = 0.72f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text("教务课表", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                        .border(1.dp, cs.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(UiTokens.Radius.CardInnerCompact)),
                )
            }

            // 右列：悬浮阴影动态调课卡 + 空位
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .offset(
                            x = (-10 * (1f - progress)).dp,
                            y = (14 * (1f - progress)).dp,
                        )
                        .scale(1f + 0.03f * sin(progress * PI.toFloat())),
                    shape = RoundedCornerShape(UiTokens.Radius.CardInnerCompact),
                    color = cs.surface,
                    shadowElevation = (3f + 5f * sin(progress * PI.toFloat())).dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("高等数学", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                            Text("博学楼 302", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                                .background(accent.copy(alpha = 0.13f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(Icons.Outlined.Check, null, tint = accent, modifier = Modifier.size(11.dp))
                            Text("已调课", style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                        .border(1.dp, cs.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(UiTokens.Radius.CardInnerCompact)),
                )
            }
        }
    }
}

@Composable
private fun TempoHeroStage(accent: Color) {
    val cs = MaterialTheme.colorScheme
    val inf = rememberInfiniteTransition(label = "tempo")
    val wave by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wave",
    )
    val wave2 = (wave + 0.5f) % 1f

    Box(modifier = Modifier.size(200.dp), contentAlignment = Alignment.Center) {
        val trackColor = cs.outlineVariant
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            // 双重错峰声波涟漪
            drawCircle(
                color = accent.copy(alpha = (1f - wave) * 0.42f),
                radius = size.minDimension * (0.26f + wave * 0.25f),
                center = center,
                style = Stroke(width = 1.6.dp.toPx()),
            )
            drawCircle(
                color = accent.copy(alpha = (1f - wave2) * 0.32f),
                radius = size.minDimension * (0.26f + wave2 * 0.25f),
                center = center,
                style = Stroke(width = 1.2.dp.toPx()),
            )
            val r = size.minDimension * 0.43f
            for (i in 0 until 60) {
                val rad = (i * 6.0 - 90.0) * PI / 180.0
                val pt = Offset(
                    x = center.x + (r * cos(rad)).toFloat(),
                    y = center.y + (r * sin(rad)).toFloat(),
                )
                val active = i < 42
                if (i == 41) {
                    drawCircle(color = accent.copy(alpha = 0.25f), radius = 7.dp.toPx(), center = pt)
                }
                val dotR = when {
                    i == 41 -> 3.8.dp.toPx()
                    i % 5 == 0 -> 2.6.dp.toPx()
                    else -> 1.6.dp.toPx()
                }
                drawCircle(
                    color = if (active) accent else trackColor,
                    radius = dotR,
                    center = pt,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "24:18",
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = cs.onSurface,
            )
            Surface(
                shape = RoundedCornerShape(UiTokens.Radius.Pill),
                color = cs.surface,
                shadowElevation = 2.dp,
            ) {
                Row(
                    modifier = Modifier
                        .border(1.dp, cs.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(UiTokens.Radius.Pill))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.4f + 0.6f * (1f - wave))),
                    )
                    Text("息屏随机轻响", style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ReminderHeroStage(accent: Color) {
    val cs = MaterialTheme.colorScheme
    val inf = rememberInfiniteTransition(label = "remind")
    val bellAngle by inf.animateFloat(
        initialValue = -10f,
        targetValue = 10f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bell",
    )
    val activeSlotFloat by inf.animateFloat(
        initialValue = 0f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(4500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "slotTravel",
    )
    val activeSlot = activeSlotFloat.toInt().coerceIn(0, 4)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xl),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = cs.surface,
            shadowElevation = 4.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, cs.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NotificationsActive,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(bellAngle),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("15 分钟后上课 · 大学英语", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                    Text("慎思楼 204 · 自动预排 5 档闹钟", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
        }

        val times = listOf("08:00", "10:10", "14:30", "16:40", "19:00")
        Box(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                color = cs.outlineVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                times.forEachIndexed { idx, t ->
                    val isLit = idx == activeSlot
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .scale(if (isLit) 1.18f else 1f)
                                .clip(CircleShape)
                                .background(if (isLit) accent else cs.surface)
                                .border(2.dp, accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (isLit) cs.surface else accent),
                            )
                        }
                        Text(
                            text = t,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (isLit) FontWeight.Bold else FontWeight.Normal,
                            color = if (isLit) accent else cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WebDavHeroStage(accent: Color) {
    val cs = MaterialTheme.colorScheme
    val inf = rememberInfiniteTransition(label = "webdav")
    val flow by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "beam",
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xl),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(
                modifier = Modifier.size(68.dp),
                shape = RoundedCornerShape(18.dp),
                color = cs.surface,
                shadowElevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(1.dp, cs.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Outlined.PhoneAndroid, null, tint = cs.onSurface, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(3.dp))
                    Text("本机", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }

            val lineColor = cs.outlineVariant
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .padding(horizontal = UiTokens.Spacing.Sm),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val y = size.height / 2f
                    drawLine(
                        color = lineColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.6.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 9f), 0f),
                    )
                    val x = size.width * flow
                    drawCircle(color = accent.copy(alpha = 0.25f), radius = 7.dp.toPx(), center = Offset(x, y))
                    drawCircle(color = accent, radius = 3.5.dp.toPx(), center = Offset(x, y))
                }
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(cs.surface)
                        .border(1.dp, accent.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Lock, null, tint = accent, modifier = Modifier.size(12.dp))
                }
            }

            Surface(
                modifier = Modifier.size(68.dp),
                shape = RoundedCornerShape(18.dp),
                color = cs.surface,
                shadowElevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(1.dp, cs.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Outlined.CloudQueue, null, tint = cs.onSurface, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(3.dp))
                    Text("个人网盘", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(UiTokens.Radius.Pill),
            color = cs.surface,
            shadowElevation = 2.dp,
        ) {
            Row(
                modifier = Modifier
                    .border(1.dp, cs.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(UiTokens.Radius.Pill))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accent)
                        .alpha(0.35f + 0.65f * abs(0.5f - flow) * 2f),
                )
                Text("WebDAV · 学完自动静默同步", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
            }
        }
    }
}
