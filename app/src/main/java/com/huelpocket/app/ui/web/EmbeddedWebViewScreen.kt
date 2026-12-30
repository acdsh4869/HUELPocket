package com.huelpocket.app.ui.web

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.huelpocket.app.ui.components.PaperFoldLoadingIndicator
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.life.safeToast
import com.huelpocket.app.ui.nav.HideBottomDockWhileActive
import com.huelpocket.glassui.GlassButton
import com.huelpocket.glassui.GlassButtonStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * WebView 内一次导航请求的处理意图（纯数据，可单测）。
 *
 * 分类只依赖 URL 与 scheme 字符串，不触碰 WebView / Context，
 * 因此 [resolveWebUrlAction] 可以在 JVM 单测里把各类支付 / 拉起 / 拦截协议钉死。
 */
internal sealed interface WebUrlAction {
    /** 交给 WebView 正常加载（http/https/about/javascript/data/blob） */
    data object LoadInWebView : WebUrlAction

    /** 交系统 ACTION_VIEW 拉起外部 App；[appLabel] 用于失败文案，[launchToast] 为拉起前提示 */
    data class LaunchExternal(
        val appLabel: String?,
        val launchToast: String? = null,
    ) : WebUrlAction

    /** Android `intent://` 协议：需要 Intent.parseUri 安全解析后拉起 */
    data object LaunchAndroidIntent : WebUrlAction

    /** 不加载也不拉起（App 内无法打开的场景），可带一句提示 */
    data class Block(val toastMessage: String? = null) : WebUrlAction
}

/** WebView 自身能处理的协议：一律不弹外部应用 */
private val WEBVIEW_INTERNAL_SCHEMES = setOf(
    "http", "https", "about", "javascript", "data", "blob",
)

/** 云闪付系协议（银联在线收银台会按渠道下发不同 scheme） */
private val UNIONPAY_SCHEMES = setOf("upwrp", "unionpay", "cloudpay", "uppaywallet")

private const val CARD_TRUSTED_HOST = "yktwx2.huel.edu.cn"

private data class ParsedStrictHttpsUri(
    val host: String,
    val path: String,
    val fragment: String,
)

/**
 * 严格解析 HTTPS URL（优先 Android `Uri.parse`，JVM 单测环境安全回退 `java.net.URI`）。
 * 拒绝非 `https` 协议、拒绝 `user@host` 与反斜杠权威段混淆，防止子串匹配绕过导致 token 注入/泄露。
 */
private fun parseStrictHttpsUri(rawUrl: String?): ParsedStrictHttpsUri? {
    val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val androidUri = try {
        Uri.parse(trimmed)
    } catch (_: RuntimeException) {
        null
    }
    if (androidUri != null) {
        if (!androidUri.scheme.equals("https", ignoreCase = true)) return null
        if (!androidUri.userInfo.isNullOrEmpty()) return null
        val authority = androidUri.encodedAuthority.orEmpty()
        if (authority.contains('\\') || authority.contains('@')) return null
        val host = androidUri.host?.takeIf { it.isNotBlank() } ?: return null
        return ParsedStrictHttpsUri(
            host = host,
            path = androidUri.path.orEmpty(),
            fragment = androidUri.fragment.orEmpty(),
        )
    }
    val jvmUri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
    if (!jvmUri.scheme.equals("https", ignoreCase = true)) return null
    if (!jvmUri.userInfo.isNullOrEmpty()) return null
    val rawAuthority = jvmUri.rawAuthority.orEmpty()
    if (rawAuthority.contains('\\') || rawAuthority.contains('@')) return null
    val host = jvmUri.host?.takeIf { it.isNotBlank() } ?: return null
    return ParsedStrictHttpsUri(
        host = host,
        path = jvmUri.path.orEmpty(),
        fragment = jvmUri.fragment.orEmpty(),
    )
}

/** 严格校验是否为新中新官方 HTTPS 域名（`https://yktwx2.huel.edu.cn/...`） */
internal fun isCardTrustedUrl(url: String?): Boolean {
    val parsed = parseStrictHttpsUri(url) ?: return false
    return parsed.host.equals(CARD_TRUSTED_HOST, ignoreCase = true)
}

/** 严格校验是否为新中新官方 HTTPS 登录页（`https://yktwx2.huel.edu.cn/plat/login...`） */
internal fun isCardLoginUrl(url: String?): Boolean {
    val parsed = parseStrictHttpsUri(url) ?: return false
    if (!parsed.host.equals(CARD_TRUSTED_HOST, ignoreCase = true)) return false
    return parsed.path.contains("/plat/login", ignoreCase = true) ||
        parsed.fragment.contains("/plat/login", ignoreCase = true)
}

/**
 * 把一次导航请求归类为 [WebUrlAction]。
 *
 * @param url 完整 URL（部分规则看路径，如 `weixin://wap/pay`）
 * @param scheme URL 的 scheme（null / 空串视为 WebView 内部可处理）
 * @param allowGenericExternalSchemes 是否放行「未知自定义 scheme」去拉起外部 App
 *   （校园缴费等开放场景 true；一卡通 / 图书馆保持 false，维持原有拦截策略）
 */
