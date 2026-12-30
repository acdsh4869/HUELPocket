package com.huelpocket.app.ui.campus

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.auth.CampusCredentials
import com.huelpocket.app.data.auth.resolveEffectiveCasCredentials
import com.huelpocket.app.ui.components.LiquidInkSwitch
import com.huelpocket.app.ui.web.WebCookiePersistence
import com.huelpocket.app.ui.web.maskAccount
import com.huelpocket.glassui.GlassTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 账号与免登中心的纯数据快照（与 Compose 解耦，便于单测汇总口径）。
 */
internal data class AccountCenterSnapshot(
    val easLoggedIn: Boolean = false,
    val easAccount: String? = null,
    val hasEasRefreshCreds: Boolean = false,
    val cardSessionActive: Boolean = false,
    val cardExpired: Boolean = false,
    val cardRemainingMillis: Long = 0L,
    val cardSavedAccount: String? = null,
    val librarySessionActive: Boolean = false,
    val campusPaySessionActive: Boolean = false,
    val pangguaiLoggedIn: Boolean = false,
    val pangguaiPhone: String = "",
    val campusCreds: CampusCredentials = CampusCredentials(),
) {
    /** 四大核心账号中当前处于在线/保活态的数量（0..4） */
    val activeAccountCount: Int
        get() = listOf(
            easLoggedIn,
            cardSessionActive && !cardExpired,
            librarySessionActive,
            pangguaiLoggedIn,
        ).count { it }

    val hasAnyAutofillCredentials: Boolean
        get() = campusCreds.casAccount.isNotBlank() ||
            campusCreds.casPassword.isNotBlank() ||
            !cardSavedAccount.isNullOrBlank()
}

/** 格式化一卡通令牌剩余时长（纯函数，可单测）。 */
internal fun formatCardRemainingDuration(remainingMillis: Long): String {
    if (remainingMillis <= 0L) return "已过期"
    val totalMinutes = remainingMillis / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours >= 24L -> "约 ${hours / 24L} 天"
        hours >= 1L -> "约 ${hours} 小时"
        minutes >= 1L -> "约 ${minutes} 分钟"
        else -> "不足 1 分钟"
    }
}

/** 提取头像圆形底托展示的姓氏首字（纯函数，可单测）；无姓名时返回 null 回退人物图标。 */
internal fun accountAvatarInitial(name: String?): String? =
    name?.trim()?.takeIf { it.isNotEmpty() }?.substring(0, 1)

/** 拼出个人账号主卡的学院/专业/班级/年级副行（纯函数，可单测）。 */
internal fun formatProfileSubtitle(
    college: String?,
    major: String?,
    clazz: String?,
    grade: String?,
): String = buildList {
    college?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
    major?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
    clazz?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
    grade?.trim()?.takeIf { it.isNotEmpty() }?.let { add("$it 级") }
}.joinToString(" · ")

/** 个人账号主卡底部的实时保活摘要行（纯函数，可单测）。 */
internal fun buildAccountCardStatusLine(snapshot: AccountCenterSnapshot): String {
    val active = snapshot.activeAccountCount
    return if (active > 0) {
        "已保活 $active/4 项 · 凭证与免登管理"
    } else {
        "查看一卡通 / 图书馆 / 胖乖与免登凭证"
    }
}

/** 设置页「账号与免登中心」入口副标题汇总（纯函数，可单测）。 */
internal fun buildAccountCenterSummary(snapshot: AccountCenterSnapshot): String {
    val active = snapshot.activeAccountCount
    return if (active > 0) {
        "已保活 $active/4 项 · 统一凭证与一键填入"
    } else {
        "集中查看各校园账号与免登凭证"
    }
}

/**
 * 在 IO 线程采集四个加密仓库状态快照。
 *
 * [includeWebCookies] 默认 false：被动进入设置页时不触碰 `CookieManager.getInstance()`，
 * 避免无故冷启动 30–60MB Chromium 内核；仅在用户实际打开「账号与免登中心」弹窗时传 true。
 */
