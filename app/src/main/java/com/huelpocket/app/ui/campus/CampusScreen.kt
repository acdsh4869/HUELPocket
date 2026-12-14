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
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.rounded.VerifiedUser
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
import androidx.compose.ui.semantics.Role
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
import com.huelpocket.app.data.update.ApkUpdateDownloader
import com.huelpocket.app.data.update.AppUpdate
import com.huelpocket.app.data.update.UpdateCenter
import com.huelpocket.app.data.update.buildApkCandidateSources
import com.huelpocket.app.data.update.formatByteSize
import com.huelpocket.app.data.update.formatTransferSpeed
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.SectionGroupTitle
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.settings.wheelLabel
import com.huelpocket.app.ui.today.HomeLayoutSheet
import com.huelpocket.glassui.GlassTheme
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

/** 复制反馈邮箱后的提示文案（成功 / 失败兜底）。 */
internal fun feedbackEmailCopiedMessage(copied: Boolean): String =
    if (copied) "已复制反馈邮箱：$FEEDBACK_EMAIL" else "复制失败，请手动记录：$FEEDBACK_EMAIL"

/**
 * 直接把反馈邮箱写入系统剪贴板并弹出反馈提示。
 */
internal fun copyFeedbackEmail(context: Context) {
    val copied = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return@runCatching false
        clipboard.setPrimaryClip(ClipData.newPlainText("反馈邮箱", FEEDBACK_EMAIL))
        true
    }.getOrDefault(false)
    Toast.makeText(context, feedbackEmailCopiedMessage(copied), Toast.LENGTH_SHORT).show()
}

/**
 * 拉起系统邮件客户端写反馈；没有邮件应用就退化成「复制邮箱 + Toast」。
 *
 * 先 `ACTION_SENDTO` + `mailto:`（只匹配真正的邮件应用，不会把微信/QQ 拉进候选），
 * 任何失败都兜底复制，绝不闪退。
 */
