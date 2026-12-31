package com.huelpocket.app.core

import android.content.Context
import com.huelpocket.app.data.auth.AuthRepository
import com.huelpocket.app.data.auth.CampusCredentialVault
import com.huelpocket.app.data.auth.RefreshCredentialVault
import com.huelpocket.app.data.auth.ZhengFangClient
import com.huelpocket.app.data.auth.TokenStore
import com.huelpocket.app.data.db.AppDatabase
import com.huelpocket.app.data.eas.ZhengFangEasClient
// HUEL 版本：校园卡功能已隐藏
import com.huelpocket.app.data.prefs.CardBalanceStore
import com.huelpocket.app.data.prefs.CourseNoteStore
import com.huelpocket.app.data.prefs.ExamScheduleStore
import com.huelpocket.app.data.prefs.FocusPrefsStore
import com.huelpocket.app.data.prefs.PeriodSettingsStore
import com.huelpocket.app.data.prefs.PromptPlanStore
import com.huelpocket.app.data.prefs.ScheduleOverrideStore
import com.huelpocket.app.data.prefs.UiPrefsStore
import com.huelpocket.app.data.repo.FocusRepository
import com.huelpocket.app.data.repo.ScheduleRepository
import com.huelpocket.app.core.net.HttpClients
import com.huelpocket.app.focus.PomodoroEngine
import com.huelpocket.app.focus.PomodoroNotifications
import com.huelpocket.app.focus.PromptEngine
import kotlinx.serialization.json.Json

/**
 * 极简手动依赖容器。
 *
 * P1 刻意不上 Hilt：当前依赖只有 6 个，而 P1 最大的风险是认证协议能否跑通、
 * 不是依赖注入。等 P2 依赖变多、结构稳定后再引入 Hilt，改动面也很小
 * （各 Repository/Client 已经是构造器注入的写法）。
 */
object AppGraph {

    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * 统一认证的 deviceId：**每台设备唯一**。
     *
     * 学校按它判定"是不是可信设备"（决定要不要短信验证码），统一认证「安全中心」里显示的设备名也是它。
     *
     * ⚠️ 这里曾经是一个固定字符串 `"com.huelpocket.app"` —— 那等于**所有装本 App 的人共用同一台设备**：
     * 只要有人把这个"设备"设为可信设备，别人登录时学校就会认为设备已可信、可能免掉短信验证
     * （等于把一个人的信任借给了所有人）；学校将来做"每账号限设备数/异地登录校验"时也会互相干扰。
     *
     * 现在用 SSAID（`Settings.Secure.ANDROID_ID`）：同一签名 + 同一设备 + 同一用户下**稳定**，
     * 重装/升级都不会变 —— 所以用户不会因为重装而突然变成"新设备"、被再次索要短信验证码。
     */
    val deviceId: String by lazy {
        val ssaid = runCatching {
            android.provider.Settings.Secure.getString(
                appContext.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID,
            )
        }.getOrNull().orEmpty()
        // SSAID 拿不到（极罕见）时退回随机值：仍然保证"每台设备唯一"，只是重装后会变
        if (ssaid.isBlank()) {
            "huelpocket-" + java.util.UUID.randomUUID().toString().take(8)
        } else {
            "huelpocket-$ssaid"
        }
    }

    /** 给需要在非 Composable 环境里拿 Context 的地方用（比如 ViewModel 清理背景图文件） */
    fun appContextOrNull(): Context? = if (::appContext.isInitialized) appContext else null

    val json: Json by lazy {
        Json {
            ignoreUnknownKeys = true   // 学校改版加字段不应该让 App 崩
            isLenient = true
            coerceInputValues = true
            // ⚠️ 必须为 true：kotlinx.serialization 默认不序列化"等于默认值"的字段，
            // 而学校接口要求的空字符串字段（bigArea/unit/subArea）和 utilityType="electric"
            // 都恰好是默认值 —— 漏发 utilityType 会让一卡通返回一个空的 templateList，
            // 表现为"电量响应里没有 quantity 字段"，非常难猜。
            encodeDefaults = true
        }
    }

    val tokenStore: TokenStore by lazy { TokenStore(appContext) }

    val uiPrefsStore: UiPrefsStore by lazy { UiPrefsStore(appContext) }

    /** 课程备注存储（周课表与日时间轴共用） */
    val courseNoteStore: CourseNoteStore by lazy { CourseNoteStore(appContext) }

    /** 节次作息唯一活跃数据源：设置页 / 课表 / 今天 / 小组件共用 */
    val periodSettingsStore: PeriodSettingsStore by lazy { PeriodSettingsStore(appContext) }

    /**
     * 本地调课覆盖层（临时加课 / 调课 / 停课 + 长期调整）。
     *
     * 独立 DataStore（`schedule_overrides`），**不动 Room**：教务刷新只删 `source = eas` 的行，
     * 用户的手动调整全部留在这一层，所以重同步后照样完好。
     */
    val scheduleOverrideStore: ScheduleOverrideStore by lazy { ScheduleOverrideStore(appContext) }

    /** 考试日程双通道本地仓库（教务自动同步防清空 + 手动新增/编辑，零 Room 变更） */
    val examScheduleStore: ExamScheduleStore by lazy { ExamScheduleStore(appContext, json) }

