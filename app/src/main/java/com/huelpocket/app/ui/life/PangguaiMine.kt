package com.huelpocket.app.ui.life

import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.huelpocket.app.BuildConfig
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.core.crypto.EncryptedPrefs
import com.huelpocket.app.data.ecard.PangguaiClient
import com.huelpocket.app.reminder.LaundryReminderScheduler
import com.huelpocket.app.reminder.LaundryTimerLogic
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.PaperFoldLoadingIndicator
import com.huelpocket.app.ui.nav.HideBottomDockWhileActive
import com.huelpocket.glassui.GlassIconButton
import com.huelpocket.glassui.GlassTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 胖乖账号令牌（本机加密存储，仅 token + 手机号，不存密码、不打日志）。
 *
 * 与一卡通 [com.huelpocket.app.data.ecard.CardCredentialVault] 同标准：
 * EncryptedSharedPreferences + Tink 主密钥（Android Keystore 保护），
 * 只留本机，不进日志/备份/网络上传。
 */
class PangguaiAuth(context: Context) {

    private val prefs: SharedPreferences by lazy {
        EncryptedPrefs.createOrRecover(context, "pangguai_auth")
    }

    fun readToken(): String? = prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun readPhone(): String = prefs.getString(KEY_PHONE, "").orEmpty()

    fun save(token: String, phone: String) {
        prefs.edit().putString(KEY_TOKEN, token).putString(KEY_PHONE, phone).apply()
    }

    /** 清除本地凭据（token + 手机号） */
    fun clear() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_PHONE).apply()
    }

    private companion object {
        const val KEY_TOKEN = "token"
        const val KEY_PHONE = "phone"
    }
}

/** 登录状态（任务要求三态） */
enum class WashLoginStatus { NotLoggedIn, LoggedIn, Expired }

/** 「我的洗衣机」一行（设备状态表） */
data class MyMachineRow(
    val machineName: String,
    /** 抓取时的剩余秒数（界面用本地时钟递减，不每秒请求）；-1 = 官方未给结束时间 */
    val remainSeconds: Int,
    /** 预计结束时间（毫秒；0 = 未知），用于排本地「洗完提醒」 */
    val endAtMillis: Long = 0L,
)

data class PangguaiMineUiState(
    val status: WashLoginStatus = WashLoginStatus.NotLoggedIn,
    val phone: String = "",
    val loading: Boolean = false,
    val sendingCode: Boolean = false,
    val codeSent: Boolean = false,
    /** 发送成功递增计数，驱动倒计时在重发后可靠重新开始 */
    val codeSendTick: Int = 0,
    /** 登录验证失败递增计数，驱动验证码四格抖动与自动清空 */
    val loginErrorTick: Int = 0,
    val machines: List<MyMachineRow> = emptyList(),
    /** 数据抓取时刻（本地倒计时基准） */
    val fetchedAt: Long = 0L,
    /** 本次刷新失败 → 展示缓存并标注「数据可能延迟」 */
    val stale: Boolean = false,
    val message: String? = null,
    /** 轮询间隔（秒）：失败自动降频 30 → 60 → 120 */
    val pollSeconds: Int = 30,
    /** 本机倒计时（按模式时长自己开的，不依赖官方订单） */
    val localWashes: List<LocalWash> = emptyList(),
    /** 付款成功后的「关门」提示条；按订单号只显示一次 */
    val doorNotice: String? = null,
    /**
     * 自动开了倒计时的一次性提示（界面弹一次 Toast 后调 [PangguaiMineViewModel.consumeAutoStartedNotice] 清掉）。
     *
     * 放在 UI 状态而不是直接弹 Toast：ViewModel 拿不到 Activity context，
     * 也避免在 IO 线程里触碰 UI。
     */
    val autoStartedNotice: String? = null,
)

/**
 * 胖乖登录 + 我的洗衣机（**只读**）。
 *
 * 接口（证据见 [PangguaiClient] 注释）：
 * - 发码 `common/sms/sendCode`；登录 `user/reg`（channel=h5）
 * - 订单 `order/list`（token 走请求体字段）
 *
 * 安全边界：只做读取，不创建订单、不调支付、不存支付凭证；token 只在本机加密存储。
 */
class PangguaiMineViewModel : ViewModel() {

