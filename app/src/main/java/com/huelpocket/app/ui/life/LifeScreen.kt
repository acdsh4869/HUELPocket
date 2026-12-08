package com.huelpocket.app.ui.life

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.ui.card.CardUiState
import com.huelpocket.app.ui.card.CardViewModel
import com.huelpocket.app.ui.card.cardStatusText
import com.huelpocket.app.ui.components.CardBalanceSkeleton
import com.huelpocket.app.ui.components.PrimaryButton
import com.huelpocket.app.ui.components.QrScannerScreen
import com.huelpocket.app.ui.components.ScrollToTopOnReselect
import com.huelpocket.app.ui.components.rememberCameraPermissionGate
import com.huelpocket.app.ui.components.TertiaryButton
import com.huelpocket.app.ui.components.WashMachineSkeleton
import com.huelpocket.app.ui.components.rememberShowMessage
import com.huelpocket.app.ui.components.skeletonFadeTransition
import com.huelpocket.app.ui.nav.AppRoutes
import com.huelpocket.app.ui.nav.DOCK_CLEARANCE
import com.huelpocket.app.ui.web.EmbeddedWebViewScreen
import com.huelpocket.app.ui.web.WebSessionBridge
import com.huelpocket.bentoui.BentoCard
import com.huelpocket.bentoui.BentoCardStyle
import com.huelpocket.bentoui.BentoGroupLabel
import com.huelpocket.bentoui.BentoIconBox
import com.huelpocket.bentoui.BentoPageHeader
import com.huelpocket.bentoui.BentoPill
import com.huelpocket.bentoui.BentoPillTone
import com.huelpocket.bentoui.BentoSecondaryButton
import com.huelpocket.bentoui.BentoTheme
import com.huelpocket.bentoui.PaperFoldLoader
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/**
 * 一卡通官方平台入口：必须命中登录路由（裸 /plat/ 对未登录会话会白屏/重定向异常）。
 */
private const val CARD_OFFICIAL_URL = "https://yktwx2.huel.edu.cn/plat/login?loginFrom=h5"

private enum class LifeView { Menu, CardWeb, PangguaiScan, PangguaiDevice, PangguaiLogin }

/**
 * 官方页会话桥（WebSessionBridge）：
 * - 正向：App 有 token 时，登录页落地 → 写 sessionStorage → 跳 homeUrl，SPA 重载进已登录态；
 * - 反向：官方页内登录后按兜底链读回 token → adoptWebViewToken 采纳给数据表。
 */
private fun cardSessionBridge(vm: CardViewModel, targetUrl: String? = null) = WebSessionBridge(
    tokenProvider = { vm.currentToken() },
    writeTokenJs = { token ->
        "try{sessionStorage.setItem('access_token','$token');" +
            "sessionStorage.setItem('token_type','bearer');}catch(e){}"
    },
    readTokenJs = """
        (function(){
            var t = sessionStorage.getItem('access_token') ||
                    localStorage.getItem('access_token') || '';
            if (!t) {
                try {
                    var v = JSON.parse(localStorage.getItem('vuex') || '{}');
                    t = (v && v.token) || '';
                } catch (e) {}
            }
            return t || '';
        })()
    """.trimIndent(),
    homeUrl = "https://yktwx2.huel.edu.cn/plat/",
    injectedTargetUrl = targetUrl,
)

