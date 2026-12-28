package com.huelpocket.app.ui.campus

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.backup.WebDavConfig
import com.huelpocket.app.data.backup.WebDavSyncClient
import com.huelpocket.app.ui.theme.UiTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SYNC_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * 学习记录备份与恢复底部弹窗：
 * 1. 标准 WebDAV 全自动同步（默认适配坚果云免费 WebDAV，兼容 NAS / Alist / Nextcloud；
 *    配一次后每次专注结束自动静默上传，切回前台自动补传并合并多端记录，数据 100% 归用户自己网盘）；
 * 2. 本地文件备份与恢复（SAF 导出/导入 `.json` 离线兜底）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusBackupSheet(
    onDismiss: () -> Unit,
    onExportLocal: () -> Unit,
    onImportLocal: () -> Unit,
    onOpenGuide: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val syncManager = remember { AppGraph.webDavSyncManager }
    val savedConfig by syncManager.state.collectAsStateWithLifecycle()

    var loaded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var showAdvancedUrl by remember { mutableStateOf(false) }
    var serverUrl by remember { mutableStateOf(WebDavConfig.DEFAULT_SERVER_URL) }
    var username by remember { mutableStateOf("") }
    var appPassword by remember { mutableStateOf("") }
    var remoteFolder by remember { mutableStateOf(WebDavConfig.DEFAULT_REMOTE_FOLDER) }
    var showPassword by remember { mutableStateOf(false) }

    var busyAction by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val cfg = withContext(Dispatchers.IO) { AppGraph.webDavSyncVault.load() }
        serverUrl = cfg.serverUrl
        username = cfg.username
        appPassword = cfg.appPassword
        remoteFolder = cfg.remoteFolder
        showAdvancedUrl = cfg.serverUrl != WebDavConfig.DEFAULT_SERVER_URL
        editing = !cfg.isConfigured
        loaded = true
        syncManager.syncOnForeground()
    }

    val cs = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = { if (busyAction == null) onDismiss() },
        sheetState = sheetState,
        containerColor = cs.surface,
        shape = RoundedCornerShape(
            topStart = UiTokens.Radius.CardOuter,
            topEnd = UiTokens.Radius.CardOuter,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = UiTokens.Spacing.Xl)
                .padding(bottom = UiTokens.Spacing.Xl),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Lg),
        ) {
            // ── 标题 ──────────────────────────────────────────────────
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs)) {
                Text(
                    text = "学习记录备份",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                Text(
                    text = "同步专注、随机提示音与标签，直连你自己的网盘。",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }

            // ── 1. 标准 WebDAV 全自动云同步 ───────────────────────────
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(UiTokens.Radius.CardInnerCompact))
                    .background(cs.surfaceVariant.copy(alpha = 0.45f))
                    .padding(UiTokens.Spacing.Lg),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                ) {
                    Box(
                        modifier = Modifier
                            .size(UiTokens.Size.ContainerMd)
                            .clip(CircleShape)
                            .background(cs.primary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudDone,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(UiTokens.Size.IconMd),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                    ) {
                        Text(
                            text = "WebDAV 自动同步（坚果云 / NAS）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                        Text(
                            text = when {
                                !loaded -> "正在读取本机加密配置…"
                                savedConfig.isConfigured && savedConfig.pendingUpload ->
                                    "${savedConfig.username} · 有待补传记录，联网后自动同步"
                                savedConfig.isConfigured && savedConfig.lastSyncAt > 0L -> {
                                    val t = Instant.ofEpochMilli(savedConfig.lastSyncAt)
                                        .atZone(ZoneId.systemDefault())
                                        .format(SYNC_TIME_FMT)
                                    val mode = if (savedConfig.autoSyncEnabled) "自动同步中" else "手动模式"
                                    "${savedConfig.username} · $mode · 上次 $t"
                                }
                                savedConfig.isConfigured ->
                                    "${savedConfig.username} · 已绑定 /${savedConfig.remoteFolder}"
                                else -> "配一次终身自动，数据只存个人网盘"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // 极简快捷入口：直跳第 4 页新手引导 + 一键打开坚果云安全页（告别大段内嵌说明）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                            .background(cs.primary.copy(alpha = 0.10f))
                            .clickable {
                                onDismiss()
                                onOpenGuide()
                            }
                            .padding(horizontal = UiTokens.Spacing.Md, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(UiTokens.Size.IconSm),
                        )
                        Text(
                            text = "查看教程",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
                        )
                    }
                    Text(
                        text = "下载坚果云 ›",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse(WebDavConfig.JIANGUOYUN_DOWNLOAD_URL),
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }.onFailure {
                                    Toast.makeText(context, "未找到可用浏览器", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(horizontal = UiTokens.Spacing.Sm, vertical = 6.dp),
                    )
                }

                if (loaded && editing) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("网盘账号（坚果云为注册邮箱）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = appPassword,
                        onValueChange = { appPassword = it },
                        label = { Text("应用密码（非登录密码）") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = remoteFolder,
                        onValueChange = { remoteFolder = it },
                        label = { Text("远程目录（默认 HUELPocket）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                    ) {
                        TextButton(onClick = { showAdvancedUrl = !showAdvancedUrl }) {
                            Text(if (showAdvancedUrl) "收起自定义服务器地址" else "使用其他 WebDAV（NAS / Alist / Nextcloud）")
                        }
                    }

                    AnimatedVisibility(
                        visible = showAdvancedUrl,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("WebDAV 服务器地址") },
                            placeholder = { Text(WebDavConfig.DEFAULT_SERVER_URL) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        if (savedConfig.isConfigured) {
                            OutlinedButton(
                                onClick = {
                                    serverUrl = savedConfig.serverUrl
                                    username = savedConfig.username
                                    appPassword = savedConfig.appPassword
                                    remoteFolder = savedConfig.remoteFolder
                                    editing = false
                                    statusText = null
                                },
                                enabled = busyAction == null,
                                modifier = Modifier.weight(1f),
                            ) { Text("取消") }
                        }
                        Button(
                            onClick = {
                                val candidate = WebDavConfig(
                                    serverUrl = serverUrl.trim().ifBlank { WebDavConfig.DEFAULT_SERVER_URL },
                                    username = username.trim(),
                                    appPassword = appPassword.trim(),
                                    remoteFolder = remoteFolder.trim().ifBlank { WebDavConfig.DEFAULT_REMOTE_FOLDER },
                                    autoSyncEnabled = true,
                                    lastSyncAt = savedConfig.lastSyncAt,
                                    lastPullAt = savedConfig.lastPullAt,
                                )
                                busyAction = "正在验证连接并同步记录…"
                                statusText = null
                                scope.launch {
                                    when (val res = syncManager.testSaveAndSync(candidate)) {
                                        is WebDavSyncClient.Result.Ok -> {
                                            editing = false
                                            statusIsError = false
                                            statusText = res.value
                                        }
                                        is WebDavSyncClient.Result.Error -> {
                                            statusIsError = true
                                            statusText = res.message
                                        }
                                    }
                                    busyAction = null
                                }
                            },
                            enabled = busyAction == null && username.isNotBlank() && appPassword.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("保存并开启自动同步")
                        }
                    }
                } else if (loaded && savedConfig.isConfigured) {
                    // 自动同步总开关
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                            .background(cs.surface.copy(alpha = 0.72f))
                            .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "全自动后台同步",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurface,
                            )
                            Text(
                                text = "学完自动静默上传，切回前台自动合并多端记录",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = savedConfig.autoSyncEnabled,
                            onCheckedChange = { syncManager.setAutoSyncEnabled(it) },
                            enabled = busyAction == null,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        Button(
                            onClick = {
                                busyAction = "正在上传学习记录到网盘…"
                                statusText = null
                                scope.launch {
                                    when (val res = syncManager.uploadNow()) {
                                        is WebDavSyncClient.Result.Ok -> {
                                            val kb = (res.value / 1024.0).coerceAtLeast(0.1)
                                            statusIsError = false
                                            statusText = "已上传到 /${savedConfig.remoteFolder}/${WebDavConfig.BACKUP_FILE_NAME}（约 %.1f KB）".format(kb)
                                        }
                                        is WebDavSyncClient.Result.Error -> {
                                            statusIsError = true
                                            statusText = res.message
                                        }
                                    }
                                    busyAction = null
                                }
                            },
                            enabled = busyAction == null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudUpload,
                                contentDescription = null,
                                modifier = Modifier.size(UiTokens.Size.IconSm),
                            )
                            Spacer(Modifier.size(UiTokens.Spacing.Xs))
                            Text("立即同步")
                        }

                        OutlinedButton(
                            onClick = {
                                busyAction = "正在从网盘拉取并合并记录…"
                                statusText = null
                                scope.launch {
                                    when (val res = syncManager.restoreNow()) {
                                        is WebDavSyncClient.Result.Ok -> {
                                            val r = res.value
                                            statusIsError = false
                                            statusText = "已无损恢复 ${r.importedSessions} 条记录（跳过重复 ${r.skippedDuplicates} 条）"
                                        }
                                        is WebDavSyncClient.Result.Error -> {
                                            statusIsError = true
                                            statusText = res.message
                                        }
                                    }
                                    busyAction = null
                                }
                            },
                            enabled = busyAction == null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(UiTokens.Size.IconSm),
                            )
                            Spacer(Modifier.size(UiTokens.Spacing.Xs))
                            Text("云端恢复")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = {
                                serverUrl = savedConfig.serverUrl
                                username = savedConfig.username
                                appPassword = savedConfig.appPassword
                                remoteFolder = savedConfig.remoteFolder
                                showAdvancedUrl = savedConfig.serverUrl != WebDavConfig.DEFAULT_SERVER_URL
                                editing = true
                                statusText = null
                            },
                            enabled = busyAction == null,
                        ) { Text("修改配置") }
                        TextButton(
                            onClick = {
                                syncManager.unbind()
                                serverUrl = WebDavConfig.DEFAULT_SERVER_URL
                                username = ""
                                appPassword = ""
                                remoteFolder = WebDavConfig.DEFAULT_REMOTE_FOLDER
                                showAdvancedUrl = false
                                editing = true
                                statusIsError = false
                                statusText = "已清除本机 WebDAV 配置（不会删除网盘与本机记录）"
                            },
                            enabled = busyAction == null,
                        ) { Text("解绑", color = cs.error) }
                    }
                }

                if (busyAction != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(UiTokens.Size.IconSm),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = busyAction.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                if (statusText != null) {
                    Text(
                        text = statusText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusIsError) cs.error else cs.primary,
                    )
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            // ── 2. 本地文件备份与恢复（离线兜底）──────────────────────────
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md)) {
                Text(
                    text = "本地文件备份（离线）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                    Text(
                        text = "导出 JSON 文件存微信收藏或邮箱，恢复时自动去重合并。",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                ) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onExportLocal()
                        },
                        enabled = busyAction == null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SaveAlt,
                            contentDescription = null,
                            modifier = Modifier.size(UiTokens.Size.IconSm),
                        )
                        Spacer(Modifier.size(UiTokens.Spacing.Xs))
                        Text("导出记录")
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onImportLocal()
                        },
                        enabled = busyAction == null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(UiTokens.Size.IconSm),
                        )
                        Spacer(Modifier.size(UiTokens.Spacing.Xs))
                        Text("从文件恢复")
                    }
                }
            }

            Spacer(Modifier.height(UiTokens.Spacing.Xs))
        }
    }
}