    private val client = PangguaiClient()
    private var observingWashes = false
    private val _state = MutableStateFlow(PangguaiMineUiState())
    val state: StateFlow<PangguaiMineUiState> = _state.asStateFlow()

    private val auth: PangguaiAuth get() = AppGraph.pangguaiAuth

    /** 启动：恢复登录态（所有加密存储读取迁至 Dispatchers.IO，避免切到生活页首帧卡顿） */
    fun init(context: Context) {
        val appContext = context.applicationContext
        if (!observingWashes) {
            observingWashes = true
            // 监听首页「洗衣倒计时」卡对 WashTimerStore 的顺延/结束操作，两边实时同步
            viewModelScope.launch {
                WashTimerStore.changes.collect {
                    val latest = withContext(Dispatchers.IO) { WashTimerStore.read(appContext) }
                    if (_state.value.localWashes != latest) {
                        _state.update { it.copy(localWashes = latest) }
                    }
                }
            }
        }
        viewModelScope.launch {
            val (localWashes, token, phone) = withContext(Dispatchers.IO) {
                // 迁移：把现存计时器的 orderNo 补写进订单台账（不重置计时器）
                WashTimerStore.migrateToLedger(appContext)
                dumpLedger(appContext)
                val washes = WashTimerStore.read(appContext)
                val a = auth
                Triple(washes, a.readToken(), a.readPhone())
            }
            _state.update { it.copy(localWashes = localWashes) }
            if (token == null) {
                _state.update { it.copy(status = WashLoginStatus.NotLoggedIn, phone = phone) }
                return@launch
            }
            _state.update { it.copy(status = WashLoginStatus.LoggedIn, phone = phone) }
            refresh(appContext)
        }
    }

    fun sendCode(context: Context, phone: String) {
        if (_state.value.sendingCode) return
        if (!PHONE_REGEX.matches(phone)) {
            _state.value = _state.value.copy(message = "请输入 11 位手机号")
            return
        }
        _state.value = _state.value.copy(sendingCode = true, message = null)
        viewModelScope.launch {
            val err = client.sendSmsCode(phone)
            _state.value = _state.value.copy(
                sendingCode = false,
                codeSent = err == null,
                codeSendTick = if (err == null) _state.value.codeSendTick + 1 else _state.value.codeSendTick,
                message = err ?: "验证码已发送",
            )
        }
    }

    fun login(context: Context, phone: String, code: String) {
        if (_state.value.loading) return
        if (!PHONE_REGEX.matches(phone)) {
            _state.value = _state.value.copy(message = "请输入 11 位手机号")
            return
        }
        if (code.isBlank()) {
            _state.value = _state.value.copy(message = "请输入验证码")
            return
        }
        val appContext = context.applicationContext
        _state.value = _state.value.copy(loading = true, message = null)
        viewModelScope.launch {
            when (val r = client.loginBySms(phone, code)) {
                is PangguaiClient.LoginResult.Ok -> {
                    withContext(Dispatchers.IO) { auth.save(r.token, phone) }
                    _state.update {
                        it.copy(
                            loading = false,
                            status = WashLoginStatus.LoggedIn,
                            phone = phone,
                            message = null,
                        )
                    }
                    refresh(appContext)
                }
                is PangguaiClient.LoginResult.Failed ->
                    _state.update {
                        it.copy(
                            loading = false,
                            loginErrorTick = it.loginErrorTick + 1,
                            message = r.message,
                        )
                    }
            }
        }
    }