    /**
     * 校园卡余额的本地缓存。
     *
     * 桌面组件不能联网，而余额只能联网查 —— 所以 App 每次查到就存一份，组件只读这份缓存。
     * 详见 `CardBalanceStore` 的注释。
     */
    val cardBalanceStore: CardBalanceStore by lazy { CardBalanceStore(appContext) }

    val zhengFangClient: ZhengFangClient by lazy {
        ZhengFangClient(HttpClients.zhengfang, json) { tokenStore.zfSessionId }
    }

    val zhengFangEasClient: ZhengFangEasClient by lazy {
        ZhengFangEasClient(HttpClients.zhengfang, json, tokenStore)
    }

    val db: AppDatabase by lazy { AppDatabase.get(appContext) }

    val authRepository: AuthRepository by lazy {
        AuthRepository(tokenStore, zhengFangClient) {
            refreshCredentialVault.clear()
            evictEasWebViewOnMain()
            clearEasWebCookies()
        }
    }

    private fun evictEasWebViewOnMain() {
        val action = { com.huelpocket.app.ui.web.EmbeddedWebViewPool.evict("eas_home") }
        runCatching {
            val mainLooper = android.os.Looper.getMainLooper()
            if (android.os.Looper.myLooper() == mainLooper) {
                action()
            } else {
                android.os.Handler(mainLooper).post(action)
            }
        }
    }

    private fun clearEasWebCookies() {
        runCatching {
            val cm = android.webkit.CookieManager.getInstance()
            val existing = cm.getCookie("https://xk.huel.edu.cn/jwglxt").orEmpty()
            val names = buildSet {
                add("JSESSIONID")
                existing.split(';').forEach { part ->
                    val name = part.trim().substringBefore('=').trim()
                    if (name.isNotEmpty()) add(name)
                }
            }
            val paths = listOf("/", "/jwglxt", "/jwglxt/")
            names.forEach { name ->
                paths.forEach { path ->
                    val expired = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=$path"
                    cm.setCookie("https://xk.huel.edu.cn/", expired)
                    cm.setCookie("https://xk.huel.edu.cn/jwglxt", expired)
                }
            }
            cm.flush()
        }
    }

    /** 302 会话失效时的静默续登凭证；只保存在本机加密文件中 */
    val refreshCredentialVault: RefreshCredentialVault by lazy { RefreshCredentialVault(appContext) }

    /** 统一身份认证（图书馆 CAS / 校园缴费）本机加密凭证；供 WebView 一键填入 */
    val campusCredentialVault: CampusCredentialVault by lazy { CampusCredentialVault(appContext) }

    val cardCredentialVault: com.huelpocket.app.data.ecard.CardCredentialVault by lazy {
        com.huelpocket.app.data.ecard.CardCredentialVault(appContext)
    }

    /** 胖乖生活（洗衣机）令牌本机加密存储单例，避免设置页与生活页重复初始化 EncryptedSharedPreferences */
    val pangguaiAuth: com.huelpocket.app.ui.life.PangguaiAuth by lazy {
        com.huelpocket.app.ui.life.PangguaiAuth(appContext)
    }

    /** 标准 WebDAV 全自动云同步（直连用户个人网盘，仅在本机加密保存配置） */
    val webDavSyncVault: com.huelpocket.app.data.backup.WebDavSyncVault by lazy {
        com.huelpocket.app.data.backup.WebDavSyncVault(appContext)
    }

    val webDavSyncClient: com.huelpocket.app.data.backup.WebDavSyncClient by lazy {
        com.huelpocket.app.data.backup.WebDavSyncClient(HttpClients.base)
    }

    val webDavSyncManager: com.huelpocket.app.data.backup.WebDavSyncManager by lazy {
        com.huelpocket.app.data.backup.WebDavSyncManager(
            vault = webDavSyncVault,
            client = webDavSyncClient,
            focusRepositoryProvider = { focusRepository },
        )
    }

    val scheduleRepository: ScheduleRepository by lazy {
        ScheduleRepository(
            db = db,
            eas = zhengFangEasClient,
            auth = authRepository,
            periodSettings = periodSettingsStore,
            scheduleOverrideStore = scheduleOverrideStore,
            uiPrefsStore = uiPrefsStore,
            examScheduleStore = examScheduleStore,
        )
    }

    val focusRepository: FocusRepository by lazy {
        FocusRepository(db) {
            webDavSyncManager.scheduleAutoSync()
        }
    }

    val focusPrefsStore: FocusPrefsStore by lazy { FocusPrefsStore(appContext, json) }

    /** 随机提示计划：和快照同一个 DataStore，必须成对恢复 */
    val promptPlanStore: PromptPlanStore by lazy { PromptPlanStore(appContext, json) }

    val pomodoroNotifications: PomodoroNotifications by lazy { PomodoroNotifications(appContext) }

    val promptEngine: PromptEngine by lazy {
        PromptEngine(
            context = appContext,
            prefs = focusPrefsStore,
            plans = promptPlanStore,
            notifier = pomodoroNotifications,
            repo = focusRepository,   // 随机提示音也要进专注统计
        )
    }

    val pomodoroEngine: PomodoroEngine by lazy {
        PomodoroEngine(
            context = appContext,
            prefs = focusPrefsStore,
            repo = focusRepository,
            notifier = pomodoroNotifications,
            prompt = promptEngine,
        )
    }

    // HUEL 版本：自检功能已隐藏
}
