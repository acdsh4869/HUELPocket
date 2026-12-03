package com.huelpocket.app.ui.life

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.huelpocket.app.ui.components.QrScannerScreen
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.huelpocket.app.ui.card.CardUiState
import com.huelpocket.app.ui.card.CardViewModel
import com.huelpocket.app.ui.card.EntryIcon
import com.huelpocket.app.ui.card.LifeCardSection
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.app.ui.web.EmbeddedWebViewScreen
import kotlinx.coroutines.launch
import com.huelpocket.app.ui.web.WebSessionBridge
import com.huelpocket.glassui.GlassButton
import com.huelpocket.glassui.GlassButtonStyle
import com.huelpocket.glassui.GlassTheme

/**
 * 一卡通官方平台入口：必须命中登录路由（裸 /plat/ 对未登录会话会白屏/重定向异常）。
 * 取证（2026-10-30 PC 对比）：裸 /plat/login 与带 loginFrom=h5 服务端响应字节级相同
 * （各 1836B、HTTP 200）——参数不是转圈元凶，保留官方原生跳转同款参数。
 */
private const val CARD_OFFICIAL_URL = "https://yktwx2.huel.edu.cn/plat/login?loginFrom=h5"

private enum class LifeView { Menu, CardWeb, PangguaiScan, PangguaiDevice, PangguaiLogin }