/**
 * 生活 Tab（与学习页统一的 Bento 布局，彻底移除手风琴互斥折叠）：
 * 1. 顶部校园一卡通 Hero Bento 大卡：大号等宽余额 + 只读状态徽章 + 官方平台整条入口（未登录时直接引导登录）；
 * 2. 胖乖生活 · 共享洗衣分组：运行中设备 Tint 进度卡（或简洁账号状态/登录卡）；
 * 3. 与学习页一致的 2 列 Bento 操作卡：左「扫码洗衣」、右「我的与最近」；
 * 4. 底部可展开「使用说明」与官方数据源声明。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LifeScreen() {
    val context = LocalContext.current
    val showMessage = rememberShowMessage()
    var view by remember { mutableStateOf(LifeView.Menu) }
    var sessionHandled by remember { mutableStateOf(false) }
    var lastDeviceCode by remember { mutableStateOf(PangguaiStore.readLastCode(context)) }
    var lastDeviceAt by remember { mutableStateOf(PangguaiStore.readLastAt(context)) }
    var scannedRaw by remember { mutableStateOf<String?>(null) }

    val cardVm: CardViewModel = viewModel()
    val cardState by cardVm.state.collectAsStateWithLifecycle()
    val mineVm: PangguaiMineViewModel = viewModel()
    val mineState by mineVm.state.collectAsStateWithLifecycle()

    BackHandler(enabled = view != LifeView.Menu) {
        view = LifeView.Menu
    }

    LaunchedEffect(Unit) { mineVm.init(context) }
    LaunchedEffect(mineState.status, mineState.pollSeconds) {
        if (mineState.status == WashLoginStatus.LoggedIn) {
            while (true) {
                delay(mineState.pollSeconds * 1_000L)
                mineVm.refresh(context)
            }
        }
    }

    val lastDeviceName = remember(lastDeviceCode) { PangguaiStore.readName(context) }
    val openWasherScan = rememberCameraPermissionGate(onGranted = { view = LifeView.PangguaiScan })

    when (view) {
        LifeView.CardWeb -> {
            EmbeddedWebViewScreen(
                title = "一卡通 · 官方平台",
                subtitle = "登录一次后自动同步余额；充值/缴费/电费查询均在官方页内完成",
                url = CARD_OFFICIAL_URL,
                poolKey = "card_official",
                onBack = { view = LifeView.Menu },
                failureExtraActionLabel = "回到一卡通",
                onFailureExtraAction = { view = LifeView.Menu },
                onSessionToken = { token ->
                    if (token != null && !sessionHandled) {
                        val adopted = cardVm.adoptWebViewToken(token)
                        if (adopted) {
                            sessionHandled = true
                            showMessage("已同步登录")
                            view = LifeView.Menu
                        }
                    }
                },
                sessionBridge = cardSessionBridge(cardVm),
            )
            return
        }
        LifeView.PangguaiLogin -> {
            PangguaiLoginScreen(
                onBack = { view = LifeView.Menu },
                onLoggedIn = { view = LifeView.Menu },
                vm = mineVm,
            )
            return
        }
        LifeView.PangguaiDevice -> {
            PangguaiDeviceScreen(
                onBack = { view = LifeView.Menu },
                onScanAgain = openWasherScan,
                onPaid = { mineVm.refresh(context) },
                scannedRaw = scannedRaw,
            )
            return
        }
        LifeView.PangguaiScan -> {
            QrScannerScreen(
                title = "扫设备二维码",
                hint = "对准洗衣机上的胖乖二维码（只识别设备，不代下单）",
                onBack = { view = LifeView.Menu },
                acceptFilter = { raw -> isOfficialScan(raw) },
                onRejected = { showMessage("这不是胖乖设备码") },
                onScanned = { raw ->
                    PangguaiStore.saveLastCode(context, raw)
                    lastDeviceCode = raw
                    lastDeviceAt = System.currentTimeMillis()
                    scannedRaw = raw
                    view = LifeView.PangguaiDevice
                },
            )
            return
        }
        LifeView.Menu -> Unit
    }

    val colors = BentoTheme.colors
    val scrollState = rememberScrollState()
    ScrollToTopOnReselect(AppRoutes.LIFE, scrollState)

    val refreshing = cardState.loading || mineState.loading
    val refreshAll = {
        cardVm.refresh()
        if (mineState.status == WashLoginStatus.LoggedIn) {
            mineVm.refresh(context)
        }
    }

    PullToRefreshBox(
        isRefreshing = cardState.loading,
        onRefresh = refreshAll,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 顶部大标题 + 圆形刷新按钮
            BentoPageHeader(
                title = "生活",
                subtitle = {
                    Text(
                        "一卡通余额只读 · 胖乖共享洗衣",
                        color = colors.textSecondary,
                        style = BentoTheme.typography.caption,
                    )
                },
                trailing = {
                    IconButton(
                        onClick = refreshAll,
                        enabled = !refreshing,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(1.dp, colors.borderHairline, CircleShape),
                    ) {
                        if (refreshing) {
                            PaperFoldLoader(size = 20.dp)
                        } else {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "刷新生活数据",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
            )

            // ── 1. 校园一卡通 Hero Bento 大卡（常驻展开，不折叠）──
            CampusCardHeroBento(
                state = cardState,
                onOpenWeb = { view = LifeView.CardWeb },
                onRetry = { cardVm.refresh() },
                onClearSession = { cardVm.clearSession() },
            )

            // ── 2. 胖乖生活 · 共享洗衣 ──
            BentoGroupLabel("胖乖生活 · 共享洗衣")

            // 付款成功后的一次性关门提示（每单一次）
            mineState.doorNotice?.let { notice ->
                BentoCard(
                    style = BentoCardStyle.Tint,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = notice,
                            style = BentoTheme.typography.body,
                            color = colors.accent,
                            modifier = Modifier.weight(1f),
                        )
                        TertiaryButton(onClick = { mineVm.dismissDoorNotice() }) {
                            Text("知道了")
                        }
                    }
                }
            }

            // 运行中设备进度卡 / 胖乖登录状态卡
            PangguaiStatusBento(
                mineState = mineState,
                onOpenLogin = { view = LifeView.PangguaiLogin },
                onLogout = { mineVm.logout(context) },
                onRemoveLocalTimer = { id -> mineVm.removeLocalTimer(context, id) },
            )

            // ── 3. 双列 Bento 操作卡（对齐学习页与原型图：扫码洗衣 / 我的与最近）──
            val lastTimeText = remember(lastDeviceAt) {
                lastDeviceAt?.let {
                    DateTimeFormatter.ofPattern("HH:mm")
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(it))
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 左卡：扫码洗衣
                BentoCard(
                    style = BentoCardStyle.Surface,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 136.dp)
                        .fillMaxHeight(),
                    onClick = openWasherScan,
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        BentoIconBox(
                            containerColor = colors.accentSoft,
                            contentColor = colors.accent,
                        ) {
                            Icon(
                                Icons.Filled.QrCodeScanner,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Column {
                            Text(
                                text = "扫码洗衣",
                                color = colors.textPrimary,
                                style = BentoTheme.typography.cardTitle.copy(fontWeight = FontWeight.Bold),
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "扫机身码快速下单",
                                color = colors.textSecondary,
                                style = BentoTheme.typography.caption.copy(fontSize = 11.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 右卡：我的与最近
                val recentSubtitle = when {
                    lastDeviceCode != null -> {
                        val name = lastDeviceName.ifBlank { "最近扫码设备" }
                        if (lastTimeText != null) "$name · $lastTimeText" else name
                    }
                    mineState.status == WashLoginStatus.LoggedIn ->
                        "${maskedPhone(mineState.phone)} · 已登录"
                    else -> "登录账号 · 查看最近设备"
                }

                BentoCard(
                    style = BentoCardStyle.Surface,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 136.dp)
                        .fillMaxHeight(),
                    onClick = {
                        when {
                            lastDeviceCode != null -> {
                                scannedRaw = null
                                view = LifeView.PangguaiDevice
                            }
                            mineState.status != WashLoginStatus.LoggedIn -> {
                                view = LifeView.PangguaiLogin
                            }
                            else -> {
                                mineVm.refresh(context)
                                showMessage("扫码查看设备后，这里可一键回看最近洗衣机")
                            }
                        }
                    },
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        BentoIconBox(
                            containerColor = colors.warnSoft,
                            contentColor = colors.warn,
                        ) {
                            Icon(
                                Icons.Filled.LocalLaundryService,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Column {
                            Text(
                                text = "我的与最近",
                                color = colors.textPrimary,
                                style = BentoTheme.typography.cardTitle.copy(fontWeight = FontWeight.Bold),
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = recentSubtitle,
                                color = colors.textSecondary,
                                style = BentoTheme.typography.caption.copy(fontSize = 11.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // ── 4. 使用说明与官方数据声明 ──
            var helpExpanded by rememberSaveable { mutableStateOf(false) }
            BentoCard(
                style = BentoCardStyle.Subtle,
                modifier = Modifier.fillMaxWidth(),
                onClick = { helpExpanded = !helpExpanded },
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = "使用说明 · 余额与设备订单均来自学校官方平台",
                            color = colors.textSecondary,
                            style = BentoTheme.typography.caption,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (helpExpanded) "收起" else "展开",
                            color = colors.accent,
                            style = BentoTheme.typography.label,
                        )
                    }
                    AnimatedVisibility(
                        visible = helpExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "· 一卡通仅读取余额与卡状态，充值、电费、挂失均在官方网页内完成。",
                                style = BentoTheme.typography.caption,
                                color = colors.textSecondary,
                            )
                            Text(
                                "· 胖乖扫码 → 选模式 → 付款，回来后按该模式时长自动倒计时。",
                                style = BentoTheme.typography.caption,
                                color = colors.textSecondary,
                            )
                            Text(
                                "· 剩余时间以官方订单为准，本机计时只做插值；官方未给结束时间时显示「使用中」。",
                                style = BentoTheme.typography.caption,
                                color = colors.textTertiary,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(DOCK_CLEARANCE))
        }
    }
}

@Composable
private fun CampusCardHeroBento(
    state: CardUiState,
    onOpenWeb: () -> Unit,
    onRetry: () -> Unit,
    onClearSession: () -> Unit,
) {
    val colors = BentoTheme.colors
    val updatedLabel = remember(state.updatedAt, state.fromCache, state.needsRelogin, state.balanceYuan, state.loading) {
        when {
            state.loading && state.balanceYuan == null -> "同步中…"
            state.needsRelogin -> "会话已过期"
            state.balanceYuan == null -> "未登录"
            state.fromCache -> {
                val hhmm = state.updatedAt?.let { formatHhMm(it) }
                if (hhmm != null) "只读 · 缓存 $hhmm" else "只读 · 缓存"
            }
            state.updatedAt != null -> "只读 · 截至 ${formatHhMm(state.updatedAt)}"
            else -> "只读"
        }
    }
    val pillTone = when {
        state.needsRelogin -> BentoPillTone.Warn
        state.loading && state.balanceYuan == null -> BentoPillTone.Accent
        state.fromCache -> BentoPillTone.Neutral
        state.balanceYuan != null -> BentoPillTone.Neutral
        else -> BentoPillTone.Neutral
    }

    BentoCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 顶部：校园一卡通 + 状态胶囊（+ 异常卡状态提示 / 清除登录图标）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "校园一卡通",
                    color = colors.textSecondary,
                    style = BentoTheme.typography.label,
                    modifier = Modifier.weight(1f),
                )
                if (state.balanceYuan != null) {
                    val status = cardStatusText(state.expiredDate, state.lost)
                    if (status != "正常") {
                        BentoPill(text = status, tone = BentoPillTone.Danger)
                    }
                }
                BentoPill(text = updatedLabel, tone = pillTone)
                if (state.balanceYuan != null && !state.needsRelogin) {
                    IconButton(
                        onClick = onClearSession,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "清除一卡通登录",
                            tint = colors.textTertiary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // 中段：大号余额或引导态
            AnimatedContent(
                targetState = state.loading && state.balanceYuan == null,
                transitionSpec = { skeletonFadeTransition() },
                label = "cardHeroBalance",
            ) { skeleton ->
                when {
                    skeleton -> CardBalanceSkeleton()

                    state.balanceYuan != null -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = "¥",
                                    color = colors.textSecondary,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(bottom = 5.dp),
                                )
                                Text(
                                    text = "%.2f".format(state.balanceYuan),
                                    color = colors.textPrimary,
                                    style = BentoTheme.typography.heroMetric.copy(fontSize = 36.sp),
                                )
                            }
                            Text(
                                text = when {
                                    state.needsRelogin -> "会话已过期，当前显示缓存余额；进入官方页重登一次即可恢复"
                                    state.fromCache -> "展示的是上次同步缓存；充值缴费请走下方官方页面"
                                    else -> "本 App 不做任何资金写操作，充值缴费走官方页面"
                                },
                                color = colors.textSecondary,
                                style = BentoTheme.typography.caption,
                            )
                        }
                    }

                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (state.needsRelogin) "登录已过期" else "未登录一卡通",
                                color = colors.textPrimary,
                                style = BentoTheme.typography.sectionTitle,
                            )
                            Text(
                                text = if (state.needsRelogin) {
                                    "会话已过期，去官方页重新登录一次即可自动同步余额。"
                                } else {
                                    "首次使用请去官方页登录一次，之后自动只读同步余额。"
                                },
                                color = colors.textSecondary,
                                style = BentoTheme.typography.caption,
                            )
                        }
                    }
                }
            }

            // 查询失败时的轻量重试提示（不遮挡已有缓存余额）
            if (state.lastQueryFailed && !state.needsRelogin && state.balanceYuan != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.message ?: "本次同步失败",
                        style = BentoTheme.typography.caption,
                        color = colors.textTertiary,
                        modifier = Modifier.weight(1f),
                    )
                    TertiaryButton(onClick = onRetry) { Text("重试") }
                }
            } else if (!state.message.isNullOrBlank() && !state.lastQueryFailed) {
                Text(
                    text = state.message,
                    style = BentoTheme.typography.caption,
                    color = colors.textTertiary,
                )
            }

            // 底部入口条（已登录 = 原型同款柔灰条；未登录 = 醒目主按钮）
            if (state.balanceYuan != null && !state.needsRelogin) {
                val stripShape = RoundedCornerShape(14.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(stripShape)
                        .background(colors.surfaceSubtle, stripShape)
                        .clickable(role = Role.Button, onClick = onOpenWeb)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "进入官方平台（充值 / 电费 / 流水）",
                        color = colors.textPrimary,
                        style = BentoTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                PrimaryButton(
                    onClick = onOpenWeb,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.needsRelogin) "去官方页重新登录" else "去官方页登录")
                }
            }
        }
    }
}

@Composable
private fun PangguaiStatusBento(
    mineState: PangguaiMineUiState,
    onOpenLogin: () -> Unit,
    onLogout: () -> Unit,
    onRemoveLocalTimer: (Long) -> Unit,
) {
    val colors = BentoTheme.colors

    // 未登录或 Token 过期：简洁 Tint 引导卡
    if (mineState.status != WashLoginStatus.LoggedIn) {
        BentoCard(
            style = BentoCardStyle.Tint,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = if (mineState.status == WashLoginStatus.Expired) "胖乖会话已过期" else "未登录胖乖账号",
                        color = colors.textPrimary,
                        style = BentoTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "登录后自动显示运行中的洗衣机倒计时（只读，不代下单）",
                        color = colors.textSecondary,
                        style = BentoTheme.typography.caption,
                    )
                }
                BentoSecondaryButton(
                    text = if (mineState.status == WashLoginStatus.Expired) "重登" else "登录",
                    onClick = onOpenLogin,
                    height = 36.dp,
                )
            }
        }
        return
    }

    // 已登录：运行中设备进度卡（与原型图一致的蓝底 Tint 进度卡）
    AnimatedContent(
        targetState = mineState.loading && mineState.machines.isEmpty() && mineState.localWashes.isEmpty(),
        transitionSpec = { skeletonFadeTransition() },
        label = "pangguaiRunning",
    ) { skeleton ->
        if (skeleton) {
            BentoCard(style = BentoCardStyle.Tint, modifier = Modifier.fillMaxWidth()) {
                WashMachineSkeleton()
            }
            return@AnimatedContent
        }

        val officialExtra = mineState.machines.filterNot { m ->
            mineState.localWashes.any { it.machineName == m.machineName }
        }
        val hasAny = mineState.localWashes.isNotEmpty() || officialExtra.isNotEmpty()

        if (!hasAny) {
            BentoCard(style = BentoCardStyle.Surface, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "暂无运行中的设备",
                                color = colors.textPrimary,
                                style = BentoTheme.typography.bodyMedium,
                            )
                            if (mineState.stale) {
                                BentoPill(text = "数据延迟", tone = BentoPillTone.Warn)
                            }
                        }
                        Text(
                            text = "${maskedPhone(mineState.phone)} · 扫码付款后这里会自动倒计时",
                            color = colors.textSecondary,
                            style = BentoTheme.typography.caption,
                        )
                    }
                    IconButton(onClick = onLogout, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.Logout,
                            contentDescription = "退出胖乖账号",
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            return@AnimatedContent
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            mineState.localWashes.forEach { w ->
                val totalSeconds = (w.minutes * 60).coerceAtLeast(1)
                BentoCard(style = BentoCardStyle.Tint, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (w.abnormal) "设备状态异常" else "运行中的设备",
                                color = if (w.abnormal) colors.danger else colors.accent,
                                style = BentoTheme.typography.label,
                            )
                            if (w.abnormal) {
                                BentoPill(text = "待官方处理", tone = BentoPillTone.Danger)
                            } else {
                                TickingRemain(w.endAt()) { remain ->
                                    BentoPill(
                                        text = if (remain > 0) "剩余 ${formatRemainShort(remain)}" else "已结束",
                                        tone = if (remain > 0) BentoPillTone.Accent else BentoPillTone.Ok,
                                        showLiveDot = remain > 0,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = w.machineName,
                                color = colors.textPrimary,
                                style = BentoTheme.typography.cardTitle.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (!w.abnormal) {
                                TickingRemain(w.endAt()) { remain ->
                                    val pct = (((totalSeconds - remain).toFloat() / totalSeconds) * 100f)
                                        .toInt()
                                        .coerceIn(0, 100)
                                    Text(
                                        text = "${w.mode} · $pct%",
                                        color = colors.textSecondary,
                                        style = BentoTheme.typography.tabularCaption,
                                    )
                                }
                            } else {
                                Text(
                                    text = "疑似订单未关闭",
                                    color = colors.danger,
                                    style = BentoTheme.typography.caption,
                                )
                            }
                        }

                        if (!w.abnormal) {
                            TickingRemain(w.endAt()) { remain ->
                                val progress = ((totalSeconds - remain).toFloat() / totalSeconds).coerceIn(0.04f, 1f)
                                WashProgressTrack(progress = progress)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${maskedPhone(mineState.phone)} · 本地计时 ${w.minutes} 分钟",
                                color = colors.textTertiary,
                                style = BentoTheme.typography.caption,
                            )
                            TertiaryButton(onClick = { onRemoveLocalTimer(w.id) }) {
                                Text("结束", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            officialExtra.forEach { m ->
                val unknown = m.remainSeconds < 0
                val endAt = mineState.fetchedAt + m.remainSeconds * 1000L
                BentoCard(style = BentoCardStyle.Tint, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "运行中的设备",
                                color = colors.accent,
                                style = BentoTheme.typography.label,
                            )
                            if (unknown) {
                                BentoPill(text = "使用中", tone = BentoPillTone.Accent, showLiveDot = true)
                            } else {
                                TickingRemain(endAt) { remain ->
                                    BentoPill(
                                        text = if (remain > 0) "剩余 ${formatRemainShort(remain)}" else "即将结束",
                                        tone = BentoPillTone.Accent,
                                        showLiveDot = remain > 0,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = m.machineName,
                                color = colors.textPrimary,
                                style = BentoTheme.typography.cardTitle.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (unknown) "官方未给结束时间" else "官方订单同步",
                                color = colors.textSecondary,
                                style = BentoTheme.typography.caption,
                            )
                        }
                        WashProgressTrack(progress = if (unknown) 0.5f else 0.72f)
                    }
                }
            }
        }
    }
}

@Composable
private fun WashProgressTrack(progress: Float) {
    val colors = BentoTheme.colors
    val trackShape = CircleShape
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(trackShape)
            .background(colors.surfaceElevated.copy(alpha = if (colors.isDark) 0.45f else 0.72f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0.04f, 1f))
                .clip(trackShape)
                .background(colors.accent),
        )
    }
}

private fun formatHhMm(millis: Long): String =
    DateTimeFormatter.ofPattern("HH:mm")
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(millis))

/** 手机号脱敏：138****8000；不足 7 位原样显示，空号回退到「胖乖账号」。 */
private fun maskedPhone(phone: String): String {
    val masked = if (phone.length >= 7) phone.replaceRange(3, 7, "****") else phone
    return masked.ifBlank { "胖乖账号" }
}