internal fun openFeedbackEmail(context: Context, version: String) {
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$FEEDBACK_EMAIL")).apply {
        putExtra(Intent.EXTRA_SUBJECT, feedbackEmailSubject(version))
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val launched = runCatching { context.startActivity(intent) }.isSuccess
    if (launched) return

    // 兜底：没有邮件应用 / 拉起失败 → 邮箱落剪贴板，用户自己粘到任意客户端
    copyFeedbackEmail(context)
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
    var showAccountCenter by remember { mutableStateOf(false) }
    var accountSnapshot by remember { mutableStateOf(AccountCenterSnapshot()) }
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
    LaunchedEffect(loggedIn, showAccountCenter) {
        runCatching { loadAccountCenterSnapshot(context) }
            .getOrNull()
            ?.let { accountSnapshot = it }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            runCatching { loadAccountCenterSnapshot(context) }
                .getOrNull()
                ?.let { accountSnapshot = it }
        }
    }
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
        UnifiedAccountCard(
            loggedIn = loggedIn,
            storedAccount = storedAccount,
            profile = profile,
            snapshot = accountSnapshot,
            onOpenLogin = onOpenLogin,
            onOpenAccountCenter = { showAccountCenter = true },
        )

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
            // 意见反馈：点整行优先拉起邮件客户端（无邮件应用自动兜底复制），右侧提供一键复制邮箱胶囊
            Entry(
                icon = Icons.Outlined.MailOutline,
                title = "意见反馈",
                subtitle = FEEDBACK_EMAIL,
                onClick = { openFeedbackEmail(context, currentVersion) },
                trailing = {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                            .clickable(role = Role.Button) { copyFeedbackEmail(context) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "复制邮箱",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "复制",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                },
            )
            EntryDivider()
            Entry(Icons.Filled.Info, "关于", "版本、致谢与非官方声明", onOpenAbout)
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showAccountCenter) {
        AccountCenterSheet(
            onDismiss = { showAccountCenter = false },
            onOpenEasLogin = onOpenLogin,
            onManageEasAccount = { showAccountDialog = true },
            onOpenDiagnostics = if (com.huelpocket.app.BuildConfig.DEBUG) onOpenDiagnostics else null,
            onSnapshotChanged = { snap ->
                accountSnapshot = snap
            },
        )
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

/**
 * 三合一「个人账号主卡」：把原先叠在一起的个人信息卡、账号切换与免登中心收口为 1 张卡。
 *
 * - 已登录态：左圆形柔底首字头像 + 姓名/学号 + 学院班级 + 底部实时保活状态条，整卡点击进「账号与免登中心」；
 * - 未登录态：主区点按去登录教务，下方带一行轻量条进入免登中心管理其他校园账号。
 */
@Composable
private fun UnifiedAccountCard(
    loggedIn: Boolean,
    storedAccount: String?,
    profile: com.huelpocket.app.data.eas.ZhengFangEasClient.PersonalInfo?,
    snapshot: AccountCenterSnapshot,
    onOpenLogin: () -> Unit,
    onOpenAccountCenter: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = GlassTheme.isDark
    val statusLine = buildAccountCardStatusLine(snapshot)
    val hasActive = snapshot.activeAccountCount > 0

    if (loggedIn) {
        val displayName = profile?.xm?.trim()?.takeIf { it.isNotEmpty() }
        val studentId = profile?.xh?.trim()?.takeIf { it.isNotEmpty() }
            ?: storedAccount?.trim()?.takeIf { it.isNotEmpty() }
            ?: snapshot.easAccount?.trim()?.takeIf { it.isNotEmpty() }
        val detail = profile?.let { info ->
            formatProfileSubtitle(
                college = info.yxmc.ifBlank { info.jgmc },
                major = info.zyfsmc,
                clazz = info.bjmc,
                grade = info.nj,
            )
        }.orEmpty()
        val initial = accountAvatarInitial(displayName)

        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            onClick = onOpenAccountCenter,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = if (dark) 0.18f else 0.12f))
                        .border(
                            width = 1.dp,
                            color = scheme.primary.copy(alpha = if (dark) 0.28f else 0.18f),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (initial != null) {
                        Text(
                            text = initial,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = scheme.primary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Person,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = displayName ?: studentId ?: "教务账号",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (displayName != null && studentId != null) {
                            Text(
                                text = studentId,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (detail.isNotBlank()) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (hasActive) scheme.primary else scheme.outlineVariant),
                        )
                        Text(
                            text = statusLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasActive) scheme.primary else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "打开账号与免登中心",
                    tint = scheme.onSurfaceVariant,
                )
            }
        }
    } else {
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenLogin)
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(scheme.primary.copy(alpha = if (dark) 0.18f else 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Person,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "登录教务账号",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = scheme.onSurface,
                        )
                        Text(
                            text = "同步课表、个人信息与自动续登",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "前往登录",
                        tint = scheme.onSurfaceVariant,
                    )
                }
                EntryDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenAccountCenter)
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = if (hasActive) scheme.primary else scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = statusLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasActive) scheme.primary else scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "打开账号与免登中心",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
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
    /** 行尾辅助操作区（紧贴右箭头左侧，如意见反馈行的一键复制邮箱胶囊） */
    trailing: (@Composable () -> Unit)? = null,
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
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                trailing()
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    // 用 onSurfaceVariant + 45% 而不是 outlineVariant：后者在深色主题下几乎不可见，
                    // 会从「太亮」直接翻到「看不见」
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(20.dp),   // 箭头不该比标题重
                )
            }
        } else {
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
}

