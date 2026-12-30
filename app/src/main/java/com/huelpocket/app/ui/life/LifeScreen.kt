package com.huelpocket.app.ui.life

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import com.huelpocket.app.ui.components.PaperFoldLoadingIndicator
import com.huelpocket.app.ui.components.QrScannerScreen
import com.huelpocket.app.ui.components.rememberCameraPermissionGate
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.reminder.LaundryTimerLogic
import com.huelpocket.app.reminder.ReminderNotifications
import com.huelpocket.app.ui.card.CardUiState
import com.huelpocket.app.ui.card.CardViewModel
import com.huelpocket.app.ui.card.LifeCardSection
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.SectionGroupTitle
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.theme.UiTokens
import com.huelpocket.app.ui.web.EmbeddedWebViewScreen
import com.huelpocket.app.ui.web.WebSessionBridge
import com.huelpocket.glassui.GlassTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 一卡通官方平台入口：必须命中登录路由（裸 /plat/ 对未登录会话会白屏/重定向异常）。
 * 取证（2026-10-30 PC 对比）：裸 /plat/login 与带 loginFrom=h5 服务端响应字节级相同
 * （各 1836B、HTTP 200）——参数不是转圈元凶，保留官方原生跳转同款参数。
 */
private const val CARD_OFFICIAL_URL = "https://yktwx2.huel.edu.cn/plat/login?loginFrom=h5"

/**
 * 校园缴费（财务处官方 H5）：hash 路由 SPA，收银台会下发微信/支付宝/云闪付等
 * 自定义 scheme，因此内嵌页需开 [EmbeddedWebViewScreen.allowExternalPaymentSchemes]。
 */
private const val CAMPUS_PAY_URL =
    "https://cwcsf.huel.edu.cn/xysf/aAppPage/index.aspx?type=1#/homeMain/MainPageQfShow"

/** 卡片同步时间：`HH:mm`（热点路径，提升为常量后不再每次调用重建 formatter）。 */
private val CARD_UPDATED_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

/** 裸设备号：6~64 位 `[A-Za-z0-9:_-]`（扫码校验热路径，预先编译）。 */
private val BARE_DEVICE_CODE_REGEX = Regex("^[A-Za-z0-9:_-]{6,64}$")

private enum class LifeView {
    Menu,
    CardWeb,
    PangguaiScan,
    PangguaiDevice,
    PangguaiLogin,
    CampusPayWeb,
}

/**
 * 官方页会话桥（WebSessionBridge）：
 * - 正向：App 有 token 时，登录页落地 → 写 sessionStorage（官方 Vuex 初始化
 *   `token = sessionStorage.getItem("access_token")` 从这恢复会话，app.js @57220
 *   静态证据 + CardDebug 实测 dump 双确认）→ 跳 homeUrl，SPA 重载进已登录态；
 * - 反向：官方页内登录后按兜底链读回 token → adoptWebViewToken 采纳给数据表。
 * token 变化才重注入（injectedToken 比对），上限 2 次防死循环。
 */