/** 安全 toast：Activity 销毁中/已销毁不弹（杜绝 BadTokenException），失败静默 */
internal fun Context.safeToast(text: String, duration: Int = android.widget.Toast.LENGTH_SHORT) {
    runCatching {
        val activity = this as? android.app.Activity
        if (activity != null && (activity.isFinishing || activity.isDestroyed)) return
        android.widget.Toast.makeText(this, text, duration).show()
    }
}

/**
 * 最近扫码设备的本地记录：设备码 + 解析出的 goodsId/名称（不含任何身份信息）。
 */
internal object PangguaiStore {
    private const val PREFS = "pangguai_last"
    private const val KEY_CODE = "device_code"
    private const val KEY_AT = "scan_at"
    private const val KEY_GOODS_ID = "goods_id"
    private const val KEY_NAME = "device_name"

    fun saveMachineGoods(context: Context, machineName: String, goodsId: Long) {
        if (machineName.isBlank() || goodsId <= 0) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong("g_" + machineName, goodsId).apply()
    }

    fun readMachineGoods(context: Context): Map<String, Long> {
        val all = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
        return all.mapNotNull { (k, v) ->
            if (k.startsWith("g_") && v is Long) k.removePrefix("g_") to v else null
        }.toMap()
    }

    fun readLastCode(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CODE, null)