    /** 刷新进行中订单（只读）；所有本地存储/校准/闹钟排程迁至 IO 线程，失败保留缓存并降频 */
    fun refresh(context: Context) {
        if (_state.value.loading) return
        val appContext = context.applicationContext
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            val token = withContext(Dispatchers.IO) { auth.readToken() }
            if (token == null) {
                _state.update {
                    it.copy(
                        loading = false,
                        status = WashLoginStatus.NotLoggedIn,
                        machines = emptyList(),
                    )
                }
                return@launch
            }
            when (val r = client.myOrders(token)) {
                is PangguaiClient.OrdersResult.Ok -> {
                    val now = System.currentTimeMillis()
                    val washers = r.orders.filter { isRunningWasher(it) }
                    val rows = washers.map { o ->
                        val rowName = o.machineName.ifBlank { o.goodsName }
                            .ifBlank { "订单 " + o.orderNo.takeLast(4) }
                        // 结束时间 = 下单时间 + 购买分钟数（实测 order/list 只有 markMinutes/createTime，
                        // 没有 payTime/endTime）。拿不到就记 -1（未知），绝不编一个 45 分钟出来——
                        // 之前用固定 45 分钟兜底，6 分钟的桶自洁显示 45:00、刷新还从 45 重新数。
                        val endAt = if (o.payTimeMillis > 0 && o.minutes > 0) {
                            o.payTimeMillis + o.minutes * 60_000L
                        } else {
                            0L
                        }
                        MyMachineRow(
                            machineName = rowName,
                            remainSeconds = if (endAt > 0) {
                                ((endAt - now) / 1000).toInt().coerceAtLeast(0)
                            } else {
                                -1
                            },
                            endAtMillis = endAt,
                        )
                    }
                    // 官方订单本身就是「支付成功」的证据：有在跑的洗衣机订单、本机还没计时 →
                    // 自动按该模式的时长开一条（开始时间用官方下单时间，倒计时不会从 0 重来）
                    // 顺序很重要：先建 → 再权威复核 → 结算到期通知 → 最后才 prune。
                    // 复核必须在结算之前：若官方报异常（code == 2），复核先标 abnormal，不误发「洗完了」；
                    // 结算必须在 prune 之前：否则到点项先被删掉会漏发取衣通知。
                    val (notices, latestWashes) = withContext(Dispatchers.IO) {
                        val startedNotices = autoStartTimersIo(appContext, washers)
                        reconcileTimersIo(appContext)
                        runCatching {
                            LaundryReminderScheduler
                                .completeAndNotifyDueAutoWashes(context = appContext, toleranceMs = 0L)
                        }
                        WashTimerStore.prune(appContext)
                        startedNotices to WashTimerStore.read(appContext)
                    }
                    // 只留真正还在跑的：endAt 已过 = 官方还没把状态改完，但机器确实洗完/结束了
                    val running = rows.filter { it.endAtMillis <= 0L || it.endAtMillis > now }
                    _state.update { cur ->
                        cur.copy(
                            localWashes = latestWashes,
                            doorNotice = notices.first ?: cur.doorNotice,
                            autoStartedNotice = notices.second ?: cur.autoStartedNotice,
                            loading = false,
                            status = WashLoginStatus.LoggedIn,
                            machines = running,
                            fetchedAt = now,
                            stale = false,
                            message = null,
                            // 有在跑的洗衣机就 15 秒刷一次（准），空闲时 60 秒够用
                            pollSeconds = if (running.isNotEmpty()) 15 else 60,
                        )
                    }
                }
                is PangguaiClient.OrdersResult.Failed -> {
                    if (r.needLogin) {
                        // Token 过期：保留本地凭据但标记过期，提示重新登录（不静默清空用户数据）
                        _state.update {
                            it.copy(
                                loading = false,
                                status = WashLoginStatus.Expired,
                                stale = true,
                                message = "登录已过期，请重新登录",
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                loading = false,
                                stale = true,
                                message = r.message,
                                // 失败降频：30 → 60 → 120（上限 120 秒）
                                pollSeconds = (it.pollSeconds * 2).coerceAtMost(120),
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * 订单 → 本地计时器（仅在 Dispatchers.IO 调用）。
     *
     * 去重唯一判据是 **orderNo**（`WashTimerStore.hasOrder`），不再拿时间戳比较
     * —— 上一版用 `startAt` 和 `payTimeMillis` 比对，改成「首次观测时刻」后差值永远 >5 分钟，
     * 导致每次进页面/重启都重建计时器、倒计时反复回到满格。
     *
     * @return `(doorNotice, autoStartedNotice)`
     */
    private fun autoStartTimersIo(
        context: Context,
        orders: List<PangguaiClient.ActiveOrder>,
    ): Pair<String?, String?> {
        val now = System.currentTimeMillis()
        var changed = false
        var doorNotice: String? = null
        // 本次新建的计时器：用于「已自动开始「xx」倒计时，预计 HH:mm 提醒取衣」提示
        val started = mutableListOf<Pair<String, Long>>()
        orders.forEach { o ->
            val mode = o.mode.ifBlank { o.goodsName }
            if (mode.isBlank() || o.payTimeMillis <= 0) return@forEach
            if (now - o.payTimeMillis > 6 * 60 * 60_000L) return@forEach
            val minutes = WashPlanTimes.minutesOf(context, mode, o.minutes)
            if (minutes <= 0) return@forEach
            // 同一订单只建一次（异常单同样保留在库里，永不再建）
            if (WashTimerStore.hasOrder(context, o.orderNo)) return@forEach

            WashTimerStore.start(
                context,
                o.machineName.ifBlank { "洗衣机" },
                mode,
                minutes,
                startAt = now,
                orderNo = o.orderNo,
            )
            started += mode to (now + minutes * 60_000L)
            // 台账记 started：之后即使计时器被 prune 删除，也不会重复建
            OrderLedger.mark(context, o.orderNo, OrderLedger.STARTED)
            // 关门提醒只在「刚下单 10 分钟内」弹：首次观测最晚可能是付款后 6 小时，
            // 那时再提示「若忘了关门」毫无意义
            if (now - o.payTimeMillis < 10 * 60_000L) {
                val doorKey = "door_remind_" + o.orderNo
                val prefs = context.getSharedPreferences(DOOR_PREFS, android.content.Context.MODE_PRIVATE)
                if (!prefs.getBoolean(doorKey, false)) {
                    prefs.edit().putBoolean(doorKey, true).apply()
                    doorNotice = "机器已启动——若忘了关门请立即关上。"
                }
            }
            changed = true
        }
        val autoNotice = if (changed) {
            // 新建了自动计时 → 立即排自动洗衣闹钟（否则要等下一次轮询/重启才响）
            LaundryReminderScheduler.rescheduleAutoWashes(context)
            // 只提第一台：多台同时开时一句就够，剩下的在列表里看得到
            started.firstOrNull()?.let { (mode, endAt) ->
                "已自动开始「" + mode + "」倒计时，预计 " +
                    LaundryTimerLogic.formatEndClock(endAt) + " 提醒取衣"
            }
        } else {
            null
        }
        return doorNotice to autoNotice
    }

    /** 消费「已自动开始倒计时」提示（界面弹过一次 Toast 后清零，不重复弹） */
    fun consumeAutoStartedNotice() {
        if (_state.value.autoStartedNotice != null) {
            _state.value = _state.value.copy(autoStartedNotice = null)
        }
    }

    /**
     * 用官方 `goods/normal/details` 校准本地计时（显示层以官方为权威）。
     *
     * - `remainTime > 0`：按官方剩余时间对齐本地 startAt（轮询间隙仍由本地插值）
     * - `remainTime == 0 && code == 2` 且本地已到点：标记「设备状态异常」，该订单不再重建
     * - 机器恢复空闲：异常计时器移除；正常计时器保持「已结束」
     */
    /** 诊断：仅 Debug 包把订单台账异步落到外部私有目录（不含 token），供 adb 核对 */
    private fun dumpLedger(context: Context) {
        if (!BuildConfig.DEBUG) return
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val lines = OrderLedger.dump(appContext)
                appContext.getExternalFilesDir(null)?.let { dir ->
                    java.io.File(dir, "handled_orders.txt").writeText(
                        "time=" + System.currentTimeMillis() + "\n" + lines.joinToString("\n"),
                    )
                }
            }
        }
    }

    /** 诊断：仅 Debug 包把 reconcile 的匹配/查询失败原因异步落盘（不含 token） */
    private suspend fun traceReconcile(context: Context, machineName: String, orderNo: String, why: String) {
        if (!BuildConfig.DEBUG) return
        val appContext = context.applicationContext
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = appContext.getExternalFilesDir(null) ?: return@withContext
                val f = java.io.File(dir, "reconcile_trace.txt")
                // 只保留最近一段，避免无限增长
                if (f.exists() && f.length() > 64 * 1024) f.delete()
                f.appendText(
                    "t=" + System.currentTimeMillis() +
                        " machine=[" + machineName + "] order=" + orderNo + " " + why + "\n",
                )
            }
        }
    }

    private suspend fun reconcileTimersIo(context: Context) {
        val timers = WashTimerStore.read(context)
        if (timers.isEmpty()) return
        val map = PangguaiStore.readMachineGoods(context)
        // 闹钟是否需要重排：只有偏差 > 30 秒（或异常状态变化）才置 true，循环结束后只排一次
        var alarmNeedsReschedule = false
        // 同一台机器可能挂多条计时器（换单/换模式），details 每轮只查一次，避免重复请求
        val detailCache = HashMap<Long, PangguaiClient.MachineDetail?>()
        timers.forEach { w ->
            // 机器名两端来源不同（订单的 machineName vs 扫码页的 device.name），
            // 格式不一致就会静默 miss，导致校准/标异常/记 DONE 全都不发生——落盘留证据
            val goodsId = map[w.machineName]
            if (goodsId == null) {
                traceReconcile(context, w.machineName, w.orderNo, "map-miss keys=" + map.keys)
                return@forEach
            }
            val d = if (detailCache.containsKey(goodsId)) {
                detailCache[goodsId]
            } else {
                client.machineDetail(goodsId).also { detailCache[goodsId] = it }
            }
            if (d == null) {
                traceReconcile(context, w.machineName, w.orderNo, "detail-null goodsId=" + goodsId)
                return@forEach
            }
            val busy = d.deviceErrorCode == 2 || d.deviceErrorMsg.contains("工作中")
            when {
                d.remainSeconds > 0 -> {
                    if (!w.abnormal) {
                        // 校准后拿 oldEndAt to newEndAt：偏差 ≤ 30 秒的轮询抖动不重排闹钟
                        val shifted = WashTimerStore.calibrate(context, w.orderNo, d.remainSeconds)
                        if (shifted != null &&
                            LaundryTimerLogic.shouldRecalibrateAlarm(shifted.first, shifted.second)
                        ) {
                            alarmNeedsReschedule = true
                        }
                    }
                }
                busy && System.currentTimeMillis() >= w.endAt() && !w.abnormal -> {
                    WashTimerStore.markAbnormal(context, w.orderNo)
                    // 台账标 abnormal：该订单永不再建（清掉计时器也不会复活）
                    OrderLedger.mark(context, w.orderNo, OrderLedger.ABNORMAL)
                    // 异常项不参与提醒，必须把可能已排的闹钟改到别的机器上
                    alarmNeedsReschedule = true
                }
                !busy && System.currentTimeMillis() >= w.endAt() -> {
                    // 到点且机器空闲：台账记 done（保留 24h，防同单复活）
                    OrderLedger.mark(context, w.orderNo, OrderLedger.DONE)
                    if (w.abnormal) {
                        WashTimerStore.remove(context, w.id)
                        // 异常计时器被移除：提醒链上少了一台，需重排
                        alarmNeedsReschedule = true
                    }
                }
            }
        }
        // 整个循环只排一次闹钟：校准每 15 秒跑一轮，逐条重排就是白屏刷 AlarmManager
        if (alarmNeedsReschedule) {
            LaundryReminderScheduler.rescheduleAutoWashes(context)
        }
    }

    private companion object {
        const val DOOR_PREFS = "door_remind"
    }

    /** 关掉关门提示条（只影响当前显示，不影响「每单一次」的持久记录） */
    fun dismissDoorNotice() {
        _state.update { it.copy(doorNotice = null) }
    }

    /** 手动结束一条本地计时（IO 线程落盘并重排闹钟，避免主线程 SharedPreferences/AlarmManager 阻塞） */
    fun removeLocalTimer(context: Context, id: Long) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                WashTimerStore.remove(appContext, id)
                // 结束一台 = 提醒链上少了一台，立即重排（否则闹钟还会在旧时刻响一声）
                LaundryReminderScheduler.rescheduleAutoWashes(appContext)
                WashTimerStore.read(appContext)
            }
            _state.update { it.copy(localWashes = updated) }
        }
    }

    /** 顺延一条自动计时（「+5 分钟」）：IO 线程改结束时刻并重排自动洗衣闹钟 */
    fun extendLocalTimer(context: Context, id: Long, extraMinutes: Int = 5) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                WashTimerStore.extend(appContext, id, extraMinutes)
                LaundryReminderScheduler.rescheduleAutoWashes(appContext)
                WashTimerStore.read(appContext)
            }
            _state.update { it.copy(localWashes = updated) }
        }
    }

    /**
     * 从官方收银台（PayAct）切回前台后的短窗口追查。
     *
     * 为什么需要：付款成功后官方订单列表有延迟，付款页返回时 `order/list` 可能还是空的，
     * 用户会看到「暂无使用洗衣机」。这里立即查一次，再在 3 秒 / 8 秒各补一次；
     * 一旦自动开了计时器（或已存在计时器）就提前结束轮询，不做无意义的剩余请求。
     *
     * 全部包在 viewModelScope 里：页面销毁即取消，不会泄漏。
     */
    fun pollAfterPayment(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val beforeIds = withContext(Dispatchers.IO) {
                WashTimerStore.read(appContext).map { it.id }.toSet()
            }
            // 0s / +3s / +5s（合计 0s / 3s / 8s）追查新订单；已有别的运行中洗衣机时也只认新 ID
            val intervals = longArrayOf(0L, 3_000L, 5_000L)
            for ((index, wait) in intervals.withIndex()) {
                if (wait > 0L) delay(wait)
                if (index > 0) {
                    val hasNew = withContext(Dispatchers.IO) {
                        WashTimerStore.read(appContext).any { it.id !in beforeIds }
                    }
                    if (hasNew) return@launch
                }
                refresh(appContext)
            }
        }
    }

    /** 进行中的洗衣机订单：官方 orderType=3 是饮水/预付费单，名字带饮水/淋浴/吹风/烘干的一律排除 */
    private fun isRunningWasher(o: PangguaiClient.ActiveOrder): Boolean {
        if (o.orderStatus != 2) return false
        val label = o.machineName + o.mode + o.goodsName
        return o.orderType != 3 &&
            !label.contains("饮水") && !label.contains("开水") &&
            !label.contains("淋浴") && !label.contains("吹风") && !label.contains("烘干")
    }

    /** 退出登录：在 IO 线程清加密 token，并立即重置 UI 状态 */
    fun logout(context: Context) {
        _state.value = PangguaiMineUiState()
        viewModelScope.launch(Dispatchers.IO) {
            auth.clear()
        }
    }
}