/** 生活页的两个主分组：手风琴单一展开，用 name 存进 rememberSaveable（切 tab 不丢）。 */
private enum class LifeGroup { Card, Pangguai }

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
    var view by remember { mutableStateOf(LifeView.Menu) }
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
        view = LifeView.Menu
    }
    var lastDeviceAt by remember { mutableStateOf(PangguaiStore.readLastAt(context)) }
    val mineState by mineVm.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    androidx.compose.runtime.LaunchedEffect(Unit) { mineVm.init(context) }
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

    // 手风琴：单一展开（展开一组自动收起另一组），首次进入默认展开一卡通；
    // rememberSaveable → 切 tab（saveState/restoreState）回来仍停在同一组
    var expandedGroup by rememberSaveable { mutableStateOf(LifeGroup.Card.name) }
    val cardExpanded = expandedGroup == LifeGroup.Card.name
    val pangguaiExpanded = expandedGroup == LifeGroup.Pangguai.name
    val toggle: (LifeGroup) -> Unit = { group ->
        expandedGroup = if (expandedGroup == group.name) "" else group.name
    }
    // 收起态摘要：胖乖运行中的设备（本机计时优先，其次官方订单）
    val washSummary = washSummaryOf(mineState.localWashes, mineState.machines, mineState.fetchedAt)
    // 最近设备的真实名字（扫码解析成功后由设备页写入）；无名只显示「最近扫码设备」
    val lastDeviceName = remember(lastDeviceCode) { PangguaiStore.readName(context) }

    when (view) {
        LifeView.CardWeb -> {
            EmbeddedWebViewScreen(
                title = "一卡通 · 官方平台",
                subtitle = "登录一次后自动同步余额；充值/缴费/电费查询均在官方页内完成",
                url = CARD_OFFICIAL_URL,
                poolKey = "card_official",
                onBack = { view = LifeView.Menu },
                // 失败卡第二按钮：回到一卡通数据表（重试之外的去处）
                failureExtraActionLabel = "回到一卡通",
                onFailureExtraAction = { view = LifeView.Menu },
                // 只有「采纳了新且未过期的 token」才提示并返回数据表；
                // token 相同/过期（池化 WebView 首次路由就会读到旧 token）不动作，
                // 用户继续留在官方页——杜绝「一进官方页就闪回」
                onSessionToken = { token ->
                    if (token != null && !sessionHandled) {
                        val adopted = cardVm.adoptWebViewToken(token)
                        if (adopted) {
                            sessionHandled = true
                            context.safeToast("已同步登录")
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
                onScanAgain = { view = LifeView.PangguaiScan },
                onPaid = {
                    // 不切页：收银台盖在上面，用户返回时仍停在设备页；
                    // 立刻切走会让 PayAct 处于“后台未 finish”，是残留实例的来源之一
                    mineVm.refresh(context)
                },
                scannedRaw = scannedRaw,
            )
            return
        }
        LifeView.PangguaiScan -> {
            QrScannerScreen(
                title = "扫设备二维码",
                hint = "对准洗衣机上的胖乖二维码（只识别设备，不代下单）",
                onBack = { view = LifeView.Menu },
                // 只接受官方域名链接或合法设备号；其他二维码留在扫码页提示
                acceptFilter = { raw -> isOfficialScan(raw) },
                onRejected = {
                    context.safeToast("这不是胖乖设备码")
                },
                onScanned = { raw ->
                    // 本地记录（只存码，不含身份）→ 直接进设备页查剩余时长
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

    PullToRefreshBox(
        isRefreshing = cardState.loading,
        onRefresh = { cardVm.refresh() },
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState()),
        ) {
            Column(
                Modifier
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Spacer(Modifier.height(8.dp))

                // ── 分组一：一卡通（收起时右侧就是余额，展开才铺开数据行）──
                // GlassCard 的 content 放在 Box 里：标题行和展开区必须自己套 Column，否则叠在同一位置
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        GroupHeader(
                            icon = Icons.Filled.CreditCard,
                            title = "一卡通",
                            expanded = cardExpanded,
                            onToggle = { toggle(LifeGroup.Card) },
                        ) {
                            Text(
                                cardSummaryText(cardState),
                                // 24sp→15sp：分组摘要不是主标题，不该比卡片标题（titleMedium 17sp）更醒目；
                                // titleSmall 本身已是 Medium，再叠 SemiBold 又重了
                                style = MaterialTheme.typography.titleSmall,
                                // 余额仍需可读用 textPrimary；「未登录/登录已过期/同步中」降为次级色
                                color = if (cardState.balanceYuan != null) {
                                    GlassTheme.colors.textPrimary
                                } else {
                                    GlassTheme.colors.textSecondary
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        AnimatedVisibility(
                            visible = cardExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                GroupDivider()
                                LifeCardSection(
                                    vm = cardVm,
                                    onOpenWeb = {
                                        // 每次进入官方页前复位 sessionHandled，避免退出后重登无法自动同步返回
                                        sessionHandled = false
                                        view = LifeView.CardWeb
                                    },
                                )
                            }
                        }
                    }
                }

                // ── 分组二：胖乖生活（收起时右侧是运行设备 + 剩余时间）──
                // 同分组一：content 在 Box 里，必须自己套 Column
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                    GroupHeader(
                        icon = Icons.Filled.LocalLaundryService,
                        title = "胖乖生活",
                        expanded = pangguaiExpanded,
                        onToggle = { toggle(LifeGroup.Pangguai) },
                    ) {
                        WashSummaryText(washSummary)
                    }
                    AnimatedVisibility(
                        visible = pangguaiExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            GroupDivider()

                            // 账号信息压成一行：脱敏手机号 + 弱化的退出/登录操作
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    // 只在真的登录过（有手机号 / 已过期）时展示账号行：
                                    // NotLoggedIn 时上方分组摘要已经写着「未登录」，这里再写一遍是重复
                                    if (mineState.status != WashLoginStatus.NotLoggedIn) {
                                        Text(
                                            when (mineState.status) {
                                                WashLoginStatus.LoggedIn -> maskedPhone(mineState.phone)
                                                // enum 不再穷尽，补 else；不能用 NotLoggedIn -> "" 占位，
                                                // 那会渲染一个空 Text 仍然吃掉行高
                                                else -> "Token 已过期"
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = GlassTheme.colors.textPrimary,
                                        )
                                    }
                                    if (mineState.status != WashLoginStatus.LoggedIn) {
                                        Text(
                                            if (mineState.status == WashLoginStatus.Expired) {
                                                "请重新登录后查看剩余时间"
                                            } else {
                                                "登录后可看剩余时间（只读，不代下单）"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = GlassTheme.colors.textTertiary,
                                        )
                                    }
                                }
                                when (mineState.status) {
                                    // 与一卡通同款：小号 Logout 图标按钮，无障碍标签仍是「退出登录」
                                    WashLoginStatus.LoggedIn -> IconButton(
                                        onClick = { mineVm.logout(context) },
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.Logout,
                                            contentDescription = "退出登录",
                                            tint = GlassTheme.colors.textTertiary,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                    // 非主按钮：展开区里唯一的主按钮是「扫码使用洗衣机」
                                    else -> GlassButton(
                                        onClick = { view = LifeView.PangguaiLogin },
                                    ) {
                                        Text(
                                            if (mineState.status == WashLoginStatus.Expired) {
                                                "重新登录"
                                            } else {
                                                "登录胖乖"
                                            },
                                        )
                                    }
                                }
                            }

                            // 主按钮：展开区唯一的主操作，全宽 Prominent（扫码流程原样不变）
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                GlassButton(
                                    onClick = { view = LifeView.PangguaiScan },
                                    style = GlassButtonStyle.Prominent,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    // 主按钮里的图标不显式着色：跟随按钮自身的 onAccent 内容色
                                    Icon(
                                        Icons.Filled.QrCodeScanner,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Text("扫码使用洗衣机")
                                }
                            }

                            // 我的洗衣机（仅登录后可见；运行中/倒计时/异常/结束/延迟/关门提示全部保留）
                            if (mineState.status != WashLoginStatus.NotLoggedIn) {
                                GroupDivider()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "我的洗衣机",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = GlassTheme.colors.textTertiary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (mineState.stale) {
                                        Text(
                                            "数据可能延迟",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = GlassTheme.colors.textTertiary,
                                        )
                                    }
                                }

                                // 付款成功后的一次性关门提示（每单一次）
                                mineState.doorNotice?.let { notice ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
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

                                when {
                                    mineState.loading && mineState.machines.isEmpty() && mineState.localWashes.isEmpty() -> {
                                        Box(
                                            Modifier.fillMaxWidth().padding(20.dp),
                                            contentAlignment = Alignment.Center,
                                        ) { CircularProgressIndicator() }
                                    }
                                    mineState.machines.isEmpty() && mineState.localWashes.isEmpty() -> {
                                        // 空态只留简短文字，长说明收进下方「使用说明」
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                "暂无使用洗衣机",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = GlassTheme.colors.textPrimary,
                                            )
                                            Text(
                                                "扫码付款后这里会自动倒计时",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = GlassTheme.colors.textTertiary,
                                            )
                                        }
                                    }
                                    else -> {
                                        // 本机计时优先：模式时长是我们自己定的，比官方字段靠谱
                                        mineState.localWashes.forEach { w ->
                                            Row(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        w.machineName + " · " + w.mode,
                                                        style = MaterialTheme.typography.titleMedium,
                                                    )
                                                    Text(
                                                        if (w.abnormal) "设备状态异常 · 疑似订单未关闭"
                                                        else "本地计时 " + w.minutes + " 分钟",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (w.abnormal) GlassTheme.colors.danger
                                                        else GlassTheme.colors.textTertiary,
                                                    )
                                                }
                                                if (w.abnormal) {
                                                    Text(
                                                        "待官方处理",
                                                        style = MaterialTheme.typography.titleMedium,
                                                        color = GlassTheme.colors.danger,
                                                    )
                                                } else {
                                                    TickingRemain(w.endAt()) { remain ->
                                                        Text(
                                                            if (remain > 0) "还剩 ${formatRemainShort(remain)} 洗完"
                                                            else "已结束",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            color = if (remain > 0) GlassTheme.colors.accent
                                                            else GlassTheme.colors.textTertiary,
                                                        )
                                                    }
                                                }
                                                TextButton(onClick = { mineVm.removeLocalTimer(context, w.id) }) {
                                                    Text("结束")
                                                }
                                            }
                                        }
                                        // 官方订单里还有、且不是同一台机器的，继续显示
                                        mineState.machines
                                            .filterNot { m -> mineState.localWashes.any { it.machineName == m.machineName } }
                                            .forEach { m ->
                                            // remainSeconds < 0 = 官方没给结束时间，别硬编倒计时
                                            val unknown = m.remainSeconds < 0
                                            // 结束时刻 = 拉取时刻 + 官方剩余秒数；每秒由叶子组件自走
                                            val endAt = mineState.fetchedAt + m.remainSeconds * 1000L
                                            Row(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        m.machineName,
                                                        style = MaterialTheme.typography.titleMedium,
                                                    )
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
                                                            if (remain > 0) "还剩 ${formatRemainShort(remain)} 洗完"
                                                            else "已结束",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            color = if (remain > 0) GlassTheme.colors.accent
                                                            else GlassTheme.colors.textTertiary,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // 最近设备：整行进原设备详情页。
                            // 只显示 PangguaiStore 里的真实设备名（无名则「最近扫码设备」），
                            // 绝不把扫到的原始 URL / NQT 串摆到界面上。
                            if (lastDeviceCode != null) {
                                GroupDivider()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            scannedRaw = null
                                            view = LifeView.PangguaiDevice
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    EntryIcon(Icons.Filled.History)
                                    Text(
                                        if (lastDeviceName.isBlank()) "最近扫码设备"
                                        else "最近设备 · $lastDeviceName",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = GlassTheme.colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        lastDeviceAt?.let {
                                            DateTimeFormatter.ofPattern("HH:mm")
                                                .withZone(ZoneId.systemDefault())
                                                .format(Instant.ofEpochMilli(it))
                                        } ?: "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = GlassTheme.colors.textTertiary,
                                    )
                                    // 「›」= 跳转新页面（与展开箭头「▶/▾」语义分开）
                                    Text(
                                        "›",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = GlassTheme.colors.textTertiary,
                                        modifier = Modifier.padding(start = 4.dp, end = 2.dp),
                                    )
                                }
                            }

                            // 使用说明：展开区内的次级折叠行，默认收起；
                            // 独立 state，点开/收回都不影响主分组的展开状态
                            var helpExpanded by rememberSaveable { mutableStateOf(false) }
                            GroupDivider()
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) { helpExpanded = !helpExpanded }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                EntryIcon(Icons.AutoMirrored.Filled.HelpOutline)
                                Text(
                                    "使用说明",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = GlassTheme.colors.textSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    if (helpExpanded) "▾" else "▶",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = GlassTheme.colors.textTertiary,
                                )
                            }
                            AnimatedVisibility(
                                visible = helpExpanded,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut(),
                            ) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        "扫码 → 选模式 → 付款，回来后这里按该模式的时长自动倒计时。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = GlassTheme.colors.textSecondary,
                                    )
                                    Text(
                                        "剩余时间以官方订单为准，本机计时只做插值；" +
                                            "官方未给结束时间时显示「使用中」。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = GlassTheme.colors.textTertiary,
                                    )
                                }
                            }
                        }
                    }
                    }
                }

                // 原先一卡通与胖乖各挂一段平台声明，合并成一条
                Text(
                    "余额与设备订单均来自学校官方平台，以平台数据为准。",
                    style = MaterialTheme.typography.bodySmall,
                    color = GlassTheme.colors.textTertiary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                Spacer(Modifier.height(LocalDockClearance.current))
            }
        }
    }
}

