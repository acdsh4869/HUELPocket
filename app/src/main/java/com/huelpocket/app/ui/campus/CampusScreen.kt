package com.huelpocket.app.ui.campus

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.DarkMode
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.data.update.AppUpdate
import com.huelpocket.app.data.update.UpdateCenter
import com.huelpocket.app.ui.components.AppAlertDialog
import com.huelpocket.app.ui.components.PrimaryButton
import com.huelpocket.app.ui.components.ScrollToTopOnReselect
import com.huelpocket.app.ui.components.SecondaryButton
import com.huelpocket.app.ui.components.TertiaryButton
import com.huelpocket.app.ui.nav.AppRoutes
import com.huelpocket.app.ui.nav.DOCK_CLEARANCE
import com.huelpocket.bentoui.BentoCard
import com.huelpocket.bentoui.BentoGroupLabel
import com.huelpocket.bentoui.BentoIconBox
import com.huelpocket.bentoui.BentoPageHeader
import com.huelpocket.bentoui.BentoPill
import com.huelpocket.bentoui.BentoPillTone
import com.huelpocket.bentoui.BentoTheme
import com.huelpocket.bentoui.OklchColor
import com.huelpocket.bentoui.PaperFoldLoader
import kotlinx.coroutines.launch

/**
 * 「设置」Tab（Bento 布局）：
 * - 个人校园档案卡（姓名 / 学号 / 学院专业班级 / 认证状态徽章）
 * - 课表与外观分组（13 节作息与开学周、Hue Orbit 外观与色彩实时摘要）
 * - 系统分组（检测更新红点 + 蓝奏云/GitHub 双通道弹窗、关于与隐私声明）
 */