/** 手机号：11 位、1 开头（登录/发码热路径，预先编译）。 */
private val PHONE_REGEX = Regex("^1\\d{10}$")

/** 独立的 4 位验证码（前后不能紧贴其它数字）。 */
private val OTP_REGEX = Regex("(?<!\\d)(\\d{4})(?!\\d)")

/**
 * 从剪贴板 / 短信原文中提取独立 4 位数字验证码；无匹配返回 null。
 */
internal fun extractPangguaiOtp(raw: String): String? =
    OTP_REGEX.find(raw.trim())?.groupValues?.getOrNull(1)

private val PhoneSpacingTransformation = VisualTransformation { original ->
    val digits = original.text.take(11)
    val formatted = buildString {
        digits.forEachIndexed { index, ch ->
            if (index == 3 || index == 7) append(' ')
            append(ch)
        }
    }
    val offsetMapping = object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int {
            val o = offset.coerceIn(0, digits.length)
            return o + (if (o > 3) 1 else 0) + (if (o > 7) 1 else 0)
        }

        override fun transformedToOriginal(offset: Int): Int {
            val raw = when {
                offset <= 3 -> offset
                offset == 4 -> 3
                offset <= 8 -> offset - 1
                offset == 9 -> 7
                else -> offset - 2
            }
            return raw.coerceIn(0, digits.length)
        }
    }
    TransformedText(AnnotatedString(formatted), offsetMapping)
}

