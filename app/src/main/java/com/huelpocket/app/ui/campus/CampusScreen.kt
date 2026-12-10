package com.huelpocket.app.ui.campus

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ImportExport
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.prefs.DarkMode
import com.huelpocket.app.data.prefs.UiPrefs
import com.huelpocket.app.data.prefs.isDefaultHomeLayout
import com.huelpocket.app.data.update.AppUpdate
import com.huelpocket.app.data.update.UpdateCenter
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.SectionGroupTitle
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.settings.wheelLabel
import com.huelpocket.app.ui.today.HomeLayoutSheet
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 意见反馈的收件邮箱。
 *
 * 写成常量而不是散在 UI 里的字符串：单测可以直接校对，避免手误改错一个字而没人发现。
 */
internal const val FEEDBACK_EMAIL = "vin985@qq.com"

/** 反馈邮件的主题：带版本号，收到的邮件一眼能看出用户在用哪一版。 */
internal fun feedbackEmailSubject(version: String): String =
    if (version.isBlank()) "[HUELPocket 反馈]" else "[HUELPocket 反馈] v$version"

/**
 * 拉起系统邮件客户端写反馈；没有邮件应用就退化成「复制邮箱 + Toast」。
 *
 * 先 `ACTION_SENDTO` + `mailto:`（只匹配真正的邮件应用，不会把微信/QQ 拉进候选），
 * 任何失败都兵不动弹，绝不闪退。
 */
internal fun openFeedbackEmail(context: Context, version: String) {
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$FEEDBACK_EMAIL")).apply {
        putExtra(Intent.EXTRA_SUBJECT, feedbackEmailSubject(version))
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val launched = runCatching { context.startActivity(intent) }.isSuccess
    if (launched) return

    // 兵不动弹：没有邮件应用 / 拉起失败 → 邮箱落剪贴板，用户自己粘到任意客户端
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("反馈邮箱", FEEDBACK_EMAIL))
    }
    Toast.makeText(context, "已复制反馈邮箱：$FEEDBACK_EMAIL", Toast.LENGTH_SHORT).show()
}

/**
 * 「设置」页：分组入口页（标题 + 版本胶囊 / 账号 / 外观与课表双列 / 系统与通用）。
 *
 * 只放用户功能入口；开发期的接口自检收在「登录状态」页里，且只在 debug 包显示。
 */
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

    // 首页布局：与课表日视图共用同一个弹窗，副标题直接给出当前摘要
    var showHomeLayoutSheet by remember { mutableStateOf(false) }
    val uiPrefs by AppGraph.uiPrefsStore.flow
        .collectAsStateWithLifecycle(initialValue = UiPrefs())

    // ── 学习记录本地备份：导出/恢复都走 SAF，数据仅在本机流转（无网络、无登录）──
    var showBackupDialog by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = runCatching {
                    val json = withContext(Dispatchers.IO) { AppGraph.focusRepository.exportBackupJson() }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        } ?: error("无法写入文件")
                    }
                }.isSuccess
                Toast.makeText(
                    context,
                    if (ok) "学习记录已备份" else "备份失败，换个位置再试",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val message = runCatching {
                    val text = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            input.readBytes().toString(Charsets.UTF_8)
                        } ?: error("无法读取文件")
                    }
                    val result = withContext(Dispatchers.IO) {
                        AppGraph.focusRepository.importBackupJson(text)
                    }
                    "已恢复 ${result.importedSessions} 条记录（跳过重复 ${result.skippedDuplicates} 条）"
                }.getOrElse { error ->
                    "恢复失败：${error.message ?: "备份文件格式不对"}"
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            // 悬浮 dock 是覆盖层：垫出尾部余量，末尾条目能完整滚出胶囊
            .padding(bottom = LocalDockClearance.current),
    ) {
        // ── 大标题（与「学习」「生活」一致，随衬线标题开关切换）+ 轻量版本胶囊 ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "设置",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                    .clickable { showUpdateDialog = true }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = "v$currentVersion",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (showDot) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error),
                    )
                }
            }
        }

        SectionGroupTitle("账号", Modifier.padding(horizontal = 16.dp), topPadding = 12.dp)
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
            }

        // ── 外观与课表：左右各占一半的对称 Bento 双卡 ──
        SectionGroupTitle("外观与课表", Modifier.padding(horizontal = 16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsBentoCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Filled.Palette,
                title = "外观与主题",
                subtitle = "${uiPrefs.colorPalette.wheelLabel()} · ${darkModeLabel(uiPrefs.darkMode)}",
                onClick = onOpenAppearance,
            )
            SettingsBentoCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Filled.Schedule,
                title = "课表设置",
                subtitle = "教学周与节次",
                onClick = onOpenDisplaySettings,
            )
        }

        // ── 系统与通用：三个入口共用一张卡，避免孤立单行卡片 ──
        SectionGroupTitle("系统与通用", Modifier.padding(horizontal = 16.dp))
        EntryCard {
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
            EntryDivider()
            // 有新 release 时副标题直接给出结论 + 图标红点；否则留一句“手动检查”的引导。
            // 不再写「当前 vX.Y.Z」—— 右上角版本胶囊已经在说同一件事。
            Entry(
                Icons.Filled.SystemUpdate,
                "检测更新",
                if (showDot) {
                    "发现新版本 v${remoteRelease?.version} · 点击查看"
                } else {
                    "检查最新版本"
                },
                { showUpdateDialog = true },
                badge = showDot,
            )
            EntryDivider()
            // 专注记录只在本机：给用户一个“换机/重装也不丢”的出口
            Entry(
                Icons.Filled.ImportExport,
                "学习记录备份",
                "导出或恢复本地专注记录（更新与换机不丢）",
                { showBackupDialog = true },
            )
            EntryDivider()
            // 意见反馈：邮件客户端拉不起来就退化成复制邮箱，保证总有出路
            Entry(
                Icons.Outlined.MailOutline,
                "意见反馈",
                "联系开发者 · $FEEDBACK_EMAIL",
                { openFeedbackEmail(context, currentVersion) },
            )
            EntryDivider()
            Entry(Icons.Filled.Info, "关于", "版本、致谢与非官方声明", onOpenAbout)
        }

        Spacer(Modifier.height(24.dp))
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

    if (showUpdateDialog) {
        UpdateCheckDialog(
            current = currentVersion,
            onDismiss = { showUpdateDialog = false },
            onMute = { version ->
                scope.launch { UpdateCenter.setUpdateMutedVersion(version) }
            },
        )
    }

    if (showBackupDialog) {
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            title = { Text("学习记录备份") },
            text = {
                Text(
                    "学习记录仅保存在本机，常规覆盖更新不会删除。" +
                        "可随时导出 JSON 备份，换机或重装后无损合并恢复（不会覆盖已有记录）。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            showBackupDialog = false
                            exportLauncher.launch("huelpocket-focus-backup-${LocalDate.now()}.json")
                        },
                    ) { Text("导出备份") }
                    TextButton(
                        onClick = {
                            showBackupDialog = false
                            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                    ) { Text("恢复备份") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showBackupDialog = false }) { Text("关闭") }
            },
        )
    }
}

