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
import androidx.compose.material.icons.automirrored.filled.MenuBook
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
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.today.HomeLayoutSheet
import com.huelpocket.glassui.GlassTheme
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 手动导入学习记录备份 JSON 的大小上限（10 MB），防止恶意或误选大文件引发 OOM */
private const val MAX_BACKUP_IMPORT_BYTES = 10 * 1024 * 1024

private fun readLimitedUtf8(
    input: InputStream,
    maxBytes: Int = MAX_BACKUP_IMPORT_BYTES,
): String {
    val buffered = BufferedInputStream(input)
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = buffered.read(chunk)
        if (read == -1) break
        total += read
        if (total > maxBytes) {
            error("备份文件超过 10 MB 上限")
        }
        out.write(chunk, 0, read)
    }
    return out.toString(Charsets.UTF_8.name())
}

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
    onOpenOnboarding: (Int) -> Unit = {},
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
        AppGraph.webDavSyncManager.syncOnForeground()
    }

    // 个人信息卡（只读）：学号/姓名/学院/专业/年级/宿舍；手机号/证件号默认打码
    var profile by remember { mutableStateOf<com.huelpocket.app.data.eas.ZhengFangEasClient.PersonalInfo?>(null) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var showAccountCenter by remember { mutableStateOf(false) }
    var accountSnapshot by remember { mutableStateOf(AccountCenterSnapshot()) }
    var webCookiesLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(loggedIn) {
        if (loggedIn) {
            try {
                profile = AppGraph.zhengFangEasClient.fetchPersonalInfo()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 静默忽略，不阻断设置页展示
            }
        } else {
            profile = null
        }
    }

    // ── 检测更新：状态存放在 data.update.UpdateCenter（开屏已静默查过一次）──
    val context = LocalContext.current
    LaunchedEffect(loggedIn, showAccountCenter) {
        try {
            accountSnapshot = loadAccountCenterSnapshot(context, includeWebCookies = webCookiesLoaded)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // 忽略摘要快照读取失败
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            try {
                accountSnapshot = loadAccountCenterSnapshot(context, includeWebCookies = webCookiesLoaded)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // 忽略摘要快照读取失败
            }
        }
    }
    val currentVersion = remember { AppUpdate.localVersion(context) }
    val remoteRelease by UpdateCenter.release.collectAsStateWithLifecycle()
    val mutedVersion by UpdateCenter.mutedVersion.collectAsStateWithLifecycle()
    val showDot = AppUpdate.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)
    var showUpdateDialog by remember { mutableStateOf(false) }

    // 首页布局：与课表日视图共用同一个弹窗，副标题直接给出当前摘要
    var showHomeLayoutSheet by remember { mutableStateOf(false) }
    val uiPrefs by AppGraph.uiPrefsStore.flow
        .collectAsStateWithLifecycle(initialValue = UiPrefs())

    // ── 学习记录备份弹窗 ──
    var showBackupDialog by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = try {
                    val json = withContext(Dispatchers.IO) { AppGraph.focusRepository.exportBackupJson() }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        } ?: error("无法写入文件")
                    }
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    false
                }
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
                val message = try {
                    val text = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            readLimitedUtf8(input)
                        } ?: error("无法读取文件")
                    }
                    val result = withContext(Dispatchers.IO) {
                        AppGraph.focusRepository.importBackupJson(text)
                    }
                    "已恢复 ${result.importedSessions} 条记录（跳过重复 ${result.skippedDuplicates} 条）"
                } catch (ce: CancellationException) {
                    throw ce
                } catch (error: Throwable) {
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
                .padding(horizontal = UiTokens.Spacing.Lg)
                .padding(top = UiTokens.Spacing.Md, bottom = UiTokens.Spacing.Xs),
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
                    .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                    .clickable { showUpdateDialog = true }
                    .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
            ) {
                Text(
                    text = "v$currentVersion",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (showDot) {
                    Box(
                        Modifier
                            .size(UiTokens.Spacing.Sm)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error),
                    )
                }
            }
        }

        SectionGroupTitle(
            "账号",
            Modifier.padding(horizontal = UiTokens.Spacing.Lg),
            topPadding = UiTokens.Spacing.Md,
        )
        UnifiedAccountCard(
            loggedIn = loggedIn,
            storedAccount = storedAccount,
            profile = profile,
            snapshot = accountSnapshot,
            onOpenLogin = onOpenLogin,
            onOpenAccountCenter = { showAccountCenter = true },
        )

        // ── 外观与课表：左右各占一半的对称 Bento 双卡 ──
        SectionGroupTitle("外观与课表", Modifier.padding(horizontal = UiTokens.Spacing.Lg))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UiTokens.Spacing.Lg)
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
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

        // ── 系统与通用：按「个性化 → 数据安全 → 使用帮助 → 系统维护 → 反馈 → 关于」成熟顺序排列 ──
        SectionGroupTitle("系统与通用", Modifier.padding(horizontal = UiTokens.Spacing.Lg))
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
            // 专注记录：标准 WebDAV 全自动云同步与本地 JSON 离线备份恢复
            Entry(
                Icons.Filled.ImportExport,
                "学习记录备份",
                "WebDAV 自动同步与本地导出",
                { showBackupDialog = true },
            )
            EntryDivider()
            Entry(
                Icons.AutoMirrored.Filled.MenuBook,
                "使用指南",
                "重看课表、专注、提醒与同步引导",
                { onOpenOnboarding(0) },
            )
            EntryDivider()
            // 有新 release 时副标题直接给出结论 + 图标红点；否则留一句“手动检查”的引导。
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
            // 意见反馈：点整行优先拉起邮件客户端（无邮件应用自动兜底复制），右侧提供一键复制邮箱胶囊
            Entry(
                icon = Icons.Outlined.MailOutline,
                title = "意见反馈",
                subtitle = FEEDBACK_EMAIL,
                onClick = { openFeedbackEmail(context, currentVersion) },
                trailing = {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                            .clickable(role = Role.Button) { copyFeedbackEmail(context) }
                            .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "复制邮箱",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(UiTokens.Size.IconSm),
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
                webCookiesLoaded = true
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
        FocusBackupSheet(
            onDismiss = { showBackupDialog = false },
            onExportLocal = {
                exportLauncher.launch("huelpocket-focus-backup-${LocalDate.now()}.json")
            },
            onImportLocal = {
                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            onOpenGuide = {
                onOpenOnboarding(3)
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
                .padding(UiTokens.Spacing.Lg),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(UiTokens.Size.ContainerMd)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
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
                .padding(horizontal = UiTokens.Spacing.Lg),
            onClick = onOpenAccountCenter,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(UiTokens.Spacing.Lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
            ) {
                Box(
                    modifier = Modifier
                        .size(UiTokens.Size.ContainerMd)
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
                            modifier = Modifier.size(UiTokens.Size.IconMd),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(UiTokens.Spacing.Sm)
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
                    modifier = Modifier.size(UiTokens.Size.IconSm),
                )
            }
        }
    } else {
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = UiTokens.Spacing.Lg),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenLogin)
                        .padding(UiTokens.Spacing.Lg),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                ) {
                    Box(
                        modifier = Modifier
                            .size(UiTokens.Size.ContainerMd)
                            .clip(CircleShape)
                            .background(scheme.primary.copy(alpha = if (dark) 0.18f else 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Person,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(UiTokens.Size.IconMd),
                        )
                    }
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                    ) {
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
                        modifier = Modifier.size(UiTokens.Size.IconSm),
                    )
                }
                EntryDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenAccountCenter)
                        .padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = if (hasActive) scheme.primary else scheme.onSurfaceVariant,
                        modifier = Modifier.size(UiTokens.Size.IconSm),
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
                        modifier = Modifier.size(UiTokens.Size.IconSm),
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
        Box(Modifier.size(UiTokens.Size.IconMd), contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(UiTokens.Size.IconSm),
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
            if (badge) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 1.dp, y = (-2).dp)
                        .size(UiTokens.Spacing.Sm)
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
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
            ) {
                trailing()
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    // 用 onSurfaceVariant + 45% 而不是 outlineVariant：后者在深色主题下几乎不可见，
                    // 会从「太亮」直接翻到「看不见」
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(UiTokens.Size.IconSm),
                )
            }
        } else {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                // 用 onSurfaceVariant + 45% 而不是 outlineVariant：后者在深色主题下几乎不可见，
                // 会从「太亮」直接翻到「看不见」
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(UiTokens.Size.IconSm),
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
    val release by UpdateCenter.release.collectAsStateWithLifecycle()
    val phase by UpdateCenter.phase.collectAsStateWithLifecycle()
    val rawDownloadState by ApkUpdateDownloader.state.collectAsStateWithLifecycle()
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
                Toast.makeText(context, "拉起系统安装器失败，请点击重试", Toast.LENGTH_SHORT).show()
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
                                                        "无法拉起系统安装器，请稍后重试",
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                            } else {
                                                pendingInstallAfterPerm = true
                                                if (!ApkUpdateDownloader.openInstallPermissionSettings(context)) {
                                                    pendingInstallAfterPerm = false
                                                    Toast.makeText(
                                                        context,
                                                        "无法打开安装权限设置，请手动前往系统设置开启",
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
                                    ) { Text("重试下载") }
                                }
                            }

                            ApkUpdateDownloader.State.Idle -> {
                                Text(
                                    text = "应用内直接下载并校验安装包，覆盖升级后课表、专注足迹与登录态不丢。",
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
                                    ) { Text("立即更新") }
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
                            Text("正在检查更新……", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(24.dp))
                    }

                    release != null -> {
                        // 查到了且远端版本不高于当前版本
                        Text(
                            "目前是最新版本 v$current",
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
                            text = if (phase == UpdateCenter.Phase.Failed) {
                                "暂时无法获取更新信息，请检查网络后重试。"
                            } else {
                                "点击「检查更新」获取最新版本。"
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
                .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                .clickable(onClick = onToggle)
                .padding(vertical = UiTokens.Spacing.Sm),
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
                    .size(UiTokens.Size.IconSm)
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
                    .padding(top = UiTokens.Spacing.Xs)
                    .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(UiTokens.Spacing.Md),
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