    fun readLastAt(context: Context): Long? {
        val at = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_AT, 0L)
        return at.takeIf { it > 0 }
    }

    fun readGoodsId(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_GOODS_ID, 0L)

    fun readName(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_NAME, "").orEmpty()

    fun saveLastCode(context: Context, code: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CODE, code.take(200))
            .putLong(KEY_AT, System.currentTimeMillis())
            .apply()
    }

    fun saveDevice(context: Context, goodsId: Long, name: String) {
        if (goodsId <= 0) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_GOODS_ID, goodsId)
            .putString(KEY_NAME, name.take(60))
            .apply()
    }
}

/** 扫码内容是否合法：官方域名 + 设备参数，或 6~64 位裸设备号 */
internal fun isOfficialScan(raw: String): Boolean {
    val t = raw.trim()
    if (t.isEmpty()) return false
    val lower = t.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) {
        val host = runCatching { java.net.URI(t).host.orEmpty().lowercase() }.getOrDefault("")
        val officialHost = host == "qiekj.com" || host.endsWith(".qiekj.com")
        val hasDeviceParam = t.contains("NQT=", true) ||
            t.contains("SN=", true) ||
            t.contains("IMEI=", true)
        return officialHost && hasDeviceParam
    }
    return t.matches(Regex("^[A-Za-z0-9:_-]{6,64}$"))
}

/**
 * 剩余时间的叶子组件：每秒 tick 只活在这里，不触发整页重组，到点自动停表。
 */
@Composable
private fun TickingRemain(
    endAtMillis: Long,
    content: @Composable (remainSeconds: Int) -> Unit,
) {
    var now by remember(endAtMillis) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endAtMillis) {
        while (true) {
            val left = endAtMillis - System.currentTimeMillis()
            if (left <= 0L) {
                now = System.currentTimeMillis()
                break
            }
            delay(minOf(1_000L, left))
            now = System.currentTimeMillis()
        }
    }
    content(((endAtMillis - now) / 1000L).toInt().coerceAtLeast(0))
}