internal suspend fun loadAccountCenterSnapshot(
    @Suppress("UNUSED_PARAMETER") context: Context,
    includeWebCookies: Boolean = false,
): AccountCenterSnapshot =
    withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val easLogged = AppGraph.authRepository.isLoggedInAsync()
        val easAcc = AppGraph.tokenStore.zfAccount
        val easRefresh = AppGraph.refreshCredentialVault.read()

        val cardSession = AppGraph.cardCredentialVault.readSession()
        val cardRemaining = if (cardSession != null) cardSession.expiresAt - now else 0L
        val cardExpired = cardSession != null && cardRemaining <= 0L
        val cardAcc = AppGraph.cardCredentialVault.readSavedAccount()

        val pangguai = AppGraph.pangguaiAuth
        val pgToken = pangguai.readToken()
        val pgPhone = pangguai.readPhone()

        val campus = AppGraph.campusCredentialVault.read()
        val libActive = if (includeWebCookies) WebCookiePersistence.hasLibraryOrCasSession() else false
        val payActive = if (includeWebCookies) WebCookiePersistence.hasCampusPaySession() else false

        AccountCenterSnapshot(
            easLoggedIn = easLogged,
            easAccount = easAcc ?: easRefresh?.first,
            hasEasRefreshCreds = easRefresh != null,
            cardSessionActive = cardSession != null,
            cardExpired = cardExpired,
            cardRemainingMillis = cardRemaining.coerceAtLeast(0L),
            cardSavedAccount = cardAcc,
            librarySessionActive = libActive,
            campusPaySessionActive = payActive,
            pangguaiLoggedIn = !pgToken.isNullOrBlank(),
            pangguaiPhone = pgPhone,
            campusCreds = campus,
        )
    }

private enum class StatusTone { ACTIVE, WARN, NEUTRAL }