internal fun resolveWebUrlAction(
    url: String,
    scheme: String?,
    allowGenericExternalSchemes: Boolean = false,
): WebUrlAction {
    val normalized = scheme.orEmpty().lowercase()
    if (normalized.isEmpty() || normalized in WEBVIEW_INTERNAL_SCHEMES) {
        return WebUrlAction.LoadInWebView
    }

    // Android intent:// 协议：交给 parseUri 安全解析
    if (normalized == "intent") return WebUrlAction.LaunchAndroidIntent

    // 微信 H5 支付收银台（weixin://wap/pay?prepayid=...）：官方充值 / 缴费页的真实付款入口
    if (normalized == "weixin" && url.contains("wap/pay", ignoreCase = true)) {
        return WebUrlAction.LaunchExternal(appLabel = "微信", launchToast = "正在拉起微信支付…")
    }
    // 支付宝
    if (normalized == "alipays" || normalized == "alipay") {
        return WebUrlAction.LaunchExternal(appLabel = "支付宝", launchToast = "正在拉起支付宝…")
    }
    // 开放场景下微信普通深链也可拉起（校园缴费多渠道收银台）
    if (normalized == "weixin" && allowGenericExternalSchemes) {
        return WebUrlAction.LaunchExternal(appLabel = "微信", launchToast = "正在拉起微信…")
    }
    // 其余微信系（wechatMina 小程序 / open.weixin.qq.com 中转页）：App 内无微信环境打不开
    if (normalized.startsWith("weixin") || normalized.startsWith("wechat") ||
        url.contains("open.weixin.qq.com", ignoreCase = true)
    ) {
        return WebUrlAction.Block(toastMessage = "该应用需在微信中打开")
    }
    // 电话 / 邮件：系统必然有处理器，无 appLabel（失败文案走通用兜底）
    if (normalized == "tel" || normalized == "mailto") {
        return WebUrlAction.LaunchExternal(appLabel = null)
    }
    // 云闪付（银联）
    if (normalized in UNIONPAY_SCHEMES) {
        return WebUrlAction.LaunchExternal(appLabel = "云闪付")
    }
    // 其余非 http/https 协议：开放场景拉起，默认策略保持拦截（一卡通 / 图书馆不退化）
    return if (allowGenericExternalSchemes) {
        WebUrlAction.LaunchExternal(appLabel = null)
    } else {
        WebUrlAction.Block(toastMessage = null)
    }
}

/**
 * 判断主文档 HTTP 状态码是否属于服务端故障（500–599）。
 *
 * 学校网关超时 / 后端挂掉（常见 500 / 502 / 503 / 504）时，Chromium 会把裸错误页当正常页面
 * 展示并留在复用池里；拦截主文档 5xx 可立刻切到友好提示卡，并在退出时淘汰坏页缓存。
 */
internal fun isServerErrorHttpStatus(statusCode: Int): Boolean = statusCode in 500..599

/**
 * 根据失败原因生成友好错误卡的标题与说明（纯函数，可单测）。
 *
 * - 命中主文档 HTTP 5xx：明确告知用户是学校服务端暂时不可用并附状态码，避免误以为 App 故障；
 * - 其余（断网 / 超时 / 重定向循环）：沿用各页面自带的 [defaultTitle] / [defaultHint]。
 */
internal fun resolveWebFailureCopy(
    httpErrorStatus: Int?,
    defaultTitle: String,
    defaultHint: String,
): Pair<String, String> {
    val code = httpErrorStatus ?: return defaultTitle to defaultHint
    return "学校服务器暂时不可用（HTTP $code）" to
        "这是学校官网服务端暂时故障或超时，并非本应用异常。可稍后点击重试，或在系统浏览器中查看。"
}

/**
 * 官方网页平台的内嵌容器。
 *
 * 只做展示与前进/后退：不注入 JS、不拦截改写请求；
 * WebView 实例保存在 [EmbeddedWebViewPool]，切 Tab 不销毁，Cookie / DOM Storage 持久。
 *
 * [targetUrlAfterLogin] / [landingUrlMarkers]：CAS 等登录链完成后强制跳转到目标页。
 * 判定口径——页面 URL 的 host 含任一 marker 且不是登录页本身，即视为「登录完成落地」；
 * 落地后仍未到达目标（含个人中心等默认页）就显式 loadUrl(target)，最多尝试 2 次防死循环。
 */
