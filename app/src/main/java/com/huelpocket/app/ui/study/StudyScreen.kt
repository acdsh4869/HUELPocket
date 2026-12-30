package com.huelpocket.app.ui.study

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.SectionGroupTitle
import com.huelpocket.app.ui.components.rememberCameraPermissionGate
import com.huelpocket.app.ui.library.LibraryScreen
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.web.EasWebViewScreen

private const val EAS_HOME_URL = "https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html"

/** 学习 tab：教务系统大卡（含功能标签）+ 图书馆左右双列液态玻璃卡片。 */
@Composable
fun StudyScreen() {
    // rememberSaveable：切 tab（saveState/restoreState）后 WebView 目标与图书馆状态不丢
    var easHome by rememberSaveable { mutableStateOf(false) }
    var seatView by rememberSaveable { mutableStateOf(false) }
    var scanView by rememberSaveable { mutableStateOf(false) }
    // 扫码入馆先过权限闸门：已授权直接进扫码页，没授权就地弹场景化权限弹窗
    val cameraGate = rememberCameraPermissionGate { scanView = true }

    when {
        easHome -> {
            EasWebViewScreen(title = "教务系统", url = EAS_HOME_URL, onBack = { easHome = false })
            return
        }
        seatView -> {
            LibraryScreen(
                startView = com.huelpocket.app.ui.library.LibraryTabView.Appointment,
                onExit = { seatView = false },
            )
            return
        }
        scanView -> {
            LibraryScreen(
                startView = com.huelpocket.app.ui.library.LibraryTabView.Scan,
                onExit = { scanView = false },
            )
            return
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = UiTokens.Spacing.Lg)
            .padding(bottom = LocalDockClearance.current),
        // 分组标题 SectionGroupTitle 自己带上下间距，外层不再叠加 spacedBy，
        // 否则「学习」标题与卡片之间会出现双倍留白。
    ) {
        Text(
            text = "学习",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = UiTokens.Spacing.Md, bottom = UiTokens.Spacing.Xs),
        )

        SectionGroupTitle("教务系统", topPadding = UiTokens.Spacing.Md)

        // 教务系统卡片：顶部横向大梁（图标 + 标题 + 进入胶囊 + 功能标签条）
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            onClick = { easHome = true },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(UiTokens.Spacing.Lg),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                ) {
                    Box(
                        modifier = Modifier
                            .size(UiTokens.Size.ContainerMd)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.School,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(UiTokens.Size.IconMd),
                        )
                    }
                    Text(
                        text = "教务系统",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "进入 ›",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Xs),
                    )
                }
                EasTagStrip()
            }
        }

        // 图书馆左右双列卡片（延续液态玻璃底色，不用高饱和纯蓝块）
        SectionGroupTitle("图书馆")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
        ) {
            LibraryPillarCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 160.dp),
                icon = Icons.Filled.QrCodeScanner,
                title = "扫码占座",
                subtitle = "扫桌面码占座/签到",
                badgeContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                badgeContentColor = MaterialTheme.colorScheme.primary,
                onClick = { cameraGate.requestOrRun() },
            )
            LibraryPillarCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 160.dp),
                icon = Icons.Filled.EventSeat,
                title = "预约座位",
                subtitle = "在线选座与签到",
                badgeContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                badgeContentColor = MaterialTheme.colorScheme.primary,
                onClick = { seatView = true },
            )
        }
    }
}

/** 教务系统卡片底部的功能标签条（3 个极短标签，不堆砌无直达路径的入口）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EasTagStrip() {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
    ) {
        listOf("成绩查询", "考试安排", "空教室").forEach { tag ->
            Text(
                text = tag,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                    .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Xs),
            )
        }
    }
}

/**
 * 图书馆竖柱卡片（扫码入馆 / 预约座位共用同一套布局）：
 * 右下角极淡水印图标 + 左上圆形图标徽章 + 底部标题副标题。
 */
@Composable
private fun LibraryPillarCard(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String,
    badgeContainerColor: Color,
    badgeContentColor: Color,
    onClick: () -> Unit,
) {
    GlassCard(modifier = modifier, onClick = onClick) {
        Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 16.dp, y = 16.dp)
                    .size(100.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(UiTokens.Spacing.Lg),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(UiTokens.Size.ContainerMd)
                        .background(badgeContainerColor, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = badgeContentColor,
                        modifier = Modifier.size(UiTokens.Size.IconMd),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