/**
 * 设置页「账号与免登中心」底部面板。
 *
 * 集中展示教务 / 一卡通 / 图书馆 / 胖乖四个账号的在线与跨更新保活状态，
 * 并允许用户配置或清空纯本机硬件加密的「一键填入」凭证（绝不上传、不进备份）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountCenterSheet(
    onDismiss: () -> Unit,
    onOpenEasLogin: () -> Unit,
    onManageEasAccount: () -> Unit = {},
    onOpenDiagnostics: (() -> Unit)? = null,
    onSnapshotChanged: (AccountCenterSnapshot) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var snapshot by remember { mutableStateOf(AccountCenterSnapshot()) }
    var editingCas by remember { mutableStateOf(false) }
    var editingCardAccount by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            val loaded = try {
                loadAccountCenterSnapshot(context, includeWebCookies = true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                return@launch
            }
            snapshot = loaded
            onSnapshotChanged(loaded)
        }
    }

    LaunchedEffect(Unit) { reload() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = scheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ── 顶栏 ────────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "账号与免登中心",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onSurface,
                    )
                    Text(
                        text = "凭据仅本机加密保存，不上传、不进备份",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                onOpenDiagnostics?.let { openDiag ->
                    TextButton(onClick = {
                        onDismiss()
                        openDiag()
                    }) {
                        Text("诊断", style = MaterialTheme.typography.labelMedium)
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }

            // ── 区块一：四大账号保活状态 ─────────────────────────────────
            SectionCard(title = "账号与跨更新保活状态") {
                val easAccLabel = snapshot.easAccount?.takeIf { it.isNotBlank() }?.let(::maskAccount)
                AccountStatusRow(
                    title = "教务系统（正方）",
                    subtitle = when {
                        snapshot.easLoggedIn && snapshot.hasEasRefreshCreds ->
                            "${easAccLabel ?: "已登录"} · 支持 302 静默续登与一键填入"
                        snapshot.easLoggedIn ->
                            "${easAccLabel ?: "已登录"} · 建议从原生页登一次以启用自动续登"
                        else -> "未登录 · 点击前往登录课表账号"
                    },
                    badge = if (snapshot.easLoggedIn) "已登录" else "未登录",
                    tone = if (snapshot.easLoggedIn) StatusTone.ACTIVE else StatusTone.NEUTRAL,
                    actionLabel = if (snapshot.easLoggedIn) "切换/退出" else "去登录",
                    onAction = {
                        onDismiss()
                        if (snapshot.easLoggedIn) {
                            onManageEasAccount()
                        } else {
                            onOpenEasLogin()
                        }
                    },
                )
                ThinDivider()

                AccountStatusRow(
                    title = "一卡通（新中新）",
                    subtitle = when {
                        snapshot.cardSessionActive && !snapshot.cardExpired ->
                            "已同步 · 令牌预计剩余 ${formatCardRemainingDuration(snapshot.cardRemainingMillis)}"
                        snapshot.cardExpired ->
                            "令牌已过期 · 去生活页点官方平台即可一键填学号恢复"
                        else -> "未登录 · 可在生活页点官方平台同步"
                    },
                    badge = when {
                        snapshot.cardSessionActive && !snapshot.cardExpired -> "已同步"
                        snapshot.cardExpired -> "已过期"
                        else -> "未登录"
                    },
                    tone = when {
                        snapshot.cardSessionActive && !snapshot.cardExpired -> StatusTone.ACTIVE
                        snapshot.cardExpired -> StatusTone.WARN
                        else -> StatusTone.NEUTRAL
                    },
                )
                ThinDivider()

                AccountStatusRow(
                    title = "图书馆 / 校园缴费",
                    subtitle = when {
                        snapshot.librarySessionActive && snapshot.campusPaySessionActive ->
                            "图书馆与缴费 Cookie 均已持久保活（更新不清空）"
                        snapshot.librarySessionActive ->
                            "图书馆会话已持久保活 · 预约座位可跳过 CAS 直达"
                        snapshot.campusPaySessionActive ->
                            "校园缴费会话已持久保活（更新不清空）"
                        else -> "登录后自动升级为持久 Cookie，覆盖更新不清空"
                    },
                    badge = if (snapshot.librarySessionActive || snapshot.campusPaySessionActive) "已保活" else "未登录",
                    tone = if (snapshot.librarySessionActive || snapshot.campusPaySessionActive) {
                        StatusTone.ACTIVE
                    } else {
                        StatusTone.NEUTRAL
                    },
                    actionLabel = if (snapshot.librarySessionActive || snapshot.campusPaySessionActive) "清除" else null,
                    onAction = if (snapshot.librarySessionActive || snapshot.campusPaySessionActive) {
                        {
                            scope.launch {
                                withContext(Dispatchers.IO) { WebCookiePersistence.clearCampusWebSessions() }
                                Toast.makeText(context, "已清除图书馆与缴费本地会话", Toast.LENGTH_SHORT).show()
                                reload()
                            }
                        }
                    } else {
                        null
                    },
                )
                ThinDivider()

                val pgPhoneMasked = snapshot.pangguaiPhone.takeIf { it.isNotBlank() }?.let(::maskAccount)
                AccountStatusRow(
                    title = "胖乖生活（洗衣机）",
                    subtitle = if (snapshot.pangguaiLoggedIn) {
                        "${pgPhoneMasked ?: "已登录"} · 长效令牌已加密保存，更新不丢失"
                    } else {
                        "未登录 · 可在生活页「洗衣倒计时」内绑定手机号"
                    },
                    badge = if (snapshot.pangguaiLoggedIn) "已登录" else "未登录",
                    tone = if (snapshot.pangguaiLoggedIn) StatusTone.ACTIVE else StatusTone.NEUTRAL,
                )
            }

            // ── 区块二：WebView 一键填入凭证设置 ─────────────────────────
            SectionCard(title = "登录页「一键填入」凭证") {
                val effectiveCas = resolveEffectiveCasCredentials(
                    campus = snapshot.campusCreds,
                    easCredentials = if (snapshot.hasEasRefreshCreds && !snapshot.easAccount.isNullOrBlank()) {
                        snapshot.easAccount!! to "******"
                    } else {
                        null
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "统一认证复用教务账密",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = scheme.onSurface,
                        )
                        Text(
                            text = if (snapshot.campusCreds.casSameAsEas) {
                                if (effectiveCas != null) {
                                    "图书馆 / 缴费登录页自动复用 ${maskAccount(effectiveCas.first)}"
                                } else {
                                    "登录教务账号后，图书馆 / 缴费即可一键填入"
                                }
                            } else {
                                if (snapshot.campusCreds.casAccount.isNotBlank()) {
                                    "使用独立统一认证账号 ${maskAccount(snapshot.campusCreds.casAccount)}"
                                } else {
                                    "已关闭复用，点击下方单独填写统一认证密码"
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    LiquidInkSwitch(
                        checked = snapshot.campusCreds.casSameAsEas,
                        onCheckedChange = { checked ->
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    AppGraph.campusCredentialVault.setCasSameAsEas(checked)
                                }
                                reload()
                            }
                        },
                    )
                }

                if (!snapshot.campusCreds.casSameAsEas) {
                    Spacer(Modifier.height(10.dp))
                    EditableCredentialRow(
                        label = "独立统一认证账号（CAS）",
                        valueText = if (snapshot.campusCreds.casAccount.isNotBlank()) {
                            maskAccount(snapshot.campusCreds.casAccount)
                        } else {
                            "未设置 · 点击录入"
                        },
                        onClick = { editingCas = true },
                    )
                }

                ThinDivider()

                val effectiveCardAccount = snapshot.cardSavedAccount ?: snapshot.easAccount
                EditableCredentialRow(
                    label = "一卡通官方页一键填学号",
                    valueText = when {
                        !snapshot.cardSavedAccount.isNullOrBlank() ->
                            "已保存独立学号 ${maskAccount(snapshot.cardSavedAccount!!)}"
                        !effectiveCardAccount.isNullOrBlank() ->
                            "默认沿用教务学号 ${maskAccount(effectiveCardAccount)}"
                        else -> "未设置 · 点击录入学号"
                    },
                    onClick = { editingCardAccount = true },
                )
            }

            // ── 区块三：说明与安全清理 ───────────────────────────────────
            Text(
                text = "提示：进入教务、图书馆 CAS、校园缴费或一卡通登录页时，顶栏下方会自动浮出「一键填入」胶囊；遇验证码或安全键盘时不会自动提交，避免触发锁号。",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
            )

            if (snapshot.hasAnyAutofillCredentials || snapshot.librarySessionActive || snapshot.campusPaySessionActive) {
                OutlinedButton(
                    onClick = { confirmClearAll = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = scheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("清除本机一键填入凭证与网页会话", color = scheme.error)
                }
            }
        }
    }

    if (editingCas) {
        CasCredentialEditDialog(
            initialAccount = snapshot.campusCreds.casAccount.ifBlank { snapshot.easAccount.orEmpty() },
            onDismiss = { editingCas = false },
            onSave = { account, password ->
                editingCas = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        AppGraph.campusCredentialVault.saveCas(account, password, sameAsEas = false)
                    }
                    Toast.makeText(context, "已加密保存统一认证凭证", Toast.LENGTH_SHORT).show()
                    reload()
                }
            },
        )
    }

    if (editingCardAccount) {
        CardAccountEditDialog(
            initialAccount = snapshot.cardSavedAccount ?: snapshot.easAccount.orEmpty(),
            onDismiss = { editingCardAccount = false },
            onSave = { account ->
                editingCardAccount = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        AppGraph.cardCredentialVault.saveAccountOnly(account)
                    }
                    Toast.makeText(
                        context,
                        if (account.isBlank()) "已清除独立一卡通学号" else "已加密保存一卡通学号",
                        Toast.LENGTH_SHORT,
                    ).show()
                    reload()
                }
            },
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("清除本机免登凭证与网页会话？") },
            text = {
                Text("将清空统一认证独立凭证、一卡通独立学号以及图书馆/校园缴费的本地持久 Cookie；不会影响本地课表和专注足迹记录。")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearAll = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            AppGraph.campusCredentialVault.clear()
                            AppGraph.cardCredentialVault.clearCredentials()
                            WebCookiePersistence.clearCampusWebSessions()
                        }
                        Toast.makeText(context, "已清除本机免登凭证与网页会话", Toast.LENGTH_SHORT).show()
                        reload()
                    }
                }) {
                    Text("确认清除", color = scheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = GlassTheme.isDark
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surfaceContainerHigh.copy(alpha = if (dark) 0.56f else 0.72f))
            .border(
                width = 1.dp,
                color = scheme.outlineVariant.copy(alpha = if (dark) 0.36f else 0.44f),
                shape = shape,
            )
            .padding(16.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = scheme.primary,
        )
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun ThinDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 10.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

@Composable
private fun AccountStatusRow(
    title: String,
    subtitle: String,
    badge: String,
    tone: StatusTone,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val badgeBg = when (tone) {
        StatusTone.ACTIVE -> scheme.primaryContainer
        StatusTone.WARN -> scheme.errorContainer
        StatusTone.NEUTRAL -> scheme.surfaceVariant
    }
    val badgeFg = when (tone) {
        StatusTone.ACTIVE -> scheme.onPrimaryContainer
        StatusTone.WARN -> scheme.onErrorContainer
        StatusTone.NEUTRAL -> scheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(badgeBg)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun EditableCredentialRow(
    label: String,
    valueText: String,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = scheme.onSurface,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.Rounded.Edit,
            contentDescription = "编辑",
            tint = scheme.primary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun CasCredentialEditDialog(
    initialAccount: String,
    onDismiss: () -> Unit,
    onSave: (account: String, password: String) -> Unit,
) {
    var account by remember { mutableStateOf(initialAccount) }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("独立统一认证凭证") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "用于图书馆 CAS 与校园缴费登录页的一键填入，仅保存在本机硬件加密区。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = account,
                    onValueChange = { account = it.trim().take(32) },
                    label = { Text("学号 / 统一认证账号") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(64) },
                    label = { Text("统一认证密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(account, password) },
                enabled = account.isNotBlank() && password.isNotBlank(),
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun CardAccountEditDialog(
    initialAccount: String,
    onDismiss: () -> Unit,
    onSave: (account: String) -> Unit,
) {
    var account by remember { mutableStateOf(initialAccount) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("一卡通账号（一键填入）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "一卡通官方页密码采用图片安全键盘，此处仅加密保存学号/账号用于一键填入（留空保存即恢复沿用教务学号）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = account,
                    onValueChange = { account = it.trim().take(32) },
                    label = { Text("一卡通学号 / 账号") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(account) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
