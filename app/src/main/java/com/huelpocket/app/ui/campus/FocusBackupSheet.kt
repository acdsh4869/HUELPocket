package com.huelpocket.app.ui.campus

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ContentCopy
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.backup.CloudSyncClient
import com.huelpocket.app.data.backup.CloudSyncCrypto
import com.huelpocket.app.ui.theme.UiTokens
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SYNC_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun copyRecoveryCode(context: Context, code: String) {
    val ok = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return@runCatching false
        cm.setPrimaryClip(ClipData.newPlainText("HUELPocket 恢复码", code))
        true
    }.getOrDefault(false)
    Toast.makeText(
        context,
        if (ok) "恢复码已复制，建议存到微信收藏防丢" else "复制失败，请手动记录恢复码",
        Toast.LENGTH_SHORT,
    ).show()
}

/**
 * 学习记录备份与恢复底部弹窗：
 * 1. 免费自动云同步（Cloudflare D1 + 本机 AES-256-GCM 端到端加密，零注册一键开启）；
 * 2. 本地文件备份与恢复（SAF 导出/导入 `.json` 离线兜底）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusBackupSheet(
    onDismiss: () -> Unit,
    onExportLocal: () -> Unit,
    onImportLocal: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val syncManager = remember { AppGraph.cloudSyncManager }
    val config by syncManager.state.collectAsStateWithLifecycle()

    var showRestoreInput by remember { mutableStateOf(false) }
    var restoreCodeInput by remember { mutableStateOf("") }
    var revealCode by remember { mutableStateOf(false) }
    var justEnabledHint by remember { mutableStateOf(false) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        syncManager.syncIfPending()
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
                    text = "包含全部番茄钟、随机提示音学习记录与自定义标签；换机或重装都不会丢。",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }

            // ── 1. 免费自动云同步（端到端加密）──────────────────────────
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
                            text = "自动云同步（免费 · 端到端加密）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                        Text(
                            text = when {
                                config.isEnabled && config.pendingUpload ->
                                    "已开启 · 有待补传记录，联网后自动同步"
                                config.isEnabled && config.lastSyncAt > 0L -> {
                                    val t = Instant.ofEpochMilli(config.lastSyncAt)
                                        .atZone(ZoneId.systemDefault())
                                        .format(SYNC_TIME_FMT)
                                    "已开启自动同步 · 上次同步 $t"
                                }
                                config.isEnabled -> "已开启自动同步 · 每次专注结束自动上传"
                                else -> "零注册一键开启，本机 AES-256 加密后再上传"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (!config.isEnabled) {
                    Text(
                        text = "开启后会生成一串专属恢复码，以后每次专注结束自动后台备份；换手机时输入恢复码即可秒找回。云端仅保存密文，任何人都无法查看明文。",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )

                    Button(
                        onClick = {
                            busyAction = "正在生成恢复码并上传当前记录…"
                            statusText = null
                            scope.launch {
                                val (code, res) = syncManager.enableNewSync()
                                revealCode = true
                                justEnabledHint = true
                                when (res) {
                                    is CloudSyncClient.Result.Ok -> {
                                        statusIsError = false
                                        statusText = "已开启自动云同步并完成首次备份！请复制下方恢复码存到微信收藏。"
                                    }
                                    is CloudSyncClient.Result.Error -> {
                                        statusIsError = true
                                        statusText = "已开启自动同步（恢复码已生成），本次上传暂未连通：${res.message}，联网后会自动补传。"
                                    }
                                }
                                copyRecoveryCode(context, code)
                                busyAction = null
                            }
                        },
                        enabled = busyAction == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudUpload,
                            contentDescription = null,
                            modifier = Modifier.size(UiTokens.Size.IconSm),
                        )
                        Spacer(Modifier.size(UiTokens.Spacing.Xs))
                        Text("一键开启自动云同步")
                    }

                    OutlinedButton(
                        onClick = {
                            showRestoreInput = !showRestoreInput
                            statusText = null
                        },
                        enabled = busyAction == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(UiTokens.Size.IconSm),
                        )
                        Spacer(Modifier.size(UiTokens.Spacing.Xs))
                        Text(if (showRestoreInput) "收起恢复码输入" else "已有恢复码？从云端恢复")
                    }
                } else {
                    // ── 已开启状态：恢复码卡片 + 复制 + 操作按钮 ──
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                            .background(cs.surface.copy(alpha = 0.78f))
                            .padding(UiTokens.Spacing.Md),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "我的专属恢复码",
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { revealCode = !revealCode },
                                    modifier = Modifier.size(UiTokens.Size.ContainerSm),
                                ) {
                                    Icon(
                                        imageVector = if (revealCode) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = if (revealCode) "隐藏恢复码" else "显示恢复码",
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(UiTokens.Size.IconSm),
                                    )
                                }
                                TextButton(
                                    onClick = { copyRecoveryCode(context, config.recoveryCode) },
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(UiTokens.Size.IconSm),
                                    )
                                    Spacer(Modifier.size(UiTokens.Spacing.Xs))
                                    Text("复制")
                                }
                            }
                        }

                        Text(
                            text = if (revealCode) {
                                config.recoveryCode
                            } else {
                                CloudSyncCrypto.maskRecoveryCode(config.recoveryCode)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )

                        Text(
                            text = if (justEnabledHint) {
                                "重要：请立刻把这串恢复码存到「微信收藏」或截图保存；换手机时全靠它找回记录。"
                            } else {
                                "换机前请确认已在「微信收藏」保存恢复码，丢失后任何人都无法找回。"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (justEnabledHint) cs.primary else cs.onSurfaceVariant,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        Button(
                            onClick = {
                                busyAction = "正在加密上传学习记录…"
                                statusText = null
                                scope.launch {
                                    when (val res = syncManager.uploadNow()) {
                                        is CloudSyncClient.Result.Ok -> {
                                            statusIsError = false
                                            val kb = (res.value.sizeBytes / 1024.0).coerceAtLeast(0.1)
                                            statusText = "已加密上传到云端（约 %.1f KB）".format(kb)
                                        }
                                        is CloudSyncClient.Result.Error -> {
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
                                busyAction = "正在从云端拉取并合并记录…"
                                statusText = null
                                scope.launch {
                                    when (val res = syncManager.restoreAndBind(config.recoveryCode)) {
                                        is CloudSyncClient.Result.Ok -> {
                                            statusIsError = false
                                            statusText = "已无损恢复 ${res.value.importedSessions} 条记录（跳过重复 ${res.value.skippedDuplicates} 条）"
                                        }
                                        is CloudSyncClient.Result.Error -> {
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
                                showRestoreInput = !showRestoreInput
                                statusText = null
                            },
                            enabled = busyAction == null,
                        ) {
                            Text(if (showRestoreInput) "收起" else "换一个恢复码")
                        }
                        TextButton(
                            onClick = {
                                syncManager.disableSync()
                                revealCode = false
                                justEnabledHint = false
                                showRestoreInput = false
                                statusIsError = false
                                statusText = "已关闭自动云同步（本机所有学习记录不受影响）"
                            },
                            enabled = busyAction == null,
                        ) {
                            Text("关闭同步", color = cs.error)
                        }
                    }
                }

                // ── 输入已有恢复码恢复并绑定 ──────────────────────────
                AnimatedVisibility(
                    visible = showRestoreInput,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                    ) {
                        OutlinedTextField(
                            value = restoreCodeInput,
                            onValueChange = { restoreCodeInput = it },
                            label = { Text("输入恢复码（HP-XXXX-XXXX-XXXX-XXXX）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                busyAction = "正在解密并无损合并云端记录…"
                                statusText = null
                                scope.launch {
                                    when (val res = syncManager.restoreAndBind(restoreCodeInput)) {
                                        is CloudSyncClient.Result.Ok -> {
                                            restoreCodeInput = ""
                                            showRestoreInput = false
                                            justEnabledHint = false
                                            statusIsError = false
                                            statusText = "恢复成功！新增 ${res.value.importedSessions} 条记录（跳过重复 ${res.value.skippedDuplicates} 条），已自动开启同步。"
                                        }
                                        is CloudSyncClient.Result.Error -> {
                                            statusIsError = true
                                            statusText = res.message
                                        }
                                    }
                                    busyAction = null
                                }
                            },
                            enabled = busyAction == null && restoreCodeInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("验证并从云端恢复")
                        }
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
                    text = "导出 JSON 文件保存在手机本机，可存微信收藏或发邮箱留底；恢复时自动去重合并。",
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
