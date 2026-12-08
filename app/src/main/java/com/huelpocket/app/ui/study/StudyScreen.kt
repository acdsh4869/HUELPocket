package com.huelpocket.app.ui.study

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.app.ui.components.ScrollToTopOnReselect
import com.huelpocket.app.ui.components.rememberCameraPermissionGate
import com.huelpocket.app.ui.library.LibraryScreen
import com.huelpocket.app.ui.nav.AppRoutes
import com.huelpocket.app.ui.nav.DOCK_CLEARANCE
import com.huelpocket.app.ui.web.EasWebViewScreen
import com.huelpocket.bentoui.BentoCard
import com.huelpocket.bentoui.BentoCardStyle
import com.huelpocket.bentoui.BentoGroupLabel
import com.huelpocket.bentoui.BentoIconBox
import com.huelpocket.bentoui.BentoPageHeader
import com.huelpocket.bentoui.BentoPill
import com.huelpocket.bentoui.BentoPillTone
import com.huelpocket.bentoui.BentoTheme

private const val EAS_HOME_URL = "https://xk.huel.edu.cn/jwglxt/xtgl/index_initMenu.html"

/**
 * 学习 Tab（Bento 布局）：
 * - 顶部教务系统 Hero Bento 大卡（CAS 会话保持 + 4 枚功能提示标签）
 * - 下方图书馆 2 列 Bento 双卡（品牌强调色「扫码入馆」+ 清爽浅卡「预约座位」）
 * - 保留全部原有 WebView 免登与图书馆原生扫码/预约跳转行为。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudyScreen() {
    var easHome by rememberSaveable { mutableStateOf(false) }
    var seatView by rememberSaveable { mutableStateOf(false) }
    var scanView by rememberSaveable { mutableStateOf(false) }
    val openLibraryScan = rememberCameraPermissionGate(onGranted = { scanView = true })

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

    val colors = BentoTheme.colors
    val scrollState = rememberScrollState()
    ScrollToTopOnReselect(AppRoutes.STUDY, scrollState)

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BentoPageHeader(
            title = "学习",
            subtitle = {
                Text(
                    "教务系统免登直达 · 图书馆高频服务",
                    color = colors.textSecondary,
                    style = BentoTheme.typography.caption,
                )
            },
        )

        // Hero Bento：教务系统大卡
        BentoCard(
            modifier = Modifier.fillMaxWidth(),
            onClick = { easHome = true },
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    BentoIconBox {
                        Icon(
                            Icons.Filled.School,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    BentoPill(text = "CAS 会话保持", tone = BentoPillTone.Ok)
                }

                Spacer(Modifier.height(16.dp))

                Text(
                    text = "教务系统",
                    color = colors.textPrimary,
                    style = BentoTheme.typography.sectionTitle.copy(fontSize = 20.sp),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "免重复登录，直达官方教务主页",
                    color = colors.textSecondary,
                    style = BentoTheme.typography.caption,
                )

                Spacer(Modifier.height(12.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("成绩查询", "考试安排", "空教室", "培养方案").forEach { tag ->
                        Text(
                            text = tag,
                            color = colors.textSecondary,
                            style = BentoTheme.typography.caption.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceSubtle)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        BentoGroupLabel("图书馆")

        // 图书馆双列 Bento 卡
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 左卡：品牌主色高频扫码卡
            BentoCard(
                style = BentoCardStyle.Accent,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 152.dp)
                    .fillMaxHeight(),
                onClick = openLibraryScan,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    BentoIconBox(
                        containerColor = colors.onAccent.copy(alpha = 0.20f),
                        contentColor = colors.onAccent,
                    ) {
                        Icon(
                            Icons.Filled.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Column {
                        Text(
                            text = "扫码入馆",
                            color = colors.onAccent,
                            style = BentoTheme.typography.cardTitle.copy(fontWeight = FontWeight.Bold),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "直达原生相机扫码，无中间层",
                            color = colors.onAccent.copy(alpha = 0.85f),
                            style = BentoTheme.typography.caption.copy(fontSize = 11.5.sp),
                        )
                    }
                }
            }

            // 右卡：清爽白卡预约座位
            BentoCard(
                style = BentoCardStyle.Surface,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 152.dp)
                    .fillMaxHeight(),
                onClick = { seatView = true },
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    BentoIconBox(
                        containerColor = colors.okSoft,
                        contentColor = colors.ok,
                    ) {
                        Icon(
                            Icons.Filled.EventSeat,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Column {
                        Text(
                            text = "预约座位",
                            color = colors.textPrimary,
                            style = BentoTheme.typography.cardTitle.copy(fontWeight = FontWeight.Bold),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "直达超星预约页，免重复登录",
                            color = colors.textSecondary,
                            style = BentoTheme.typography.caption.copy(fontSize = 11.5.sp),
                        )
                    }
                }
            }
        }

        // 底部克制说明条
        BentoCard(
            style = BentoCardStyle.Subtle,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    Icons.Filled.Info,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "内嵌页面采用池化 WebView 复用会话，不采集账号信息，也不提供自动抢座脚本。",
                    color = colors.textSecondary,
                    style = BentoTheme.typography.caption,
                )
            }
        }

        Spacer(Modifier.height(DOCK_CLEARANCE))
    }
}

@Composable
internal fun SectionTitle(title: String, subtitle: String) {
    Column {
        Text(title, style = BentoTheme.typography.sectionTitle, color = BentoTheme.colors.textPrimary)
        Text(subtitle, style = BentoTheme.typography.caption, color = BentoTheme.colors.textTertiary)
    }
}

@Composable
internal fun EntryRow(icon: ImageVector, title: String, subtitle: String) {
    val colors = BentoTheme.colors
    Row(
        Modifier.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BentoIconBox(size = 38.dp, cornerRadius = 12.dp) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = BentoTheme.typography.bodyMedium, color = colors.textPrimary)
            Text(subtitle, style = BentoTheme.typography.caption, color = colors.textSecondary)
        }
    }
}