/** 深浅色偏好 → 中文标签（与外观页用词一致） */
private fun darkModeLabel(mode: DarkMode): String = when (mode) {
    DarkMode.LIGHT -> "浅色"
    DarkMode.DARK -> "深色"
    DarkMode.SYSTEM -> "跟随系统"
}

/**
 * 设置页 Bento 双列卡：顶部 40dp 圆形图标徽章（与首页番茄钟、学习/生活 Bento 统一）+ 底部标题/副标题。
 */
@Composable
private fun SettingsBentoCard(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    GlassCard(
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 128.dp),
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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

@Composable
private fun EntryCard(content: @Composable () -> Unit) {
    GlassCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        // 取消外层纵向 4dp 垫白，让首尾行水波纹紧贴 24dp 卡片圆角边缘，不留截断缝
        contentPadding = PaddingValues(0.dp),
    ) {
        Column(content = { content() })
    }
}

/** 卡片内行间细分割线：左缩进对齐标题文字（16 内边距 + 24 图标 + 16 间距），与生活页行节奏一致。 */
@Composable
private fun EntryDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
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
    // 更新说明默认折叠：大段日志默认展开会把弹窗撑成阅读器，反而遮住了「下载」按钮。
    // 按 release 版本重置，切换查到的版本时自动回到折叠态。
    var notesExpanded by remember(release?.version) { mutableStateOf(false) }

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
                            text = if (mirror != null) {
                                "蓝奏云为国内下载镜像；如无法打开，可改用 GitHub。"
                            } else {
                                "下载会交给浏览器打开，覆盖安装数据不丢。"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        CollapsibleReleaseNotes(
                            notes = AppUpdate.summarizeNotes(r.notes),
                            expanded = notesExpanded,
                            onToggle = { notesExpanded = !notesExpanded },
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
                        // 已是最新版也允许回看本版更新说明（默认折叠）
                        val latestNotes = AppUpdate.summarizeNotes(release!!.notes)
                        if (latestNotes.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            CollapsibleReleaseNotes(
                                notes = latestNotes,
                                expanded = notesExpanded,
                                onToggle = { notesExpanded = !notesExpanded },
                            )
                        }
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

/**
 * 可折叠的更新说明块（默认折叠）。
 *
 * 顶部一行「查看更新说明 / 收起更新说明」触发区 + 旋转箭头，展开后才是正文。
 * 有新版和「已是最新」两个分支共用同一套组件，字号/颜色/间距完全一致。
 */
@Composable
private fun CollapsibleReleaseNotes(
    notes: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "releaseNotesArrow",
    )
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (expanded) "收起更新说明" else "查看更新说明",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(arrowRotation),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(12.dp),
            ) {
                Text(
                    text = notes.ifBlank { "（这次发布未填写更新说明）" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
