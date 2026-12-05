package com.huelpocket.app.ui.campus

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.NotificationImportant
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import com.huelpocket.app.ui.components.GlassCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.data.prefs.isDefaultHomeLayout
import com.huelpocket.app.reminder.CLASS_REMINDER_LEAD_OPTIONS
import com.huelpocket.app.ui.schedule.ClassReminderSheet
import com.huelpocket.app.data.update.AppRelease
import com.huelpocket.app.data.update.AppUpdate
import com.huelpocket.app.data.update.UpdateCenter
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.today.HomeLayoutSheet
import kotlinx.coroutines.launch

/**
 * 「校园」= 分组入口页（空教室已按需求从「课表」移到这里）。
 *
 * 只放用户功能入口；开发期的接口自检收在「登录状态」页里，且只在 debug 包显示。
 */
/** 敏感字段打码：保留首尾各 2~4 位，中间以 **** 替代 */
private fun maskMiddle(raw: String): String {
    if (raw.length <= 6) return raw
    val head = raw.substring(0, 3)
    val tail = raw.substring(raw.length - 2)
    return "$head****$tail"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusScreen(
    onOpenLogin: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenAbout: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenDisplaySettings: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    // 加密存储读取在 IO 线程完成，UI 直接订阅内存 StateFlow，避免切到设置页卡顿
    val loggedIn by AppGraph.authRepository.loggedInFlow.collectAsStateWithLifecycle()
    val storedAccount by AppGraph.authRepository.accountFlow.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        AppGraph.authRepository.isLoggedInAsync()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch { AppGraph.authRepository.isLoggedInAsync() }
    }

    // 个人信息卡（只读）：学号/姓名/学院/专业/年级/宿舍；手机号/证件号默认打码
    var profile by remember { mutableStateOf<com.huelpocket.app.data.eas.ZhengFangEasClient.PersonalInfo?>(null) }
    var showAccountDialog by remember { mutableStateOf(false) }
    LaunchedEffect(loggedIn) {
        if (loggedIn) {
            runCatching {
                profile = AppGraph.zhengFangEasClient.fetchPersonalInfo()
            }
        } else {
            profile = null
        }
    }

    // ── 检测更新：状态存放在 data.update.UpdateCenter（开屏已静默查过一次）──
    val context = LocalContext.current
    val currentVersion = remember { AppUpdate.localVersion(context) }
    val remoteRelease by UpdateCenter.release.collectAsState(initial = null)
    val mutedVersion by UpdateCenter.mutedVersion.collectAsState(initial = null)
    val showDot = AppUpdate.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)
    var showUpdateDialog by remember { mutableStateOf(false) }

    // 首页布局：与课表日视图右上角共用同一个弹窗，副标题直接给出当前摘要
    var showHomeLayoutSheet by remember { mutableStateOf(false) }
    // 上课提醒：设置页与这里共用同一份核心内容（底部弹窗版）
    var showClassReminderSheet by remember { mutableStateOf(false) }
    val uiPrefs by AppGraph.uiPrefsStore.flow
        .collectAsStateWithLifecycle(initialValue = UiPrefs())

    Scaffold(
        topBar = { TopAppBar(title = { Text("设置") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                // 悬浮 dock 是覆盖层：垫出尾部余量，末尾条目能完整滚出胶囊
                .padding(bottom = LocalDockClearance.current),
        ) {
            GroupTitle("账号")
            // 个人信息卡：登录后自动加载（只读 GET xsxxwh_cxCkDgxsxx.html）
            profile?.let { info ->
                if (info.xh.isNotBlank() || info.xm.isNotBlank()) {
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                listOf(info.xm, info.xh).filter { it.isNotBlank() }.joinToString("  "),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            val detail = buildList {
                                val college = info.yxmc.ifBlank { info.jgmc }
                                if (college.isNotBlank()) add(college)
                                if (info.zyfsmc.isNotBlank()) add(info.zyfsmc)
                                if (info.bjmc.isNotBlank()) add(info.bjmc)
                                if (info.nj.isNotBlank()) add("${info.nj} 级")
                            }
                            if (detail.isNotEmpty()) {
                                Text(
                                    detail.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            EntryCard {
                // 登录态直接写进副标题，一个入口两种状态 ——
                // 之前"已登录 / 登录状态"两个条目登录后都指向同一个页，纯属重复。
                // 已登录时别把用户丢到登录表单上（issue #2 报告者提出）。
                if (com.huelpocket.app.BuildConfig.DEBUG) {
                    // 发版卫生：诊断页入口仅 debug 包渲染
                    Entry(
                        Icons.Filled.Person,
                        "账号（诊断）",
                        if (loggedIn) "已登录 · 查看状态、退出登录" else "未登录 · 使用教务账号登录",
                        if (loggedIn) onOpenDiagnostics else onOpenLogin,
                    )
                } else if (!loggedIn) {
                    Entry(
                        Icons.Filled.Person,
                        "账号",
                        "未登录 · 使用教务账号登录",
                        onOpenLogin,
                    )
                } else {
                    Entry(
                        Icons.Filled.Person,
                        "账号",
                        "切换账号或退出",
                        { showAccountDialog = true },
                    )
                }
                Entry(Icons.Filled.Info, "关于", "版本、致谢与非官方声明", onOpenAbout)
            }

            // HUEL 版本：隐藏郑大专属功能（教室占用、图书馆、电费、校园卡）
            // 代码保留，入口关闭
            /*
            GroupTitle("学习空间")
            EntryCard {
                Entry(Icons.Filled.MeetingRoom, "教室占用", "按楼看每间教室哪一节有课", onOpenRooms)
                Entry(Icons.Filled.EventSeat, "图书馆座位预约", "学校原版网页（需联网）", onOpenLibrary)
            }

            GroupTitle("生活服务")
            EntryCard {
                Entry(Icons.Filled.CreditCard, "校园卡", "余额、日周月年消费、流水明细", onOpenCard)
            }
            */

            GroupTitle("课表与外观")
            EntryCard {
                Entry(
                    Icons.Filled.Schedule,
                    "节次时间与开学日期",
                    "作息时间与教学周",
                    onOpenDisplaySettings,
                )
                Entry(Icons.Filled.Palette, "外观与主题", "调色盘与深浅色", onOpenAppearance)
                Entry(
                    Icons.Filled.NotificationImportant,
                    "上课提醒",
                    // 副标题直接给结论：不用点进去就知道提醒是开是关、提前多少
                    if (!uiPrefs.classReminderEnabled) {
                        "已关闭"
                    } else {
                        "提前 ${uiPrefs.classReminderLeadMinutes} 分钟提醒"
                    },
                    { showClassReminderSheet = true },
                )
                Entry(
                    Icons.Filled.Tune,
                    "首页布局",
                    if (isDefaultHomeLayout(uiPrefs.homeModuleOrder, uiPrefs.hiddenHomeModules)) {
                        "默认 ${uiPrefs.homeModuleOrder.size} 个模块"
                    } else {
                        "已显示 ${uiPrefs.visibleHomeModules.size}/${uiPrefs.homeModuleOrder.size} 个模块"
                    },
                    { showHomeLayoutSheet = true },
                )
            }

            GroupTitle("系统")
            EntryCard {
                // 有新 release 时副标题直接给出结论 + 图标红点；否则留一句"手动检查"的引导。
                Entry(
                    Icons.Filled.SystemUpdate,
                    "检测更新",
                    if (showDot) {
                        "发现新版本 v${remoteRelease?.version} · 点击查看"
                    } else {
                        "当前 v$currentVersion"
                    },
                    { showUpdateDialog = true },
                    badge = showDot,
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showAccountDialog) {
        val accountLabel = profile?.xh?.takeIf { it.isNotBlank() }
            ?: storedAccount?.takeIf { it.isNotBlank() }
        AlertDialog(
            onDismissRequest = { showAccountDialog = false },
            title = { Text("教务账号") },
            text = {
                Text(
                    buildString {
                        append("当前已登录")
                        if (accountLabel != null) append("（$accountLabel）")
                        append("。退出将清除本机登录状态。")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAccountDialog = false
                        profile = null
                        scope.launch {
                            AppGraph.authRepository.logoutAsync()
                            onOpenLogin()
                        }
                    },
                ) {
                    Text("切换账号")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showAccountDialog = false }) {
                        Text("取消")
                    }
                    TextButton(
                        onClick = {
                            showAccountDialog = false
                            profile = null
                            scope.launch { AppGraph.authRepository.logoutAsync() }
                        },
                    ) {
                        Text("退出登录", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }

    if (showHomeLayoutSheet) {
        HomeLayoutSheet(
            uiPrefs = uiPrefs,
            onDismiss = { showHomeLayoutSheet = false },
        )
    }

    if (showClassReminderSheet) {
        ClassReminderSheet(
            uiPrefs = uiPrefs,
            onDismiss = { showClassReminderSheet = false },
        )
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
private fun GroupTitle(text: String) {
    // 与卡片的屏幕边距（16dp）对齐；今天/课表页的页边距也是 16dp，全局一个节奏
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun EntryCard(content: @Composable () -> Unit) {
    GlassCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        // 纵向只留 4dp，横向由每行自己给 16dp
        contentPadding = PaddingValues(vertical = 4.dp),
    ) {
        Column(content = { content() })
    }
}

@Composable
private fun Entry(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    /** 「有新东西」角标：图标右上角一枚小圆点（检测更新用） */
    badge: Boolean = false,
) {
    val enabled = onClick != null
    // 不用 ListItem：material3 1.3.1 的 ListItem 没有 contentPadding 参数，
    // 纵向留白只能靠内部的 ListItemDefaults 最小高度（56dp）撑着，
    // 与卡片自己的 padding 叠加后就是「上下留白过大」的直接原因。
    // 自己排 Row 才能把行高压到 44dp 触控下限 + 可控留白。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (enabled) Modifier.clickable(onClick = onClick!!) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 24dp 画布 + 20dp 墨迹：Material 图标墨迹在 24dp 框内本就大小不一
        // （Person 满框、Info 只占中间），22dp 直出会更散
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
            if (badge) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        // 22dp→24dp 画布，角标偏移同步收
                        .offset(x = 1.dp, y = (-2).dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            // 用 onSurfaceVariant + 45% 而不是 outlineVariant：后者在深色主题下几乎不可见，
            // 会从「太亮」直接翻到「看不见」
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.size(20.dp),   // 箭头不该比标题重
        )
    }
}

/**
 * 「检测更新」弹窗：结果三个分支 —— 有新版 / 已是最新 / 网络不通。
 *
 * 权衡过不做的事：
 *  · 不在 App 内下 APK 再装包 —— 那要 REQUEST_INSTALL_PACKAGES 权限和安装确认流，先做到"跳浏览器"；
 *  · 不访问蓝奏云查版本 —— 版本只认 GitHub Releases，蓝奏云只是下载镜像。
 *
 * 发现新版时给两个整宽入口：蓝奏云（地址配置了才出现，见 AppUpdate.kt 的 LANZOU_MIRROR_URL）+ GitHub
 * （直链优先，没有就退 release 页）。
 */
@Composable
private fun UpdateCheckDialog(
    current: String,
    onDismiss: () -> Unit,
    onMute: (String) -> Unit,
) {
    val context = LocalContext.current
    val release by UpdateCenter.release.collectAsState(initial = null)
    val phase by UpdateCenter.phase.collectAsState(initial = UpdateCenter.Phase.Idle)

    // 弹窗判断不受「不再提醒」影响：进来了就把当前最新版说完，红点是否还亮由入口条自己管。
    val hasNew = AppUpdate.shouldShowDot(current, release?.version, muted = null)
    // 地址没配 / 配得不合法 → null → 蓝奏云按钮整个不出现
    val mirror = AppUpdate.mirrorUrl()

    fun open(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(context, "无法打开下载地址", Toast.LENGTH_SHORT).show()
        }
    }

    AlertDialog(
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
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = AppUpdate.summarizeNotes(r.notes)
                                .ifBlank { "（这次 release 没写更新说明）" },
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
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(14.dp))
                        // 两个入口在内容区上下排列、铺满宽度，不与底部「不再提醒 / 关闭」挤一行
                        mirror?.let { url ->
                            Button(
                                onClick = { open(url) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) { Text("蓝奏云下载（推荐）") }
                            Spacer(Modifier.height(8.dp))
                        }
                        OutlinedButton(
                            onClick = { open(r.downloadUrl ?: r.pageUrl) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                        ) { Text("GitHub 下载") }
                    }

                    phase == UpdateCenter.Phase.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp))
                            Text("正在连接 GitHub……", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(24.dp))
                    }

                    release != null -> {
                        // 查到了但不是更新（比当前版本旧/等）
                        Text(
                            "当前已是最新版本 v$current",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(24.dp))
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
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        },
        confirmButton = {
            // 有新版时两个下载入口都在内容区，底部只留「不再提醒 / 关闭」
            if (!hasNew || release == null) {
                TextButton(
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
                    TextButton(onClick = {
                        onMute(release!!.version)
                        onDismiss()
                    }) {
                        Text("不再提醒此版本")
                    }
                    TextButton(onClick = onDismiss) {
                        Text("关闭")
                    }
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("关闭")
                }
            }
        },
    )
}