internal fun formatRemainShort(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

/**
 * 胖乖登录页（手机号 + 4 位分格验证码自动提交）。
 */
@Composable
fun PangguaiLoginScreen(
    onBack: () -> Unit,
    onLoggedIn: () -> Unit,
    vm: PangguaiMineViewModel = viewModel(),
) {
    // 全屏登录子页期间隐藏底部悬浮 Dock
    HideBottomDockWhileActive()

    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val state by vm.state.collectAsStateWithLifecycle()
    var phone by remember { mutableStateOf(state.phone) }
    var code by remember { mutableStateOf("") }
    var lastSubmittedOtp by remember { mutableStateOf<String?>(null) }
    var countdown by remember { mutableIntStateOf(0) }
    val otpFocusRequester = remember { FocusRequester() }
    val shakeOffset = remember { Animatable(0f) }

    LaunchedEffect(state.status) {
        if (state.status == WashLoginStatus.LoggedIn) onLoggedIn()
    }

    LaunchedEffect(state.codeSendTick) {
        if (state.codeSendTick > 0) {
            countdown = 60
            otpFocusRequester.requestFocus()
            while (countdown > 0) {
                delay(1_000L)
                countdown -= 1
            }
        }
    }

    // 输满或粘贴 4 位验证码后立即自动验证
    LaunchedEffect(code, phone) {
        if (code.length < 4) {
            lastSubmittedOtp = null
            return@LaunchedEffect
        }
        if (phone.length == 11 && !state.loading && lastSubmittedOtp != code) {
            lastSubmittedOtp = code
            vm.login(context, phone, code)
        }
    }

    // 验证失败：4 格水平衰减抖动并自动清空重输
    LaunchedEffect(state.loginErrorTick) {
        if (state.loginErrorTick > 0) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            code = ""
            lastSubmittedOtp = null
            for (target in listOf(18f, -15f, 10f, -6f, 0f)) {
                shakeOffset.animateTo(target, tween(42))
            }
            otpFocusRequester.requestFocus()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.LocalLaundryService,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
            Text(
                text = "登录胖乖生活",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }

        // ── 卡片 1：手机号 + 内嵌发送验证码 ──
        GlassCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "手机号码",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "+86",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    BasicTextField(
                        value = phone,
                        onValueChange = { phone = it.filter { c -> c.isDigit() }.take(11) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Phone,
                            imeAction = ImeAction.Next,
                        ),
                        textStyle = MaterialTheme.typography.titleMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        visualTransformation = PhoneSpacingTransformation,
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (phone.isEmpty()) {
                                Text(
                                    text = "请输入 11 位手机号",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = GlassTheme.colors.textTertiary,
                                )
                            }
                            inner()
                        },
                    )
                    val canSend = phone.length == 11 && countdown == 0 && !state.sendingCode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (canSend) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                },
                            )
                            .clickable(enabled = canSend, role = Role.Button) {
                                vm.sendCode(context, phone)
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = when {
                                state.sendingCode -> "发送中"
                                countdown > 0 -> "${countdown}s"
                                else -> "发送"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (canSend) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        // ── 卡片 2：4 位分格验证码 + 粘贴识别 + 自动验证 ──
        GlassCard(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "短信验证码",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.loading) {
                        PaperFoldLoadingIndicator(size = 24.dp)
                    } else {
                        Text(
                            text = "填满 4 位自动验证",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                // 4 格视觉槽位 + 透明覆盖输入层（支持键盘与短信/剪贴板一次填入）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(shakeOffset.value.roundToInt(), 0) }
                        .clickable(
                            interactionSource = null,
                            indication = null,
                        ) { otpFocusRequester.requestFocus() },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        repeat(4) { index ->
                            val char = code.getOrNull(index)
                            val focusedSlot = index == code.length.coerceAtMost(3)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(58.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(
                                        width = if (focusedSlot) 2.dp else 1.dp,
                                        color = if (focusedSlot) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (char != null) {
                                    Text(
                                        text = char.toString(),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }

                    BasicTextField(
                        value = code,
                        onValueChange = { raw ->
                            val extracted = if (raw.length > 4) {
                                extractPangguaiOtp(raw) ?: raw.filter { it.isDigit() }.take(4)
                            } else {
                                raw.filter { it.isDigit() }.take(4)
                            }
                            code = extracted
                        },
                        enabled = !state.loading,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier
                            .matchParentSize()
                            .alpha(0.01f)
                            .focusRequester(otpFocusRequester),
                    )
                }

                state.message?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = GlassTheme.colors.textSecondary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val canResend = phone.length == 11 && countdown == 0 && !state.sendingCode
                    Text(
                        text = if (countdown > 0) "${countdown}s 后可重新发送" else "重新发送",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (canResend) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            GlassTheme.colors.textTertiary
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = canResend, role = Role.Button) {
                                vm.sendCode(context, phone)
                            }
                            .padding(vertical = 4.dp),
                    )

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .clickable(enabled = !state.loading, role = Role.Button) {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                val otp = extractPangguaiOtp(clipText)
                                if (otp != null) {
                                    lastSubmittedOtp = null
                                    code = otp
                                } else {
                                    context.safeToast("剪贴板中未找到 4 位验证码")
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentPaste,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "粘贴验证码",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}