@Composable
fun CampusScreen(
    onOpenLogin: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAbout: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenDisplaySettings: () -> Unit = {},
) {
    val colors = BentoTheme.colors
    var loggedIn by remember { mutableStateOf(AppGraph.authRepository.isLoggedIn()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        loggedIn = AppGraph.authRepository.isLoggedIn()
    }

    var profile by remember {
        mutableStateOf<com.huelpocket.app.data.eas.ZhengFangEasClient.PersonalInfo?>(null)
    }
    LaunchedEffect(loggedIn) {
        if (loggedIn) {
            runCatching {
                profile = AppGraph.zhengFangEasClient.fetchPersonalInfo()
            }
        } else {
            profile = null
        }
    }

    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentVersion = remember { AppUpdate.localVersion(context) }
    val remoteRelease by UpdateCenter.release.collectAsState(initial = null)
    val mutedVersion by UpdateCenter.mutedVersion.collectAsState(initial = null)
    val showDot = AppUpdate.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)
    var showUpdateDialog by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    ScrollToTopOnReselect(AppRoutes.MINE, scrollState)

    val appearanceSub = remember(prefs.darkMode, prefs.accentHue, prefs.useDynamicColor, prefs.serifTitles) {
        val mode = when (prefs.darkMode) {
            DarkMode.LIGHT -> "浅色"
            DarkMode.DARK -> "深色"
            DarkMode.SYSTEM -> "跟随系统"
        }
        val colorDesc = if (prefs.useDynamicColor) {
            "系统动态色"
        } else {
            "${OklchColor.snapHue(prefs.accentHue)}° ${OklchColor.hueLabel(prefs.accentHue)}"
        }
        val fontDesc = if (prefs.serifTitles) "衬线标题" else "无衬线"
        "$mode · $colorDesc · $fontDesc"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .verticalScroll(scrollState)
            .padding(bottom = DOCK_CLEARANCE),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BentoPageHeader(
            title = "设置",
            subtitle = {
                Text(
                    "本地优先 · 隐私可控",
                    color = colors.textSecondary,
                    style = BentoTheme.typography.caption,
                )
            },
        )

        // 1. 个人校园档案 Bento 卡
        BentoCard(
            modifier = Modifier.fillMaxWidth(),
            onClick = when {
                com.huelpocket.app.BuildConfig.DEBUG -> if (loggedIn) onOpenDiagnostics else onOpenLogin
                !loggedIn -> onOpenLogin
                else -> null
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = profile?.xm?.firstOrNull()?.toString() ?: "财",
                        color = colors.accent,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val displayName = when {
                            !loggedIn -> "未登录"
                            !profile?.xm.isNullOrBlank() -> profile!!.xm
                            else -> "已登录教务账号"
                        }
                        Text(
                            text = displayName,
                            color = colors.textPrimary,
                            style = BentoTheme.typography.cardTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BentoPill(
                            text = if (loggedIn) "已认证" else "访客态",
                            tone = if (loggedIn) BentoPillTone.Ok else BentoPillTone.Neutral,
                        )
                    }

                    val detailText = if (!loggedIn) {
                        "点击使用学校统一身份认证同步课表"
                    } else {
                        val info = profile
                        val parts = buildList {
                            if (info != null) {
                                if (info.xh.isNotBlank()) add(info.xh)
                                val college = info.yxmc.ifBlank { info.jgmc }
                                if (college.isNotBlank()) add(college)
                                if (info.zyfsmc.isNotBlank()) add(info.zyfsmc)
                                if (info.bjmc.isNotBlank()) add(info.bjmc)
                                if (info.nj.isNotBlank()) add("${info.nj} 级")
                            }
                        }
                        if (parts.isNotEmpty()) parts.joinToString(" · ") else "本机加密令牌已生效"
                    }
                    Text(
                        text = detailText,
                        color = colors.textSecondary,
                        style = BentoTheme.typography.tabularCaption,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (com.huelpocket.app.BuildConfig.DEBUG) {
            BentoGroupLabel("调试与账号")
            BentoSettingsGroup {
                BentoSettingItem(
                    icon = Icons.Filled.Person,
                    title = "账号（诊断）",
                    subtitle = if (loggedIn) "已登录 · 查看状态、退出登录" else "未登录 · 使用教务账号登录",
                    onClick = if (loggedIn) onOpenDiagnostics else onOpenLogin,
                )
            }
        }

        BentoGroupLabel("课表与外观")
        BentoSettingsGroup {
            BentoSettingItem(
                icon = Icons.Filled.Schedule,
                title = "节次时间与开学日期",
                subtitle = "查看 13 节作息，确认教学周起点",
                onClick = onOpenDisplaySettings,
            )
            BentoSettingDivider()
            BentoSettingItem(
                icon = Icons.Filled.Palette,
                title = "外观与色彩（Hue Orbit）",
                subtitle = appearanceSub,
                onClick = onOpenAppearance,
            )
        }

        BentoGroupLabel("系统")
        BentoSettingsGroup {
            BentoSettingItem(
                icon = Icons.Filled.SystemUpdate,
                title = "检测更新",
                subtitle = if (showDot) {
                    "发现新版本 v${remoteRelease?.version} · 蓝奏云 / GitHub 双通道"
                } else {
                    "当前 v$currentVersion · 点这里手动检查"
                },
                onClick = { showUpdateDialog = true },
                badge = showDot,
            )
            BentoSettingDivider()
            BentoSettingItem(
                icon = Icons.Filled.Info,
                title = "关于口袋财大",
                subtitle = "非官方开源 · 数据仅存本机 · MIT License",
                onClick = onOpenAbout,
            )
        }

        Spacer(Modifier.height(16.dp))
    }

    if (showUpdateDialog) {
        UpdateCheckDialog(
            current = currentVersion,
            onDismiss = { showUpdateDialog = false },
            onMute = { version ->
                scope.launch { UpdateCenter.setUpdateMutedVersion(version) }
            },
        )
    }
}

@Composable
private fun BentoSettingsGroup(content: @Composable () -> Unit) {
    BentoCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun BentoSettingDivider() {
    HorizontalDivider(
        color = BentoTheme.colors.borderHairline,
        modifier = Modifier.padding(start = 60.dp, end = 16.dp),
    )
}

@Composable
private fun BentoSettingItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    badge: Boolean = false,
) {
    val colors = BentoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 15.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box {
            BentoIconBox(
                size = 34.dp,
                cornerRadius = 11.dp,
                containerColor = colors.surfaceSubtle,
                contentColor = colors.textPrimary,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            if (badge) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-2).dp)
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(colors.danger)
                        .border(2.dp, colors.surface, CircleShape),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = colors.textPrimary,
                style = BentoTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = colors.textSecondary,
                style = BentoTheme.typography.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun UpdateCheckDialog(
    current: String,
    onDismiss: () -> Unit,
    onMute: (String) -> Unit,
) {
    val context = LocalContext.current
    var openFailed by remember { mutableStateOf(false) }
    val release by UpdateCenter.release.collectAsState(initial = null)
    val phase by UpdateCenter.phase.collectAsState(initial = UpdateCenter.Phase.Idle)

    val hasNew = AppUpdate.shouldShowDot(current, release?.version, muted = null)
    val mirror = AppUpdate.mirrorUrl()

    fun open(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onSuccess {
            openFailed = false
        }.onFailure {
            openFailed = true
        }
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    hasNew -> "发现新版本"
                    phase == UpdateCenter.Phase.Checking -> "正在检查更新"
                    else -> "检测更新"
                },
            )
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                when {
                    hasNew && release != null -> {
                        val r = release!!
                        Text(
                            text = "当前 v$current → 最新 v${r.version}",
                            style = MaterialTheme.typography.titleMedium,
                            color = BentoTheme.colors.accent,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = r.notes.takeIf { it.isNotBlank() }
                                ?: "（这次 release 没写更新说明）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = if (mirror != null) {
                                "蓝奏云为国内下载镜像；如无法打开，可改用 GitHub。"
                            } else {
                                "下载会交给浏览器打开，覆盖安装数据不丢。"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = BentoTheme.colors.textSecondary,
                        )
                        Spacer(Modifier.height(14.dp))
                        mirror?.let { url ->
                            PrimaryButton(
                                onClick = { open(url) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) { Text("蓝奏云下载（推荐）") }
                            Spacer(Modifier.height(8.dp))
                        }
                        SecondaryButton(
                            onClick = { open(r.downloadUrl ?: r.pageUrl) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                        ) { Text("GitHub 下载") }
                        if (openFailed) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "无法打开下载地址，可换另一个入口再试。",
                                style = MaterialTheme.typography.bodySmall,
                                color = BentoTheme.colors.danger,
                            )
                        }
                    }

                    phase == UpdateCenter.Phase.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PaperFoldLoader(size = 34.dp)
                            Text("正在连接 GitHub……", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(16.dp))
                    }

                    release != null -> {
                        Text(
                            "当前已是最新版本 v$current",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(16.dp))
                    }

                    else -> {
                        Text(
                            text = if (phase == UpdateCenter.Phase.Done) {
                                "连不上 GitHub（校园网可能拦了），换移动数据再试一次。"
                            } else {
                                "点「检查更新」向 GitHub 要一次最新 release。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        },
        confirmButton = {
            if (!hasNew || release == null) {
                TertiaryButton(
                    onClick = { UpdateCenter.checkExplicit() },
                    enabled = phase != UpdateCenter.Phase.Checking,
                ) {
                    Text(if (phase == UpdateCenter.Phase.Checking) "检查中…" else "检查更新")
                }
            }
        },
        dismissButton = {
            if (hasNew && release != null) {
                Row {
                    TertiaryButton(onClick = {
                        onMute(release!!.version)
                        onDismiss()
                    }) {
                        Text("不再提醒此版本")
                    }
                    TertiaryButton(onClick = onDismiss, contentColor = BentoTheme.colors.textSecondary) {
                        Text("关闭")
                    }
                }
            } else {
                TertiaryButton(onClick = onDismiss, contentColor = BentoTheme.colors.textSecondary) {
                    Text("关闭")
                }
            }
        },
    )
}