/**
 * 「检测更新」弹窗：支持应用内直链下载（融合版「书页流光星环」动效 + 校验 + 原地拉起系统覆盖安装），
 * 并保留系统浏览器下载兜底；结果分「有新版 / 检查中 / 已是最新 / 网络不通」。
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
    val rawDownloadState by ApkUpdateDownloader.state.collectAsState()
    // 更新说明默认折叠：大段日志默认展开会把弹窗撑成阅读器，反而遮住了「下载」按钮。
    // 按 release 版本重置，切换查到的版本时自动回到折叠态。
    var notesExpanded by remember(release?.version) { mutableStateOf(false) }

    // 弹窗判断不受「不再提醒」影响：进来了就把当前最新版说完，红点是否还亮由入口条自己管。
    val hasNew = AppUpdate.shouldShowDot(current, release?.version, muted = null)
    // 仅绑定当前目标版本的下载状态，避免旧版本残留状态串台
    val targetVersion = release?.version
    val downloadState = remember(rawDownloadState, targetVersion) {
        when (val st = rawDownloadState) {
            is ApkUpdateDownloader.State.Downloading -> st.takeIf { it.version == targetVersion }
            is ApkUpdateDownloader.State.Verifying -> st.takeIf { it.version == targetVersion }
            is ApkUpdateDownloader.State.Ready -> st.takeIf { it.version == targetVersion }
            is ApkUpdateDownloader.State.Error -> st.takeIf { it.version == targetVersion }
            ApkUpdateDownloader.State.Idle -> null
        } ?: ApkUpdateDownloader.State.Idle
    }

    var canInstallUnknown by remember {
        mutableStateOf(ApkUpdateDownloader.canRequestPackageInstalls(context))
    }
    var pendingInstallAfterPerm by remember { mutableStateOf(false) }
    var autoLaunchedVersion by remember { mutableStateOf<String?>(null) }

    // 打开弹窗时若尚未发现新版本且未在检查中，自动联网现查一次（避免常驻后台缓存过期）
    LaunchedEffect(Unit) {
        if (!hasNew && phase != UpdateCenter.Phase.Checking) {
            UpdateCenter.checkExplicit()
        }
    }

    // 首次从系统「允许安装未知应用」开关页返回后，自动拉起覆盖安装，无需再点一次
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = ApkUpdateDownloader.canRequestPackageInstalls(context)
        canInstallUnknown = granted
        if (pendingInstallAfterPerm && granted) {
            pendingInstallAfterPerm = false
            val ready = downloadState as? ApkUpdateDownloader.State.Ready
            if (ready != null && !ApkUpdateDownloader.launchApkInstaller(context, ready.file)) {
                Toast.makeText(context, "拉起系统安装器失败，请重试或改用浏览器下载", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 下载并校验就绪后，若已具备安装权限则立即原地拉起系统安装确认窗（同版本仅自动触发一次）
    LaunchedEffect(downloadState) {
        val ready = downloadState as? ApkUpdateDownloader.State.Ready ?: return@LaunchedEffect
        if (autoLaunchedVersion == ready.version) return@LaunchedEffect
        autoLaunchedVersion = ready.version
        val granted = ApkUpdateDownloader.canRequestPackageInstalls(context)
        canInstallUnknown = granted
        if (granted && !ApkUpdateDownloader.launchApkInstaller(context, ready.file)) {
            Toast.makeText(context, "拉起系统安装器失败，请点击下方按钮重试", Toast.LENGTH_SHORT).show()
        }
    }

    fun openInBrowser(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(context, "无法打开下载地址", Toast.LENGTH_SHORT).show()
        }
    }

    val isActiveTransfer = downloadState is ApkUpdateDownloader.State.Downloading ||
        downloadState is ApkUpdateDownloader.State.Verifying

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    hasNew && downloadState is ApkUpdateDownloader.State.Downloading -> "正在下载更新"
                    hasNew && downloadState is ApkUpdateDownloader.State.Verifying -> "正在校验安装包"
                    hasNew && downloadState is ApkUpdateDownloader.State.Ready -> "更新已就绪"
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
                        val browserFallbackUrl = r.directMirrorUrl ?: r.downloadUrl ?: r.pageUrl
                        val canInAppDownload = remember(r) { buildApkCandidateSources(r).isNotEmpty() }

                        Text(
                            text = "当前 v$current → 最新 v${r.version}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(10.dp))

                        when (val st = downloadState) {
                            is ApkUpdateDownloader.State.Downloading -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    UpdateDownloadOrb(
                                        phase = UpdateOrbPhase.Downloading,
                                        progress = st.progress,
                                        size = 148.dp,
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    val pctLabel = st.progress?.let { "${(it * 100f).toInt()}%" } ?: "连接中…"
                                    val speedText = formatTransferSpeed(st.bytesPerSec)
                                    val sizeText = if (st.totalBytes > 0L) {
                                        "${formatByteSize(st.downloadedBytes)} / ${formatByteSize(st.totalBytes)}"
                                    } else {
                                        formatByteSize(st.downloadedBytes)
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = pctLabel,
                                            style = MaterialTheme.typography.headlineSmall
                                                .copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (speedText.isNotEmpty()) {
                                            Text(
                                                text = speedText,
                                                style = MaterialTheme.typography.labelMedium
                                                    .copy(fontFeatureSettings = "tnum"),
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "${st.sourceLabel} · $sizeText",
                                        style = MaterialTheme.typography.labelSmall
                                            .copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    OutlinedButton(
                                        onClick = { ApkUpdateDownloader.cancel() },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 46.dp),
                                    ) { Text("取消下载") }
                                }
                            }

                            is ApkUpdateDownloader.State.Verifying -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    UpdateDownloadOrb(
                                        phase = UpdateOrbPhase.Verifying,
                                        progress = 1f,
                                        size = 148.dp,
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = "100%",
                                        style = MaterialTheme.typography.headlineSmall
                                            .copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "正在校验安装包标识与完整性…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            is ApkUpdateDownloader.State.Ready -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    UpdateDownloadOrb(
                                        phase = UpdateOrbPhase.Ready,
                                        progress = 1f,
                                        size = 148.dp,
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = "校验通过 · ${formatByteSize(st.fileSize)}",
                                        style = MaterialTheme.typography.titleSmall
                                            .copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = if (canInstallUnknown) {
                                            "点击下方按钮原地拉起覆盖安装，课表、专注足迹与登录态不丢。"
                                        } else {
                                            "首次应用内安装需开启「允许口袋财大安装应用」，开启后返回自动安装。"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    Button(
                                        onClick = {
                                            val granted = ApkUpdateDownloader.canRequestPackageInstalls(context)
                                            canInstallUnknown = granted
                                            if (granted) {
                                                if (!ApkUpdateDownloader.launchApkInstaller(context, st.file)) {
                                                    Toast.makeText(
                                                        context,
                                                        "无法拉起系统安装器，请改用浏览器下载",
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                            } else {
                                                pendingInstallAfterPerm = true
                                                if (!ApkUpdateDownloader.openInstallPermissionSettings(context)) {
                                                    pendingInstallAfterPerm = false
                                                    Toast.makeText(
                                                        context,
                                                        "无法打开安装权限设置，请改用浏览器下载",
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp),
                                    ) {
                                        Text(
                                            if (canInstallUnknown) {
                                                "立即安装 v${r.version}"
                                            } else {
                                                "去开启安装权限"
                                            },
                                        )
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedButton(
                                        onClick = { openInBrowser(browserFallbackUrl) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 44.dp),
                                    ) { Text("浏览器下载（备用）") }
                                }
                            }

                            is ApkUpdateDownloader.State.Error -> {
                                Text(
                                    text = st.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                Spacer(Modifier.height(10.dp))
                                CollapsibleReleaseNotes(
                                    notes = AppUpdate.summarizeNotes(r.notes),
                                    expanded = notesExpanded,
                                    onToggle = { notesExpanded = !notesExpanded },
                                )
                                Spacer(Modifier.height(14.dp))
                                if (canInAppDownload) {
                                    Button(
                                        onClick = {
                                            autoLaunchedVersion = null
                                            ApkUpdateDownloader.startDownload(context, r)
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp),
                                    ) { Text("重试应用内下载") }
                                    Spacer(Modifier.height(8.dp))
                                }
                                OutlinedButton(
                                    onClick = { openInBrowser(browserFallbackUrl) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 46.dp),
                                ) { Text("浏览器下载（备用）") }
                            }

                            ApkUpdateDownloader.State.Idle -> {
                                Text(
                                    text = if (canInAppDownload) {
                                        "支持应用内高速直链原地下载，校验后直接覆盖安装，数据与登录态不丢。"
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
                                if (canInAppDownload) {
                                    Button(
                                        onClick = {
                                            autoLaunchedVersion = null
                                            ApkUpdateDownloader.startDownload(context, r)
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp),
                                    ) { Text("立即更新（应用内下载）") }
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedButton(
                                        onClick = { openInBrowser(browserFallbackUrl) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 44.dp),
                                    ) { Text("浏览器下载（备用）") }
                                } else {
                                    Button(
                                        onClick = { openInBrowser(browserFallbackUrl) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp),
                                    ) { Text("前往下载") }
                                }
                            }
                        }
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
            // 有新版时下载/安装入口都在内容区，底部只留「不再提醒 / 关闭」或「后台继续」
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
                if (isActiveTransfer) {
                    TextButton(onClick = onDismiss) {
                        Text("后台继续")
                    }
                } else {
                    Row {
                        TextButton(onClick = {
                            ApkUpdateDownloader.clearErrorIfAny()
                            onMute(release!!.version)
                            onDismiss()
                        }) {
                            Text("不再提醒此版本")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("关闭")
                        }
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