/** 一卡通标题行摘要：余额是主要视觉信息，取不到余额时才退回状态文字。 */
private fun cardSummaryText(state: CardUiState): String = when {
    state.balanceYuan != null -> "¥ %.2f".format(state.balanceYuan)
    state.loading -> "同步中…"
    state.needsRelogin -> "登录已过期"
    else -> "未登录"
}

/** 手机号脱敏：138****8000；不足 7 位原样显示，空号回退到「胖乖账号」。 */
private fun maskedPhone(phone: String): String {
    val masked = if (phone.length >= 7) phone.replaceRange(3, 7, "****") else phone
    return masked.ifBlank { "胖乖账号" }
}

/**
 * 胖乖标题行摘要的数据：设备名 + 结束时刻。
 * [endAt] = null 表示没有可倒计时的结束时刻（异常单 / 官方未给结束时间），改显示 [note]。
 */
private class WashSummary(
    val label: String,
    val endAt: Long?,
    val note: String,
    val danger: Boolean = false,
)

/** 本机计时优先（模式时长是我们自己定的），其次官方订单；都没有 = 无运行中设备。 */
private fun washSummaryOf(
    localWashes: List<LocalWash>,
    machines: List<MyMachineRow>,
    fetchedAt: Long,
): WashSummary? {
    val now = System.currentTimeMillis()
    localWashes.firstOrNull { !it.abnormal && it.endAt() > now }?.let {
        return WashSummary(it.machineName + " · " + it.mode, it.endAt(), "")
    }
    localWashes.firstOrNull { it.abnormal }?.let {
        return WashSummary(it.machineName + " · " + it.mode, null, "待官方处理", danger = true)
    }
    machines.firstOrNull()?.let { m ->
        return if (m.remainSeconds >= 0) {
            WashSummary(m.machineName, fetchedAt + m.remainSeconds * 1_000L, "")
        } else {
            WashSummary(m.machineName, null, "使用中")
        }
    }
    return null
}