private fun cardSessionBridge(vm: CardViewModel, targetUrl: String? = null) = WebSessionBridge(
    tokenProvider = { vm.currentToken() },
    suspendTokenProvider = { vm.awaitToken() },
    writeTokenJs = { token ->
        // 键名实测：ss:access_token / ss:token_type（Login mutation 同款写入）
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
 * 生活 tab：「一卡通」「胖乖生活」两个手风琴分组（单一展开，rememberSaveable 跨 tab 保持）。
 * 收起态标题行右侧就是关键摘要（余额 / 运行中设备与剩余时间），展开态才铺开功能行。
 *
 * 一卡通形态 = 「数据行 + 官方入口」（2026-10-29 简化，2026-11-03 改成分组展开区）：
 * - App 无登录表单：登录在官方页完成，token 回收后数据表自动同步并返回；
 * - 数据表唯一直连接口 = 余额（queryCard，只读），金额只读展示；
 *   （电费侦察链 getAllApps 已删——侦察地址是 JSON API 非页面无法直达，
 *    且为刷新耗时主成分；电费查询统一走官方页内点选）
 * - 充值/缴费/挂失一律走展开区的「进入官方页面 ›」整行，App 内不做任何写接口；
 * - 下拉刷新整页生效，30 秒频控在 CardViewModel 内。
 * - 官方页用 [EmbeddedWebViewScreen]（池化实例 + Cookie 持久化 + 进度条 +
 *   白屏探测兜底），页面内登录一次后免登。
 *
 * 胖乖侦察结论（2026-10-29）：独立 App（com.qiekj.user）+ 微信/支付宝小程序，无 H5
 * → 按分支实现：已装则拉起；未装提示「微信搜索小程序：胖乖生活」并支持一键复制。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LifeScreen() {
    val context = LocalContext.current
    // rememberSaveable：切去微信/支付宝付款时若进程未死仅 Activity 重建，返回后仍留在当前缴费/一卡通页
    var viewName by rememberSaveable { mutableStateOf(LifeView.Menu.name) }
    val view = remember(viewName) {
        runCatching { LifeView.valueOf(viewName) }.getOrDefault(LifeView.Menu)
    }
    fun setLifeView(target: LifeView) {
        viewName = target.name
    }
    // 「已同步 + 自动返回」只执行一次：token 回收是高频回调（路由每次切换都读），
    // 防止页面切换/dispose 过程中连环触发采纳链（重组风暴/闪退根因）
    var sessionHandled by remember { mutableStateOf(false) }
    // 最近扫码的设备码（仅本地记录，不含任何身份信息）
    var lastDeviceCode by remember { mutableStateOf(PangguaiStore.readLastCode(context)) }
    // 刚扫到的码（进设备页时优先用它查询；null = 用本地最近一次）
    var scannedRaw by remember { mutableStateOf<String?>(null) }
    val cardVm: CardViewModel = viewModel()
    val cardState by cardVm.state.collectAsStateWithLifecycle()
    // 胖乖账号（登录后看「我的洗衣机」；只读，不代下单）
    val mineVm: PangguaiMineViewModel = viewModel()

    // 系统返回键：页面内返回上一级（子页），不再直接退出 App
    androidx.activity.compose.BackHandler(enabled = view != LifeView.Menu) {
        setLifeView(LifeView.Menu)
    }
    val mineState by mineVm.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    // 仅由下拉手势触发，避免 15s/60s 静默轮询胖乖订单时把顶部刷新圆圈自己拉下来
    var pullRefreshing by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(pullRefreshing, cardState.loading, mineState.loading) {
        if (pullRefreshing && !cardState.loading && !mineState.loading) {
            pullRefreshing = false
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { mineVm.init(context) }
    // 自动开了倒计时的一次性提示：弹一次 Toast 后消费清零（不重复弹）
    androidx.compose.runtime.LaunchedEffect(mineState.autoStartedNotice) {
        mineState.autoStartedNotice?.let { notice ->
            context.safeToast(notice)
            mineVm.consumeAutoStartedNotice()
        }
    }
    // 已登录时按 pollSeconds 轮询（30s 起，失败自动降频到 60/120s）；
    // 仅在 RESUMED 前台活跃期间轮询，退后台或熄屏自动挂起，避免后台耗电与风控。
    androidx.compose.runtime.LaunchedEffect(mineState.status, mineState.pollSeconds, lifecycleOwner) {
        if (mineState.status == WashLoginStatus.LoggedIn) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    kotlinx.coroutines.delay(mineState.pollSeconds * 1_000L)
                    mineVm.refresh(context)
                }
            }
        }
    }

    // 前台归零兜底：仅存在非异常自动计时时才启动 1Hz 监测，与后台 4303 闹钟互斥（带锁 + 已通知去重）。
    androidx.compose.runtime.LaunchedEffect(lifecycleOwner, mineState.localWashes) {
        if (mineState.localWashes.none { !it.abnormal }) return@LaunchedEffect
        val handled = mutableSetOf<String>()
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                kotlinx.coroutines.delay(1_000L)
                val nowMs = System.currentTimeMillis()
                val due = mineState.localWashes.filter { w ->
                    !w.abnormal && w.endAt() <= nowMs && handled.add(w.id.toString() + ":" + w.endAt())
                }
                if (due.isNotEmpty()) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            com.huelpocket.app.reminder.LaundryReminderScheduler
                                .completeAndNotifyDueAutoWashes(context = context, toleranceMs = 0L)
                        }
                    }
                }
            }
        }
    }

    // 一卡通不再折叠：静态标题行直接铺开数据行（少一次点击才能看到余额）
    // 最近设备的真实名字（扫码解析成功后由设备页写入）；无名只显示「最近扫码设备」
    val lastDeviceName = remember(lastDeviceCode) { PangguaiStore.readName(context) }
    // 胖乖扫码先过相机权限闸门（扫码洗衣入口 + 设备页「再扫一次」共用）
    val cameraGate = rememberCameraPermissionGate { setLifeView(LifeView.PangguaiScan) }

    when (view) {
        LifeView.CardWeb -> {
            EmbeddedWebViewScreen(
                title = "一卡通 · 官方平台",
                subtitle = "支持余额同步与官方充值",
                url = CARD_OFFICIAL_URL,
                poolKey = "card_official",
                onBack = { setLifeView(LifeView.Menu) },
                // 失败卡第二按钮：回到一卡通数据表（重试之外的去处）
                failureExtraActionLabel = "回到一卡通",
                onFailureExtraAction = { setLifeView(LifeView.Menu) },
                // 只有「采纳了新且未过期的 token」才提示并返回数据表；
                // token 相同/过期（池化 WebView 首次路由就会读到旧 token）不动作，
                // 用户继续留在官方页——杜绝「一进官方页就闪回」
                onSessionToken = { token ->
                    if (token != null && !sessionHandled) {
                        val adopted = cardVm.adoptWebViewToken(token)
                        if (adopted) {
                            sessionHandled = true
                            context.safeToast("已同步登录")
                            setLifeView(LifeView.Menu)
                        }
                    }
                },
                sessionBridge = cardSessionBridge(cardVm),
            )
            return
        }
        LifeView.CampusPayWeb -> {
            EmbeddedWebViewScreen(
                title = "校园缴费",
                subtitle = "欠费查询与在线缴费",
                url = CAMPUS_PAY_URL,
                poolKey = "campus_pay",
                onBack = { setLifeView(LifeView.Menu) },
                // 收银台会下发微信/支付宝/云闪付等自定义 scheme，开放拉起
                allowExternalPaymentSchemes = true,
                showOpenInBrowserAction = true,
                failureHint = "请检查网络连接后重试，或点击底部按钮在系统浏览器中打开。",
                failureExtraActionLabel = "用浏览器打开",
                onFailureExtraAction = {
                    try {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(CAMPUS_PAY_URL),
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    } catch (e: Throwable) {
                        context.safeToast("未找到可用的系统浏览器")
                    }
                },
            )
            return
        }
        LifeView.PangguaiLogin -> {
            PangguaiLoginScreen(
                onBack = { setLifeView(LifeView.Menu) },
                onLoggedIn = { setLifeView(LifeView.Menu) },
                vm = mineVm,
            )
            return
        }
        LifeView.PangguaiDevice -> {
            PangguaiDeviceScreen(
                onBack = { setLifeView(LifeView.Menu) },
                onScanAgain = { cameraGate.requestOrRun() },
                onPaid = {
                    // 不切页：收银台盖在上面，用户返回时仍停在设备页；
                    // 立刻切走会让 PayAct 处于“后台未 finish”，是残留实例的来源之一
                    mineVm.refresh(context)
                },
                // 从收银台切回前台：订单有延迟，做 0s/3s/8s 短窗口追查
                onPaymentReturned = { mineVm.pollAfterPayment(context) },
                scannedRaw = scannedRaw,
            )
            return
        }
        LifeView.PangguaiScan -> {
            QrScannerScreen(
                title = "扫设备二维码",
                hint = "对准洗衣机上的胖乖二维码",
                onBack = { setLifeView(LifeView.Menu) },
                // 只接受官方域名链接或合法设备号；其他二维码留在扫码页提示
                acceptFilter = { raw -> isOfficialScan(raw) },
                onRejected = {
                    context.safeToast("这不是胖乖设备码")
                },
                onScanned = { raw ->
                    // 本地记录（只存码，不含身份）→ 直接进设备页查剩余时长
                    PangguaiStore.saveLastCode(context, raw)
                    lastDeviceCode = raw
                    scannedRaw = raw
                    setLifeView(LifeView.PangguaiDevice)
                },
            )
            return
        }
        LifeView.Menu -> Unit
    }

    PullToRefreshBox(
        isRefreshing = pullRefreshing,
        onRefresh = {
            pullRefreshing = true
            cardVm.refresh()
            mineVm.refresh(context)
        },
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = "生活",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(horizontal = UiTokens.Spacing.Lg)
                    .padding(top = UiTokens.Spacing.Md, bottom = UiTokens.Spacing.Xs),
            )

            SectionGroupTitle(
                "校园卡",
                Modifier.padding(horizontal = UiTokens.Spacing.Lg),
                topPadding = UiTokens.Spacing.Md,
            )
            // ── 分组一：一卡通（可展开数据行与官方页直达）──
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = UiTokens.Spacing.Lg)) {
                Column(Modifier.fillMaxWidth()) {
                    // 静态分组标题行：圆形图标徽章 + 组名 + 右对齐「更新于 HH:mm」，没有展开箭头（不可点）
                    // 余额只出现在展开区的数据行里，标题行右侧放同步时间，避免同一屏两个余额
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Md),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(UiTokens.Size.ContainerMd)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CreditCard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(UiTokens.Size.IconMd),
                            )
                        }
                        Text(
                            "一卡通",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            Text(
                                cardUpdatedLabel(cardState),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Column(Modifier.fillMaxWidth()) {
                        GroupDivider()
                        LifeCardSection(
                            vm = cardVm,
                            onOpenWeb = {
                                // 每次进入官方页前复位 sessionHandled，避免退出后重登无法自动同步返回
                                sessionHandled = false
                                setLifeView(LifeView.CardWeb)
                            },
                        )
                    }
                }
            }

            // ── 分组二：胖乖生活（左右双列：扫码洗衣 + 洗衣倒计时模块）──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UiTokens.Spacing.Lg)
                    .padding(top = UiTokens.Spacing.Lg, bottom = UiTokens.Spacing.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "胖乖生活",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                if (mineState.status == WashLoginStatus.LoggedIn) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                    ) {
                        Text(
                            text = maskedPhone(mineState.phone),
                            style = MaterialTheme.typography.labelSmall,
                            color = GlassTheme.colors.textTertiary,
                        )
                        IconButton(
                            onClick = { mineVm.logout(context) },
                            modifier = Modifier.size(UiTokens.Size.ContainerSm),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Logout,
                                contentDescription = "退出登录",
                                tint = GlassTheme.colors.textTertiary,
                                modifier = Modifier.size(UiTokens.Size.IconSm),
                            )
                        }
                    }
                }
            }

            // 付款成功后的一次性关门提示（每单一次）
            mineState.doorNotice?.let { notice ->
                GlassCard(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = UiTokens.Spacing.Lg)
                        .padding(bottom = UiTokens.Spacing.Md),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = UiTokens.Spacing.Lg, vertical = UiTokens.Spacing.Sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = GlassTheme.colors.accent,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { mineVm.dismissDoorNotice() }) {
                            Text("知道了")
                        }
                    }
                }
            }

            val primaryLocalWash = mineState.localWashes.firstOrNull { !it.abnormal }
                ?: mineState.localWashes.firstOrNull()
            val officialDistinct = mineState.machines.filterNot { m ->
                mineState.localWashes.any { it.machineName == m.machineName }
            }
            val primaryOfficialMachine = if (primaryLocalWash == null) {
                officialDistinct.firstOrNull()
            } else {
                null
            }
            val extraLocalWashes = if (primaryLocalWash != null) {
                mineState.localWashes.filter { it.id != primaryLocalWash.id }
            } else {
                emptyList()
            }
            val extraOfficialMachines = if (primaryOfficialMachine != null) {
                officialDistinct.drop(1)
            } else {
                officialDistinct
            }

            // 右卡整卡点击：仅空闲且有最近扫码设备时生效（未登录也可以，设备页内会引导登录）；
            // 运行中不抢卡片点击，把点击留给内部的胶囊按钮
            val openLastDevice: (() -> Unit)? = if (
                primaryLocalWash == null &&
                primaryOfficialMachine == null &&
                lastDeviceCode != null
            ) {
                {
                    scannedRaw = null
                    setLifeView(LifeView.PangguaiDevice)
                }
            } else {
                null
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UiTokens.Spacing.Lg)
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Md),
            ) {
                // 左卡：扫码洗衣（与首页 Bento 同一套 40.dp 圆徽标 + 5% 水印）
                GlassCard(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 160.dp),
                    onClick = { cameraGate.requestOrRun() },
                ) {
                    Box(Modifier.fillMaxSize().clipToBounds()) {
                        Icon(
                            imageVector = Icons.Filled.QrCodeScanner,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = UiTokens.Spacing.Lg, y = UiTokens.Spacing.Lg)
                                .size(100.dp),
                        )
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
                                    imageVector = Icons.Filled.QrCodeScanner,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(UiTokens.Size.IconMd),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs)) {
                                Text(
                                    text = "扫码洗衣",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "洗衣机扫码启动",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // 右卡：洗衣倒计时（与左卡「扫码洗衣」同一套 Bento 解剖：
                // 40.dp 圆徽标 + 5% 底纹水印 + 标题/副标题；运行中则换成 tnum 倒计时读数 + 胶囊按钮）
                GlassCard(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 160.dp),
                    onClick = openLastDevice,
                ) {
                    Box(Modifier.fillMaxSize().clipToBounds()) {
                        Icon(
                            imageVector = Icons.Filled.Timer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = 16.dp, y = 16.dp)
                                .size(100.dp),
                        )
                        when {
                            mineState.loading &&
                                mineState.machines.isEmpty() &&
                                mineState.localWashes.isEmpty() -> {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    PaperFoldLoadingIndicator(size = 40.dp)
                                }
                            }
                            primaryLocalWash != null -> Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (primaryLocalWash.abnormal) {
                                                    GlassTheme.colors.danger
                                                } else {
                                                    MaterialTheme.colorScheme.primary
                                                },
                                            ),
                                    )
                                    Text(
                                        text = "洗衣倒计时",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (primaryLocalWash.abnormal) {
                                            GlassTheme.colors.danger
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (primaryLocalWash.abnormal) {
                                        Text(
                                            text = "待官方处理",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = GlassTheme.colors.danger,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    } else {
                                        TickingRemain(primaryLocalWash.endAt()) { remain ->
                                            Text(
                                                text = if (remain > 0) {
                                                    LaundryTimerLogic.formatCountdown(remain)
                                                } else {
                                                    "即将结束"
                                                },
                                                style = MaterialTheme.typography.headlineSmall
                                                    .copy(fontFeatureSettings = "tnum"),
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${primaryLocalWash.machineName} · ${primaryLocalWash.mode}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                                ) {
                                    if (!primaryLocalWash.abnormal) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                                .clickable(role = Role.Button) {
                                                    mineVm.extendLocalTimer(context, primaryLocalWash.id, 5)
                                                }
                                                .padding(vertical = UiTokens.Spacing.Sm),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "+5 分",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                                            .clickable(role = Role.Button) {
                                                mineVm.removeLocalTimer(context, primaryLocalWash.id)
                                            }
                                            .padding(vertical = UiTokens.Spacing.Sm),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "结束",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            primaryOfficialMachine != null -> {
                                val unknown = primaryOfficialMachine.remainSeconds < 0
                                val endAt = mineState.fetchedAt + primaryOfficialMachine.remainSeconds * 1_000L
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary),
                                        )
                                        Text(
                                            text = if (mineState.stale) "倒计时 · 稍候同步" else "洗衣倒计时",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        if (unknown) {
                                            Text(
                                                text = "使用中",
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                            )
                                        } else {
                                            TickingRemain(endAt) { remain ->
                                                Text(
                                                    text = if (remain > 0) formatRemainShort(remain) else "已结束",
                                                    style = MaterialTheme.typography.headlineSmall
                                                        .copy(fontFeatureSettings = "tnum"),
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (remain > 0) {
                                                        MaterialTheme.colorScheme.onSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                        Text(
                                            text = if (unknown) {
                                                "${primaryOfficialMachine.machineName} · 官方未给结束时间"
                                            } else {
                                                primaryOfficialMachine.machineName
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                                .clickable(role = Role.Button) { mineVm.refresh(context) }
                                                .padding(vertical = UiTokens.Spacing.Sm),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "刷新",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        if (lastDeviceCode != null) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(UiTokens.Radius.CardInner))
                                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                                                    .clickable(role = Role.Button) {
                                                        scannedRaw = null
                                                        setLifeView(LifeView.PangguaiDevice)
                                                    }
                                                    .padding(vertical = UiTokens.Spacing.Sm),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = "设备 ›",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            else -> Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(UiTokens.Spacing.Lg),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(UiTokens.Size.ContainerMd)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Timer,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(UiTokens.Size.IconMd),
                                        )
                                    }
                                    // 右上角只留一枚极轻胶囊：未登录=登录/重登，已登录=最近扫码设备
                                    if (mineState.status != WashLoginStatus.LoggedIn) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                                .clickable(role = Role.Button) { setLifeView(LifeView.PangguaiLogin) }
                                                .padding(horizontal = UiTokens.Spacing.Sm, vertical = UiTokens.Spacing.Xs),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (mineState.status == WashLoginStatus.Expired) {
                                                    "重登 ›"
                                                } else {
                                                    "登录 ›"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                            )
                                        }
                                    } else if (lastDeviceCode != null) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f))
                                                .clickable(role = Role.Button) {
                                                    scannedRaw = null
                                                    setLifeView(LifeView.PangguaiDevice)
                                                }
                                                .padding(horizontal = UiTokens.Spacing.Sm, vertical = UiTokens.Spacing.Xs),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "最近 ›",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs)) {
                                    Text(
                                        text = "洗衣倒计时",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (
                                            lastDeviceCode != null &&
                                            lastDeviceName.isNotBlank() &&
                                            mineState.status == WashLoginStatus.LoggedIn
                                        ) {
                                            "暂无运行 · $lastDeviceName"
                                        } else {
                                            "暂无运行中"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 并发运行中的其余洗衣机列表（若有第二台及以上）
            if (extraLocalWashes.isNotEmpty() || extraOfficialMachines.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                GlassCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Column(Modifier.fillMaxWidth()) {
                        extraLocalWashes.forEachIndexed { idx, w ->
                            if (idx > 0) GroupDivider()
                            LocalWashRow(
                                wash = w,
                                onExtend = { mineVm.extendLocalTimer(context, w.id, 5) },
                                onEnd = { mineVm.removeLocalTimer(context, w.id) },
                            )
                        }
                        extraOfficialMachines.forEachIndexed { idx, m ->
                            if (idx > 0 || extraLocalWashes.isNotEmpty()) GroupDivider()
                            val unknown = m.remainSeconds < 0
                            val endAt = mineState.fetchedAt + m.remainSeconds * 1_000L
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(m.machineName, style = MaterialTheme.typography.titleMedium)
                                    if (unknown) {
                                        Text(
                                            "官方未给结束时间",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = GlassTheme.colors.textTertiary,
                                        )
                                    } else {
                                        TickingRemain(endAt) { remain ->
                                            Text(
                                                if (remain > 0) "正在使用" else "即将结束",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = GlassTheme.colors.textTertiary,
                                            )
                                        }
                                    }
                                }
                                if (unknown) {
                                    Text(
                                        "使用中",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = GlassTheme.colors.textTertiary,
                                    )
                                } else {
                                    TickingRemain(endAt) { remain ->
                                        Text(
                                            if (remain > 0) "还剩 ${formatRemainShort(remain)} 洗完" else "已结束",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (remain > 0) GlassTheme.colors.accent else GlassTheme.colors.textTertiary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── 分组三：财务服务（全宽轻薄横向玻璃卡，与顶部一卡通宽卡 + 中间双列 Bento
            // 形成工字形对称结构；样式复用学习页「教务系统」卡片规范）──
            SectionGroupTitle("财务服务", Modifier.padding(horizontal = UiTokens.Spacing.Lg))
            GlassCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = UiTokens.Spacing.Lg),
                onClick = { setLifeView(LifeView.CampusPayWeb) },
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
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ReceiptLong,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(UiTokens.Size.IconMd),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Xs),
                    ) {
                        Text(
                            text = "校园缴费",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "欠费查询与在线缴费",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "进入 ›",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(UiTokens.Radius.Pill))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = UiTokens.Spacing.Md, vertical = UiTokens.Spacing.Xs),
                    )
                }
            }

            Spacer(Modifier.height(LocalDockClearance.current))
        }
    }
}

/** 一卡通标题行右侧的同步时间：余额已经进了数据行，这里只交代「数据多新」。 */
private fun cardUpdatedLabel(state: CardUiState): String {
    val at = state.updatedAt
    return when {
        at != null -> "更新于 " + CARD_UPDATED_TIME_FMT
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(at))
        state.loading -> "同步中…"
        else -> ""
    }
}

/** 手机号脱敏：138****8000；不足 7 位原样显示，空号回退到「胖乖账号」。 */
private fun maskedPhone(phone: String): String {
    val masked = if (phone.length >= 7) phone.replaceRange(3, 7, "****") else phone
    return masked.ifBlank { "胖乖账号" }
}


/**
 * 「我的洗衣机」里一台自动识别的洗衣机行：
 * 机器名 · 模式 + 剩余 `mm:ss` + 预计 `HH:mm` 完成 +「到点提醒已开启」+ 顺延 / 结束。
 *
 * 每秒 tick 只活在 [TickingRemain] 叶子里；异常单不给倒计时也不给顺延。
 */
@Composable
private fun LocalWashRow(
    wash: LocalWash,
    onExtend: () -> Unit,
    onEnd: () -> Unit,
) {
    val exactAlarmOk = ReminderNotifications.canScheduleExactAlarms(LocalContext.current)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                wash.machineName + " · " + wash.mode,
                style = MaterialTheme.typography.titleMedium,
            )
            if (wash.abnormal) {
                Text(
                    "设备状态异常 · 疑似订单未关闭",
                    style = MaterialTheme.typography.labelSmall,
                    color = GlassTheme.colors.danger,
                )
            } else {
                TickingRemain(wash.endAt()) { remain ->
                    Text(
                        "还剩 ${LaundryTimerLogic.formatCountdown(remain)} · 预计 " +
                            LaundryTimerLogic.formatEndClock(wash.endAt()) + " 完成",
                        style = MaterialTheme.typography.labelSmall,
                        color = GlassTheme.colors.textTertiary,
                    )
                }
                Text(
                    if (exactAlarmOk) "到点提醒已开启" else "到点提醒已开启（息屏可能延迟）",
                    style = MaterialTheme.typography.labelSmall,
                    color = GlassTheme.colors.positive,
                )
            }
        }
        if (wash.abnormal) {
            Text(
                "待官方处理",
                style = MaterialTheme.typography.titleMedium,
                color = GlassTheme.colors.danger,
            )
        } else {
            TextButton(onClick = onExtend) {
                Text("+5 分钟", style = MaterialTheme.typography.labelMedium)
            }
        }
        TextButton(onClick = onEnd) {
            Text("结束", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** 组内分隔线：与一卡通数据行的 TableDivider 同一配方，一张卡里线条保持一致。 */
@Composable
private fun GroupDivider() {
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(0.5.dp)
            .background(GlassTheme.colors.textTertiary.copy(alpha = 0.25f)),
    )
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
 *
 * goodsId 是查「剩余时长」的钥匙——`goods/normal/details` 匿名可用，返回 remainTime 秒数，
 * 所以「我的洗衣机」拿它做实时剩余时间，比拿订单字段估算准。
 */
internal object PangguaiStore {
    private const val PREFS = "pangguai_last"
    private const val KEY_CODE = "device_code"
    private const val KEY_AT = "scan_at"
    private const val KEY_GOODS_ID = "goods_id"
    private const val KEY_NAME = "device_name"

    /** 机器名 → goodsId 映射：计时校准要按机器查设备详情，订单里没有 goodsId */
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

    /** 上次扫码设备的 goodsId（0 = 未知） */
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

    /** 扫码解析成功后补写设备标识，供「我的洗衣机」查实时剩余时长 */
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
    return BARE_DEVICE_CODE_REGEX.matches(t)
}

/**
 * 剩余时间的**叶子组件**：每秒的 tick 只活在这里。
 *
 * 之前 `nowTick` 挂在 LifeScreen 上，每秒一次会让整屏（卡片/按钮/扫码行/列表）全部重组；
 * 现在每秒只有本组件重组，内部只画一个 Text（机器行还有一个副标题）。
 * 到点自动停表，不再空转。
 *
 * @param endAtMillis 结束时刻（epoch ms）
 * @param content 拿到当前剩余秒数后画什么（只应包含 Text）
 */
@Composable
private fun TickingRemain(
    endAtMillis: Long,
    content: @Composable (remainSeconds: Int) -> Unit,
) {
    var now by remember(endAtMillis) { mutableStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(endAtMillis) {
        while (true) {
            val left = endAtMillis - System.currentTimeMillis()
            if (left <= 0L) {
                now = System.currentTimeMillis()
                break
            }
            kotlinx.coroutines.delay(minOf(1_000L, left))
            now = System.currentTimeMillis()
        }
    }
    content(((endAtMillis - now) / 1000L).toInt().coerceAtLeast(0))
}