@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EmbeddedWebViewScreen(
    title: String,
    url: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    targetUrlAfterLogin: String? = null,
    landingUrlMarkers: List<String> = emptyList(),
    onPageFinished: ((title: String?, url: String?) -> Unit)? = null,
    /** 外部递增此值时强制重新加载初始 [url]（如会话失效后重走 CAS 登录） */
    externalRestartKey: Int = 0,
    /** 每次新进入该页面是否强制重新请求 [url]（扫码占座等扫同一码必须重新提交的场景用 true） */
    alwaysReloadOnEnter: Boolean = false,
    /**
     * 登录后定向跳转的「仍未到达」特征：跳过目标后若仍落在这些 URL 上
     * （个人中心 / 登录页等），自动再跳一次目标页；总跳转上限 2 次防死循环。
     */
    rejumpUrlMarkers: List<String> = emptyList(),
    failureTitle: String = "页面加载失败",
    failureHint: String = "请检查校园网或登录网络后重试。如需访问电费请连接校园网后重试。",
    failureExtraActionLabel: String? = null,
    onFailureExtraAction: (() -> Unit)? = null,
    /**
     * 页面已登录时回调官方平台的会话 token（null = 未登录）。
     * 读法见 [WebSessionBridge.readTokenJs]（实测兜底链）。
     */
    onSessionToken: ((String?) -> Unit)? = null,
    /** 官方页会话桥（原生 token ↔ 页面 sessionStorage 两段式互通）；null = 不启用 */
    sessionBridge: WebSessionBridge? = null,
    /** 池化 key：固定池实例（会话/历史不随动态参数变化丢）；null = 用 url */
    poolKey: String? = null,
    /** 顶栏是否显示「在系统浏览器中打开」（WebView 打不开时的逃生通道） */
    showOpenInBrowserAction: Boolean = true,
    /** 是否放行未知自定义 scheme 拉起外部 App（校园缴费等多渠道收银台用 true） */
    allowExternalPaymentSchemes: Boolean = false,
    /**
     * 宿主自定义 URL 拦截钩子（例如图书馆超星 `/api/wx/front/apps/reserve/scanner` 原生扫码签到）。
     * 返回 `true` 表示宿主已接管该导航，WebView 不再加载；宿主完成原生操作后可调用 `loadUrl` 回载回调地址。
     */
    onInterceptUrl: ((url: String, loadUrl: (String) -> Unit) -> Boolean)? = null,
) {
    // 全屏内嵌 WebView 期间隐藏底部悬浮 Dock，释放内容与键盘空间
    HideBottomDockWhileActive()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceColorArgb = surfaceColor.toArgb()
    val resolvedPoolKey = poolKey ?: url
    val currentUrl by rememberUpdatedState(url)
    val currentOnPageFinished by rememberUpdatedState(onPageFinished)
    val currentOnSessionToken by rememberUpdatedState(onSessionToken)
    val currentSessionBridge by rememberUpdatedState(sessionBridge)
    val currentTargetUrlAfterLogin by rememberUpdatedState(targetUrlAfterLogin)
    val currentLandingUrlMarkers by rememberUpdatedState(landingUrlMarkers)
    val currentRejumpUrlMarkers by rememberUpdatedState(rejumpUrlMarkers)
    val currentAllowExternalPaymentSchemes by rememberUpdatedState(allowExternalPaymentSchemes)
    val currentOnInterceptUrl by rememberUpdatedState(onInterceptUrl)

    var canGoBack by remember(resolvedPoolKey) { mutableStateOf(false) }
    var mainFrameFailed by remember(resolvedPoolKey) { mutableStateOf(false) }
    var httpErrorStatus by remember(resolvedPoolKey) { mutableStateOf<Int?>(null) }
    var reloadKey by remember(resolvedPoolKey) { mutableIntStateOf(0) }
    var targetJumps by remember(resolvedPoolKey) { mutableIntStateOf(0) }
    var lastRestartKey by remember(resolvedPoolKey) { mutableIntStateOf(0) }
    // 渲染进程被系统回收后递增：强制从池里换出新实例，配合 key(webView) 重建 AndroidView
    var poolGeneration by remember(resolvedPoolKey) { mutableIntStateOf(0) }
    // [0]=是否已成功跳过一次目标页（跳过后只有再落到 rejump 特征页才重跳）
    val jumpState = remember(url) { booleanArrayOf(false) }
    // 会话桥状态：[0]=上次注入的 token（变化才重注入）；注入次数上限 2（防死循环）
    val injectedToken = remember(resolvedPoolKey) { arrayOfNulls<String>(1) }
    var injectionCount by remember(resolvedPoolKey) { mutableIntStateOf(0) }
    // 桥启用且 App 有 token 时：注入流程完成前用加载指示器盖住页面
    // （登录页先落地再注入是两段式的固有顺序，盖住消除「闪登录页」观感）
    var bridgeInFlight by remember(resolvedPoolKey) { mutableStateOf(false) }
    // 反向回收去重：上次已采纳的 token（同一 token 不重复回调，避免反复刷新）
    val lastAdoptedToken = remember(resolvedPoolKey) { arrayOfNulls<String>(1) }
    // 加载超时：仅在实际发起整页加载后 15s 仍未完成 → 失败卡（复用已有页面不误触发）
    var loadTimedOut by remember(resolvedPoolKey) { mutableStateOf(false) }
    var loadActive by remember(resolvedPoolKey, poolGeneration) { mutableStateOf(false) }
    var loadAttempt by remember(resolvedPoolKey, poolGeneration) { mutableIntStateOf(0) }
    // [0]=页面是否处于后台（微信支付等场景 WebView 暂停，探测读数不可信）
    val probePaused = remember(resolvedPoolKey) { booleanArrayOf(false) }
    // [0]=当前运行中的可取消白屏探测协程（离开页面 / ON_PAUSE / 重试时自动取消，无 Handler 泄漏）
    val blankProbeJob = remember(resolvedPoolKey) { arrayOfNulls<Job>(1) }
    // 真正的连续高频重定向死循环检测器（6s 内连续同一 URL ≥4 次才触发，正常往返浏览零误判）
    val redirectLoopDetector = remember(resolvedPoolKey) { RedirectLoopDetector() }
    // POST 表单页回退偶发 ERR_CACHE_MISS：自动刷新恢复一次（防死循环）
    val cacheMissRetried = remember(resolvedPoolKey) { booleanArrayOf(false) }
    // 当前正在加载的主帧 URL（用于过滤被返回/新跳转打断后的旧请求延迟错误）
    val activeLoadingUrl = remember(resolvedPoolKey) { arrayOfNulls<String>(1) }
    // 刚通过「返回」主动离开的 URL：延迟到达的该页错误一律忽略，避免覆盖已回退到的上一页
    val abandonedUrl = remember(resolvedPoolKey) { arrayOfNulls<String>(1) }
    // alwaysReloadOnEnter 仅在本次进入时触发一次强刷，避免重组重复加载
    val enterReloadConsumed = remember(url, resolvedPoolKey) { booleanArrayOf(false) }
    // 加载进度（100 = 完成；复用已有页面时在 obtain 后立即同步为 webView.progress）；白屏探测
    var loadProgress by remember(resolvedPoolKey, poolGeneration) { mutableIntStateOf(0) }
    var blankDetected by remember(resolvedPoolKey) { mutableStateOf(false) }
    // 首帧/重载不透明遮罩：页面真正画出内容前盖住旧帧与白底
    var pageVisualReady by remember(resolvedPoolKey) { mutableStateOf(false) }
    // 当前真实落地 URL：驱动登录页「一键填入」胶囊与按站匹配本机加密凭证
    var currentPageUrl by remember(resolvedPoolKey) { mutableStateOf<String?>(null) }
    var autofillDismissed by remember(resolvedPoolKey) { mutableStateOf(false) }
    var autofillCreds by remember(resolvedPoolKey) { mutableStateOf<Pair<String, String>?>(null) }
    val autofillSite = detectAutofillSite(currentPageUrl)

    LaunchedEffect(autofillSite) {
        autofillDismissed = false
        autofillCreds = if (autofillSite != null) {
            try {
                loadAutofillCredentialsFor(autofillSite)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
    }

    fun markLoadStarted() {
        loadTimedOut = false
        loadActive = true
        loadAttempt++
    }

    fun clearErrorStates() {
        httpErrorStatus = null
        mainFrameFailed = false
        blankDetected = false
        loadTimedOut = false
        blankProbeJob[0]?.cancel()
        blankProbeJob[0] = null
    }

    fun triggerReload() {
        redirectLoopDetector.reset()
        cacheMissRetried[0] = false
        clearErrorStates()
        bridgeInFlight = false
        reloadKey++
    }

    // 白屏探测（两层）：
    // A. SPA（#app / #root）挂载点存在且子节点与文本皆空 = 只渲染了空壳；
    // B. 兜底泛化：body 文本 <10 字符且无任何可交互/视觉/内嵌帧/加载动画元素，且页面无有效渲染高度。
    val probeBlankJs = """
        (function(){
            var root = document.querySelector('#app') || document.querySelector('#root');
            if (root) {
                var rHtml = (root.innerHTML || '').trim();
                if (rHtml.length === 0 && root.children.length === 0) return '0';
            }
            var txt = (document.body && document.body.innerText || '').trim();
            if (txt.length < 10) {
                // 等待类文案或 CSS 加载动画不算白屏（支付结果轮询页 / Vant loading 等）
                if (/请稍候|加载中|loading|等待|正在|跳转/i.test(txt)) return '1';
                var n = document.querySelectorAll(
                    'input,button,a,img,svg,iframe,canvas,video,form,[role="button"],[class*="load" i],[class*="spin" i]'
                ).length;
                if (n === 0 && (!document.body || document.body.scrollHeight < 120)) return '0';
            }
            return '1';
        })()
    """.trimIndent()

    /**
     * 白屏探测（可取消协程轮询 + 自动恢复）：
     * - 认证/支付/OAuth 中转壳页（如 wx.tenpay.com、alipay、CAS、wechatAuth）跳过探测，绝不误报；
     * - onPageFinished 后 1.5s 起每 1.5s 探测一次，需连续 4 次为空（约 6 秒）且加载已完成才判白屏；
     * - 即使已判白屏，仍继续低频复查至 24s：慢网 SPA 随后渲染出来时自动撤掉错误卡，不再把用户锁死。
     */
    fun scheduleBlankProbe(view: WebView) {
        blankProbeJob[0]?.cancel()
        if (isTransientTransitUrl(view.url)) {
            blankDetected = false
            return
        }
        blankProbeJob[0] = scope.launch {
            var emptyStreak = 0
            val startAt = System.currentTimeMillis()
            delay(1_500L)
            while (isActive) {
                val curUrl = view.url
                if (curUrl == null || isTransientTransitUrl(curUrl)) {
                    blankDetected = false
                    return@launch
                }
                if (System.currentTimeMillis() - startAt > 24_000L) return@launch
                if (probePaused[0]) {
                    delay(1_500L)
                    continue
                }
                val result = try {
                    suspendCancellableCoroutine<String?> { cont ->
                        view.evaluateJavascript(probeBlankJs) { r ->
                            if (cont.isActive) cont.resume(r)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                when (result?.trim()?.removeSurrounding("\"")) {
                    "1" -> {
                        blankDetected = false
                        return@launch
                    }
                    "0" -> {
                        emptyStreak++
                        // 连续 4 次空（~6s）且加载已结束 → 判白屏，但不退出协程以便慢页后续自动恢复
                        if (emptyStreak >= 4 && loadProgress >= 100 && !loadActive) {
                            blankDetected = true
                            pageVisualReady = true
                        }
                    }
                }
                delay(if (blankDetected) 2_000L else 1_500L)
            }
        }
    }

    /**
     * 读页面 storage 里的 token 并回调宿主（三通道共用）：
     * ① doUpdateVisitedHistory——SPA 路由切换（pushState）必触发，**主通道**
     *    （官方页登录成功是前端路由切换，onPageFinished 不会再触发，只作兜底）；
     * ② onPageFinished——整页加载兜底；
     * ③ 退出卸载前（DisposableEffect onDispose）——保证「登录完退回来数据表一定通」。
     * 触发条件：host 含 yktwx2.huel.edu.cn 即读（不排除 /plat/login）；
     * 读不到静默跳过，无副作用可高频执行；与上次相同不重复回调。
     */
    fun readAndAdoptToken(view: WebView) {
        val bridge = currentSessionBridge ?: return
        if (!isCardTrustedUrl(view.url)) return
        view.evaluateJavascript(bridge.readTokenJs) { r ->
            val token = r?.trim()?.removeSurrounding("\"")
                ?.takeIf { it.isNotBlank() && it != "null" }
            if (token != null && token != lastAdoptedToken[0]) {
                lastAdoptedToken[0] = token
                currentOnSessionToken?.invoke(token)
            }
        }
    }

    /** 仅 Debug 包打印 CardDebug 诊断日志 */
    fun logCardDebug(msg: String) {
        if (com.huelpocket.app.BuildConfig.DEBUG) {
            android.util.Log.i("CardDebug", msg)
        }
    }

    /** CardDebug 取证：仅 Debug 包在路由切换时 dump storage（值脱敏：前6字符+长度，遵守日志红线） */
    fun cardDebugDumpStorage(view: WebView) {
        if (!com.huelpocket.app.BuildConfig.DEBUG) return
        view.evaluateJavascript(
            """
            (function(){
                function m(v){ if(v==null) return null; v=''+v;
                    return v.length>40 ? v.slice(0,6)+'…('+v.length+'ch)' : v; }
                var o={u:location.pathname};
                try{ for(var i=0;i<localStorage.length;i++){
                    var k=localStorage.key(i); o['ls:'+k]=m(localStorage.getItem(k)); } }catch(e){}
                try{ for(var i=0;i<sessionStorage.length;i++){
                    var k=sessionStorage.key(i); o['ss:'+k]=m(sessionStorage.getItem(k)); } }catch(e){}
                return JSON.stringify(o);
            })()
            """.trimIndent(),
        ) { r -> logCardDebug("路由 storage: ${r ?: "null"}") }
    }

    val webView = remember(resolvedPoolKey, poolGeneration) {
        EmbeddedWebViewPool.obtain(context, resolvedPoolKey, backgroundColorArgb = surfaceColorArgb).apply {
            // SPA 路由（hash 路由 / history API）必需：显式再保证一次，不依赖池内初始配置
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // 复用池里已有页面时直接同步真实加载进度，避免 loadProgress=0 导致 15s 误判超时
            loadProgress = if (this.url != null) this.progress else 0
            // 同 URL 复用秒出（不闪遮罩）；换 URL 或首开或强制重载先遮罩掩盖旧帧/白底
            pageVisualReady = !alwaysReloadOnEnter &&
                this.url != null &&
                EmbeddedWebViewPool.lastInitialUrl(resolvedPoolKey) == url &&
                this.progress >= 80
            canGoBack = hasNavigableWebBack(this)
            setDownloadListener { dlUrl, userAgent, contentDisposition, mimeType, _ ->
                enqueueWebDownload(context, dlUrl, userAgent, contentDisposition, mimeType)
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, startUrl: String?, favicon: Bitmap?) {
                    // 兜底拦截服务端 302 跳转直达原生接管地址（如超星微信扫码中转页），避免卡在死页
                    if (startUrl != null &&
                        currentOnInterceptUrl?.invoke(startUrl) { next -> view.loadUrl(next) } == true
                    ) {
                        view.stopLoading()
                        val steps = computeWebBackSteps(view)
                        if (steps < 0) view.goBackOrForward(steps)
                        return
                    }
                    canGoBack = hasNavigableWebBack(view)
                    if (!startUrl.isNullOrBlank() && !startUrl.equals("about:blank", ignoreCase = true)) {
                        if (abandonedUrl[0] != startUrl) {
                            abandonedUrl[0] = null
                        }
                        activeLoadingUrl[0] = startUrl
                        clearErrorStates()
                        markLoadStarted()
                    }
                    super.onPageStarted(view, startUrl, favicon)
                }

                /**
                 * 导航分流：先交宿主自定义拦截，再按 scheme 分类为「WebView 加载 / 拉起外部 App /
                 * intent 协议 / 拦截」——否则 WebView 会直接给 ERR_UNKNOWN_URL_SCHEME 错误页。
                 */
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val reqUrl = request.url.toString()
                    if (currentOnInterceptUrl?.invoke(reqUrl) { next -> view.loadUrl(next) } == true) {
                        return true
                    }
                    return handleWebUrlAction(
                        context = context,
                        view = view,
                        requestUrl = request.url,
                        allowGenericExternalSchemes = currentAllowExternalPaymentSchemes,
                        onDebugLog = ::logCardDebug,
                    )
                }

                override fun onPageFinished(view: WebView, newUrl: String?) {
                    canGoBack = hasNavigableWebBack(view)
                    currentPageUrl = newUrl
                    activeLoadingUrl[0] = null
                    abandonedUrl[0] = null
                    val persisted = if (!mainFrameFailed) {
                        WebCookiePersistence.persistForUrl(newUrl)
                    } else {
                        0
                    }
                    if (persisted == 0) {
                        CookieManager.getInstance().flush()
                    }
                    loadActive = false
                    loadTimedOut = false // 首次（或再次）到达 onPageFinished：解除超时判定
                    if (loadProgress < 100 && view.progress >= 100) {
                        loadProgress = 100
                    }
                    currentOnPageFinished?.invoke(view.title, newUrl)
                    if (!mainFrameFailed && newUrl != null && !isTransientTransitUrl(newUrl)) {
                        cacheMissRetried[0] = false
                        scheduleBlankProbe(view)
                    }
                    // 连续高频重定向死循环检测（6s 内连续同一 URL ≥4 次才触发，正常往返浏览零误杀）
                    if (!mainFrameFailed &&
                        redirectLoopDetector.onPageFinished(newUrl, System.currentTimeMillis())
                    ) {
                        mainFrameFailed = true
                        bridgeInFlight = false
                        logCardDebug("连续重定向死循环: $newUrl")
                    }

                    // 会话桥（WebSessionBridge）：
                    // ① 正向注入——严格校验为 https://yktwx2.huel.edu.cn/plat/login 且 App 有 token
                    //    （与上次注入的不同，上限 2 次）：写入 sessionStorage → 跳 homeUrl，
                    //    SPA 重载后进入已登录态（App 登录一次 → 官方页免登）。
                    //    若同步缓存尚未预热完（冷启动后秒点官方页），切 IO 读取一次兜底再注入。
                    // ② 反向回收——仅在 https://yktwx2.huel.edu.cn 域名下按实测兜底链读页面 token 回调宿主
                    //    （官方页登录一次 → 数据表免登）；读不到 = 页面会话失效。
                    currentSessionBridge?.let { bridge ->
                        if (isCardLoginUrl(newUrl)) {
                            fun tryInjectToken(token: String?) {
                                if (token != null && injectedToken[0] != token && injectionCount < 2) {
                                    injectedToken[0] = token
                                    injectionCount++
                                    bridgeInFlight = true
                                    view.evaluateJavascript(bridge.writeTokenJs(token)) {
                                        view.loadUrl(bridge.injectedTargetUrl ?: bridge.homeUrl)
                                    }
                                } else {
                                    bridgeInFlight = false
                                    pageVisualReady = true
                                }
                            }
                            val syncToken = bridge.tokenProvider()
                            val asyncProvider = bridge.suspendTokenProvider
                            if (syncToken != null || asyncProvider == null) {
                                tryInjectToken(syncToken)
                            } else {
                                bridgeInFlight = true
                                scope.launch {
                                    val resolved = try {
                                        asyncProvider()
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                        null
                                    }
                                    if (isCardLoginUrl(view.url)) {
                                        tryInjectToken(resolved)
                                    } else {
                                        bridgeInFlight = false
                                        pageVisualReady = true
                                    }
                                }
                            }
                        } else if (isCardTrustedUrl(newUrl)) {
                            // 跳出登录页（注入成功后落地业务页）→ 撤掉遮罩
                            bridgeInFlight = false
                        }
                        // 反向回收（整页加载兜底通道；SPA 路由主通道在 doUpdateVisitedHistory）
                        if (isCardTrustedUrl(newUrl)) {
                            readAndAdoptToken(view)
                        }
                    }
                    // 登录后定向跳转：
                    // - 登录页本身 → 重置跳转状态（等待登录链完成）；
                    // - 首次落地到目标平台 → 立即跳目标页；
                    // - 跳过后仍落在个人中心等特征页 → 再跳一次（上限 2 次）。
                    val target = currentTargetUrlAfterLogin
                    if (target != null && newUrl != null && targetJumps < 2) {
                        val isLoginUrl = newUrl.contains("/cas/login", ignoreCase = true) ||
                            newUrl.contains("/clogin/login", ignoreCase = true)
                        when {
                            isLoginUrl -> jumpState[0] = false
                            !jumpState[0] &&
                                currentLandingUrlMarkers.any { newUrl.contains(it, ignoreCase = true) } -> {
                                jumpState[0] = true
                                targetJumps++
                                view.loadUrl(target)
                            }
                            currentRejumpUrlMarkers.any { newUrl.contains(it, ignoreCase = true) } -> {
                                targetJumps++
                                view.loadUrl(target)
                            }
                        }
                    }
                    // 所有桥注入/定向跳转判定完毕：无需继续盖住页面时立即撑开遮罩
                    if (!bridgeInFlight) {
                        pageVisualReady = true
                    }
                    super.onPageFinished(view, newUrl)
                }

                /**
                 * 首帧内容已上屏（比 onPageFinished 更早，SPA 也能及时撕遮罩）。
                 * 仍在桥注入中，或当前是即将被注入/定向跳转的过渡页时保持遮罩。
                 */
                override fun onPageCommitVisible(view: WebView, commitUrl: String?) {
                    if (!commitUrl.isNullOrBlank()) currentPageUrl = commitUrl
                    activeLoadingUrl[0] = null
                    blankDetected = false
                    val bridge = currentSessionBridge
                    val bridgeToken = bridge?.tokenProvider()
                    val bridgePending = bridge != null &&
                        isCardLoginUrl(commitUrl) &&
                        bridgeToken != null &&
                        injectedToken[0] != bridgeToken &&
                        injectionCount < 2
                    val jumpPending = currentTargetUrlAfterLogin != null &&
                        commitUrl != null &&
                        currentLandingUrlMarkers.any { commitUrl.contains(it, ignoreCase = true) } &&
                        targetJumps < 2
                    if (!bridgeInFlight && !bridgePending && !jumpPending) {
                        pageVisualReady = true
                    }
                    super.onPageCommitVisible(view, commitUrl)
                }

                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    canGoBack = hasNavigableWebBack(view)
                    if (!url.isNullOrBlank()) currentPageUrl = url
                    activeLoadingUrl[0] = null
                    blankDetected = false
                    if (WebCookiePersistence.persistForUrl(url) == 0) {
                        CookieManager.getInstance().flush()
                    }
                    // SPA 路由切换（pushState/replaceState）必触发——token 回收主通道 +
                    // CardDebug 取证（确认登录成功时 URL 变化与 token 键名）
                    if (isCardTrustedUrl(url) && currentSessionBridge != null) {
                        readAndAdoptToken(view)
                        cardDebugDumpStorage(view)
                    }
                    super.doUpdateVisitedHistory(view, url, isReload)
                }

                /**
                 * 渲染进程被系统回收（低内存 / 切微信支付后台清理）：
                 * 立即淘汰废实例并递增 poolGeneration 重建，返回 true 防止系统直接杀进程。
                 */
                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail?,
                ): Boolean {
                    blankProbeJob[0]?.cancel()
                    blankProbeJob[0] = null
                    httpErrorStatus = null
                    bridgeInFlight = false
                    loadActive = false
                    loadTimedOut = false
                    EmbeddedWebViewPool.evict(resolvedPoolKey)
                    reloadKey = 0
                    poolGeneration++
                    return true
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) {
                        val action = classifyMainFrameError(
                            errorCode = error.errorCode,
                            description = error.description?.toString(),
                            failingUrl = request.url?.toString(),
                            currentActiveUrl = activeLoadingUrl[0] ?: view.url,
                            alreadyRetriedCacheMiss = cacheMissRetried[0],
                            isPageLoading = loadActive,
                            abandonedUrl = abandonedUrl[0],
                        )
                        when (action) {
                            WebMainFrameErrorAction.IGNORE -> {
                                logCardDebug("忽略瞬态/过时主帧错误: code=${error.errorCode} desc=${error.description}")
                            }
                            WebMainFrameErrorAction.RECOVER_BY_RELOAD -> {
                                cacheMissRetried[0] = true
                                clearErrorStates()
                                logCardDebug("POST 表单回退触发 ERR_CACHE_MISS，自动刷新恢复")
                                view.reload()
                            }
                            WebMainFrameErrorAction.SHOW_FAILURE -> {
                                httpErrorStatus = null
                                mainFrameFailed = true
                                loadActive = false
                                bridgeInFlight = false
                                pageVisualReady = true
                            }
                        }
                    }
                    super.onReceivedError(view, request, error)
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    if (request.isForMainFrame &&
                        shouldTreatHttpErrorAsFailure(
                            statusCode = errorResponse.statusCode,
                            failingUrl = request.url?.toString(),
                            currentActiveUrl = activeLoadingUrl[0] ?: view.url,
                            isPageLoading = loadActive,
                            abandonedUrl = abandonedUrl[0],
                        )
                    ) {
                        httpErrorStatus = errorResponse.statusCode
                        mainFrameFailed = true
                        loadActive = false
                        loadTimedOut = false
                        bridgeInFlight = false
                        pageVisualReady = true
                        logCardDebug("主文档 HTTP ${errorResponse.statusCode}: ${request.url}")
                    }
                    super.onReceivedHttpError(view, request, errorResponse)
                }
            }
            // 进度条：SPA 分包加载慢，进度反馈能避免"假死"观感；
            // 关键进度值 + console 报错落 CardDebug（转圈取证通道）
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    loadProgress = newProgress
                    if (newProgress >= 100) {
                        loadActive = false
                    }
                    if (newProgress == 10 || newProgress == 50 || newProgress == 100) {
                        logCardDebug("进度 $newProgress% url=${view.url}")
                    }
                    super.onProgressChanged(view, newProgress)
                }

                override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                    val msg = consoleMessage?.message()
                    if (msg != null && (consoleMessage.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR ||
                            consoleMessage.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.WARNING)
                    ) {
                        logCardDebug(
                            "console[${consoleMessage.messageLevel()}]: ${msg.take(160)} @${consoleMessage.lineNumber()}",
                        )
                    }
                    return super.onConsoleMessage(consoleMessage)
                }
            }
        }
    }

    // 加载超时兜底：仅在页面首帧尚未画出且进度停滞在 80% 以下持续 20 秒时触发失败卡
    // （避免页面早已可见仅某条统计脚本挂起时被误杀，也避免复用页/BFCache 返回误触发）
    LaunchedEffect(resolvedPoolKey, poolGeneration, loadActive, loadAttempt) {
        if (!loadActive) return@LaunchedEffect
        delay(20_000L)
        if (!pageVisualReady && loadActive && loadProgress < 80 && !mainFrameFailed && !blankDetected) {
            loadTimedOut = true
            loadActive = false
            bridgeInFlight = false
            pageVisualReady = true
            logCardDebug("加载超时（20s 未画出首帧）: $currentUrl")
        }
    }

    // 会话桥注入遮罩兜底：防止重定向异常或跨域跳离导致转圈永久不消
    LaunchedEffect(bridgeInFlight) {
        if (!bridgeInFlight) return@LaunchedEffect
        delay(10_000L)
        bridgeInFlight = false
        pageVisualReady = true
    }

    // 首帧遮罩安全兜底：异常跳转/事件缺失时 8s 后强制撑开，不让转圈卡死
    LaunchedEffect(pageVisualReady, bridgeInFlight, resolvedPoolKey) {
        if (pageVisualReady && !bridgeInFlight) return@LaunchedEffect
        delay(8_000L)
        pageVisualReady = true
    }

    // 主题/深浅色切换时同步 WebView 底色，避免加载间隙或半透明帧露出白底
    LaunchedEffect(webView, surfaceColorArgb) {
        webView.setBackgroundColor(surfaceColorArgb)
    }

    // 首次进入 / 目标 URL 变化加载；切 Tab 回来若初始 URL 未变且页面已加载则直接复用不刷新；
    // reloadKey>0 = 重试当前页；externalRestartKey 递增 = 重走初始（登录）链路
    LaunchedEffect(url, resolvedPoolKey, reloadKey, externalRestartKey, poolGeneration) {
        when {
            externalRestartKey > 0 && externalRestartKey != lastRestartKey -> {
                lastRestartKey = externalRestartKey
                targetJumps = 0
                redirectLoopDetector.reset()
                cacheMissRetried[0] = false
                clearErrorStates()
                bridgeInFlight = false
                injectionCount = 0
                injectedToken[0] = null
                pageVisualReady = false
                EmbeddedWebViewPool.rememberInitialUrl(resolvedPoolKey, url)
                activeLoadingUrl[0] = url
                markLoadStarted()
                webView.loadUrl(url)
            }
            reloadKey > 0 -> {
                redirectLoopDetector.reset()
                cacheMissRetried[0] = false
                clearErrorStates()
                bridgeInFlight = false
                pageVisualReady = false
                markLoadStarted()
                val loadedUrl = webView.url
                if (loadedUrl.isNullOrBlank() ||
                    loadedUrl.equals("about:blank", ignoreCase = true) ||
                    (!loadedUrl.startsWith("http://", ignoreCase = true) &&
                        !loadedUrl.startsWith("https://", ignoreCase = true))
                ) {
                    EmbeddedWebViewPool.rememberInitialUrl(resolvedPoolKey, url)
                    activeLoadingUrl[0] = url
                    webView.loadUrl(url)
                } else {
                    activeLoadingUrl[0] = loadedUrl
                    webView.reload()
                }
            }
            webView.url == null ||
                EmbeddedWebViewPool.lastInitialUrl(resolvedPoolKey) != url ||
                (alwaysReloadOnEnter && !enterReloadConsumed[0]) -> {
                enterReloadConsumed[0] = true
                redirectLoopDetector.reset()
                cacheMissRetried[0] = false
                clearErrorStates()
                bridgeInFlight = false
                pageVisualReady = false
                EmbeddedWebViewPool.rememberInitialUrl(resolvedPoolKey, url)
                activeLoadingUrl[0] = url
                markLoadStarted()
                webView.loadUrl(url)
            }
        }
    }

    /**
     * 智能网页后退：
     * 1. 通过 [computeWebBackSteps] 自动跳过 CAS 过期 ticket、微信/支付宝中转壳、登录跳转页与重复记录；
     * 2. 提前清零旧错误/加载超时态并记录 [abandonedUrl]，防止 BFCache 瞬时恢复被旧失败卡或迟到错误盖死；
     * 3. 若历史栈前方已无真实内容页，直接干净退出到 App。
     */
    fun navigateBackInWebView() {
        val steps = computeWebBackSteps(webView)
        if (steps < 0) {
            abandonedUrl[0] = webView.url
            activeLoadingUrl[0] = null
            loadActive = false
            redirectLoopDetector.reset()
            cacheMissRetried[0] = false
            clearErrorStates()
            bridgeInFlight = false
            pageVisualReady = true
            webView.goBackOrForward(steps)
            canGoBack = hasNavigableWebBack(webView)
        } else {
            onBack?.invoke()
        }
    }

    BackHandler(enabled = true) { navigateBackInWebView() }

    // 生命周期：后台（微信支付拉起等）暂停并取消探测；回前台撤掉误判的失败卡并重新探测（跳过支付/OAuth 中转页）
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, resolvedPoolKey, webView) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    probePaused[0] = true
                    blankProbeJob[0]?.cancel()
                    blankProbeJob[0] = null
                }
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    probePaused[0] = false
                    blankDetected = false
                    loadTimedOut = false
                    if (webView.url != null && !isTransientTransitUrl(webView.url)) {
                        scheduleBlankProbe(webView)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 卸载前落盘 Cookie、回收 token，再归还复用池；
    // 若当前处于失败/HTTP 5xx/超时/白屏态，直接从池中淘汰，防止下次进入仍显示旧错误页。
    DisposableEffect(resolvedPoolKey, webView) {
        onDispose {
            blankProbeJob[0]?.cancel()
            blankProbeJob[0] = null
            val failedOnExit = mainFrameFailed || loadTimedOut || blankDetected || httpErrorStatus != null
            if (failedOnExit) {
                CookieManager.getInstance().flush()
                EmbeddedWebViewPool.evictIfMatches(resolvedPoolKey, webView)
            } else {
                if (WebCookiePersistence.persistForUrl(webView.url) == 0) {
                    CookieManager.getInstance().flush()
                }
                readAndAdoptToken(webView)
                EmbeddedWebViewPool.detach(
                    key = resolvedPoolKey,
                    appContext = context.applicationContext,
                    expectedView = webView,
                )
            }
        }
    }

    fun openCurrentInBrowser() {
        openWebUrlInExternalBrowser(
            context = context,
            currentUrl = webView.url,
            fallbackUrl = url,
            onDebugLog = ::logCardDebug,
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(surfaceColor)
            .statusBarsPadding()
            .imePadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            WebAutofillBanner(
                visible = !autofillDismissed && !bridgeInFlight && !mainFrameFailed && !loadTimedOut,
                site = autofillSite,
                account = autofillCreds?.first,
                onFillClick = {
                    val site = autofillSite ?: return@WebAutofillBanner
                    val creds = autofillCreds ?: return@WebAutofillBanner
                    val js = buildAutofillJs(site, creds.first, creds.second)
                    webView.evaluateJavascript(js) { raw ->
                        context.safeToast(autofillFeedbackMessage(site, raw))
                    }
                },
                onDismiss = { autofillDismissed = true },
            )

            Box(Modifier.weight(1f)) {
                // key(webView)：渲染进程回收后换成新实例，AndroidView 必须跟着重建
                key(webView) {
                    AndroidView(
                        factory = { webView },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // 首帧/桥注入不透明遮罩：主题底色盖住登录页闪现与白底（入场无动画，退场 180ms 淡出）
                EmbeddedLoadingOverlay(
                    visible = (!pageVisualReady || bridgeInFlight) &&
                        !mainFrameFailed && !loadTimedOut && !blankDetected,
                    surfaceColor = surfaceColor,
                    bridgeInFlight = bridgeInFlight,
                )

                // 加载进度条（SPA 分包慢时给反馈，100% 后消失）
                if (loadProgress in 1..99) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                when {
                    mainFrameFailed || loadTimedOut -> {
                        val (resolvedTitle, resolvedHint) = resolveWebFailureCopy(
                            httpErrorStatus = httpErrorStatus,
                            defaultTitle = failureTitle,
                            defaultHint = failureHint,
                        )
                        // 自定义友好错误卡：以主题底色完全遮住底层系统/网关裸错误页
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(surfaceColor)
                                .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassCard(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.padding(20.dp).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(resolvedTitle, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        resolvedHint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (canGoBack) {
                                            GlassButton(onClick = { navigateBackInWebView() }) {
                                                Text("返回上一页")
                                            }
                                        }
                                        GlassButton(
                                            onClick = { triggerReload() },
                                            style = GlassButtonStyle.Prominent,
                                        ) { Text("重试") }
                                        if (failureExtraActionLabel != null && onFailureExtraAction != null) {
                                            GlassButton(onClick = onFailureExtraAction) {
                                                Text(failureExtraActionLabel)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    blankDetected -> {
                        // 白屏：官方 SPA 只渲染了装饰没渲染内容（JS 异常/资源失败）
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(surfaceColor)
                                .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassCard(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.padding(20.dp).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text("页面加载失败", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "官方页面没有正常渲染。可重试，或用系统浏览器打开。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (canGoBack) {
                                            GlassButton(onClick = { navigateBackInWebView() }) {
                                                Text("返回上一页")
                                            }
                                        }
                                        GlassButton(
                                            onClick = { triggerReload() },
                                            style = GlassButtonStyle.Prominent,
                                        ) { Text("重试") }
                                        GlassButton(onClick = { openCurrentInBrowser() }) {
                                            Text("用浏览器打开")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 底部单手悬浮操作条（无顶栏占地、键盘弹起自动隐藏）
            WebBottomControlBar(
                title = title,
                subtitle = subtitle,
                canGoBack = canGoBack,
                onNavigateBack = { navigateBackInWebView() },
                onRefresh = { triggerReload() },
                onClose = onBack,
                onOpenInBrowser = if (showOpenInBrowserAction) ({ openCurrentInBrowser() }) else null,
            )
        }
    }
}

/**
 * 内嵌 WebView 不透明加载遮罩。
 *
 * 单独抽成非 [androidx.compose.foundation.layout.ColumnScope] 上下文，
 * 以免误调 `ColumnScope.AnimatedVisibility` 重载。
 */
@Composable
private fun EmbeddedLoadingOverlay(
    visible: Boolean,
    surfaceColor: androidx.compose.ui.graphics.Color,
    bridgeInFlight: Boolean,
) {
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(tween(180)),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(surfaceColor),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PaperFoldLoadingIndicator(size = 64.dp)
                if (bridgeInFlight) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "正在进入…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * 官方页会话桥：App 原生 token ↔ 官方 H5 sessionStorage 双向互通。
 *
 * 实测依据（2026-10-29，CardDebug dump + app.8060e4dc.js 静态分析）：
 * - 官方 Vuex state 初始化（@57220）：
 *   `token = sessionStorage.getItem("access_token")`、`token_type = sessionStorage.getItem("token_type")`
 *   ——SPA 每次页面加载都从 sessionStorage 恢复会话；
 * - Login mutation（@59628）写入同键名；正常会话 token_type = "bearer"（getTokenAfter）；
 * - localStorage 无 token（全是配置），无 cookie。
 *
 * 正向（App → 页面）：登录页落地后 [writeTokenJs] 写入 → 跳 [homeUrl]，SPA 重载恢复登录态；
 * 反向（页面 → App）：[readTokenJs] 兜底链读回 token（官方页登录一次 → 数据表免登）。
 */
class WebSessionBridge(
    /** App 持有的官方平台 token；null = 未登录（页面走自己的登录表单） */
    val tokenProvider: () -> String?,
    /** 冷启动同步缓存未预热完时的 IO 兜底读取（避免刚切 Tab 秒点官方页漏注入） */
    val suspendTokenProvider: (suspend () -> String?)? = null,
    /** 把 token 写入页面 sessionStorage 的 JS（evaluateJavascript 执行） */
    val writeTokenJs: (String) -> String,
    /** 从页面存储读 token 的 JS（返回空串/null = 页面未登录；实测兜底链） */
    val readTokenJs: String,
    /** 注入完成后跳转的官方主页（SPA 重载时从 sessionStorage 恢复会话） */
    val homeUrl: String,
    /** 子应用目标页（电费等）：注入后优先跳这里（token 已入 sessionStorage，
     *  子应用 SPA 自带 synjones-auth 头请求，不缺上下文）；null = 跳 homeUrl */
    val injectedTargetUrl: String? = null,
)