/**
 * 分组标题行：小图标 + 整行可点（≥48dp），左组名、右关键摘要、末尾展开箭头。
 *
 * 箭头语义固定 ——「▶ / ▾」只表示展开或收起；跳转一律用「›」
 * （见最近设备行与一卡通的「进入官方页面」），两者不混用。
 */
@Composable
private fun GroupHeader(
    icon: ImageVector,
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    summary: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryIcon(icon)
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = GlassTheme.colors.textPrimary,
            maxLines = 1,
        )
        // 摘要吃掉剩余宽度并右对齐：组名短时摘要有足够空间，长设备名则自己省略号
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { summary() }
        Text(
            if (expanded) "▾" else "▶",
            style = MaterialTheme.typography.labelLarge,
            color = GlassTheme.colors.textTertiary,
            // 几何字符 ▶/▾ 右侧自带半格空白、左侧几乎没有，重心偏左；
            // 贴着右边距时看起来像「顶出去」，给 4dp 起始间距把它推回来
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/** 胖乖标题行右侧摘要；倒计时只活在 [TickingRemain] 叶子里，整页不跟着每秒重组。 */
@Composable
private fun WashSummaryText(summary: WashSummary?) {
    if (summary == null) {
        Text(
            "暂无使用设备",
            style = MaterialTheme.typography.bodyMedium,
            color = GlassTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    Column(horizontalAlignment = Alignment.End) {
        Text(
            summary.label,
            style = MaterialTheme.typography.labelSmall,
            color = GlassTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val endAt = summary.endAt
        if (endAt == null) {
            Text(
                summary.note,
                style = MaterialTheme.typography.bodyMedium,
                color = if (summary.danger) {
                    GlassTheme.colors.danger
                } else {
                    GlassTheme.colors.textSecondary
                },
            )
        } else {
            TickingRemain(endAt) { remain ->
                Text(
                    if (remain > 0) "还剩 " + formatRemainShort(remain) else "已结束",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (remain > 0) GlassTheme.colors.accent else GlassTheme.colors.textTertiary,
                )
            }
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
    return t.matches(Regex("^[A-Za-z0-9:_-]{6,64}$"))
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
