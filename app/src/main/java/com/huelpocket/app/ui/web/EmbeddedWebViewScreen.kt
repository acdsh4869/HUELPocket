package com.huelpocket.app.ui.web

import android.annotation.SuppressLint
import android.content.Intent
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.life.safeToast
import com.huelpocket.app.ui.nav.HideBottomDockWhileActive
import com.huelpocket.glassui.GlassButton
import com.huelpocket.glassui.GlassButtonStyle
import com.huelpocket.glassui.GlassIconButton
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
    // 重定向循环检测：同 URL 连续 onPageFinished ≥3 次 = 循环 → 失败卡（重试/重启时清空）
    val finishCounts = remember(resolvedPoolKey) { HashMap<String, Int>() }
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
            runCatching { loadAutofillCredentialsFor(autofillSite) }.getOrNull()
        } else {
            null
        }
    }

    fun markLoadStarted() {
        loadTimedOut = false
        loadActive = true
        loadAttempt++
    }

    fun triggerReload() {
        finishCounts.clear()
        httpErrorStatus = null
        mainFrameFailed = false
        blankDetected = false
        loadTimedOut = false
        bridgeInFlight = false
        reloadKey++
    }

    // 白屏探测（两层）：
    // A. SPA（#app）挂载点存在但 innerHTML 为空 = 只渲染壳；
    // B. 兜底泛化：body 文本 <10 字符且无任何可交互元素（input/button/a 全零）
    //    ——覆盖无 #app 结构的页面（电费等子应用页），任何结构都逃不过这层。
    // 返回 '1' = 有内容；'0' = 白屏；'2' = 结构不适用（传统多页站，不判定）。
    val probeBlankJs = """
        (function(){
            var app = document.querySelector('#app');
            if (app && (!app.innerHTML || app.innerHTML.trim().length === 0)) return '0';
            var txt = (document.body && document.body.innerText || '').trim();
            if (txt.length < 10) {
                // 等待类文案不算白屏：官方「支付结果 · 请稍候...」等轮询页文字少但合法
                if (/请稍候|加载中|loading|等待|正在/i.test(txt)) return '1';
                // 有可交互元素或有视觉元素（img/svg 图标）也不算白屏
                var n = document.querySelectorAll('input,button,a,img,svg').length;
                if (n === 0) return '0';
            }
            return '1';
        })()
    """.trimIndent()

    /**
     * 白屏探测（可取消协程轮询版）：onPageFinished 后 1.2s 起，每 1.5s 一次，最多持续 15s。
     * 离开页面或退后台（ON_PAUSE）时立刻取消协程，避免 Handler 泄漏与后台无限空转。
     */
    fun scheduleBlankProbe(view: WebView) {
        blankProbeJob[0]?.cancel()
        blankProbeJob[0] = scope.launch {
            var emptyStreak = 0
            val startAt = System.currentTimeMillis()
            delay(1_200L)
            while (isActive) {
                if (view.url == null) return@launch
                if (System.currentTimeMillis() - startAt > 15_000L) return@launch
                if (probePaused[0]) {
                    delay(1_500L)
                    continue
                }
                val result = runCatching {
                    suspendCancellableCoroutine<String?> { cont ->
                        view.evaluateJavascript(probeBlankJs) { r ->
                            if (cont.isActive) cont.resume(r)
                        }
                    }
                }.getOrNull()
                when (result?.trim()?.removeSurrounding("\"")) {
                    "1" -> {
                        blankDetected = false
                        return@launch
                    }
                    "0" -> {
                        emptyStreak++
                        // 连续两次空 且 加载进度已满 → 判白屏
                        if (emptyStreak >= 2 && loadProgress >= 100) {
                            blankDetected = true
                            pageVisualReady = true
                            return@launch
                        }
                    }
                }
                delay(1_500L)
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
            // 同 URL 复用秒出（不闪遮罩）；换 URL 或首开先遮罩掩盖旧帧/白底
            pageVisualReady = this.url != null &&
                EmbeddedWebViewPool.lastInitialUrl(resolvedPoolKey) == url &&
                this.progress >= 80
            canGoBack = this.canGoBack()
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, startUrl: String?, favicon: Bitmap?) {
                    markLoadStarted()
                    super.onPageStarted(view, startUrl, favicon)
                }

                /**
                 * 导航分流：http/https 交给 WebView 正常加载；其余 scheme 由
                 * [resolveWebUrlAction] 分类为「拉起外部 App / intent 协议 / 拦截」——
                 * 否则 WebView 会直接给 ERR_UNKNOWN_URL_SCHEME 错误页。
                 */
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val reqUrl = request.url.toString()
                    val action = resolveWebUrlAction(
                        url = reqUrl,
                        scheme = request.url.scheme,
                        allowGenericExternalSchemes = currentAllowExternalPaymentSchemes,
                    )
                    when (action) {
                        WebUrlAction.LoadInWebView -> return false

                        is WebUrlAction.LaunchExternal -> {
                            try {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, request.url)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                                action.launchToast?.let { context.safeToast(it) }
                            } catch (e: Throwable) {
                                logCardDebug(
                                    "外部 scheme 拉起失败: app=${action.appLabel} " +
                                        "url=$reqUrl err=${e.javaClass.simpleName}",
                                )
                                val hint = if (action.appLabel != null) {
                                    "未安装${action.appLabel}，请安装后重试或在系统浏览器中打开"
                                } else {
                                    "未安装对应应用，可点击右上角在系统浏览器中打开"
                                }
                                context.safeToast(hint)
                            }
                            return true
                        }

                        WebUrlAction.LaunchAndroidIntent -> {
                            // intent:// 必须 parseUri 解析：强制加 BROWSABLE、清掉
                            // component / selector（防被页面指定组件/选择器定向拉起）
                            try {
                                val parsed = Intent.parseUri(reqUrl, Intent.URI_INTENT_SCHEME)
                                parsed.addCategory(Intent.CATEGORY_BROWSABLE)
                                parsed.component = null
                                parsed.selector = null
                                parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(parsed)
                            } catch (e: Throwable) {
                                logCardDebug(
                                    "intent 解析/拉起失败: url=$reqUrl err=${e.javaClass.simpleName}",
                                )
                                // 官方约定：拉起失败时页面会给 http/https 回退地址
                                val fallback = runCatching {
                                    Intent.parseUri(reqUrl, Intent.URI_INTENT_SCHEME)
                                        .getStringExtra("browser_fallback_url")
                                }.getOrNull()
                                if (fallback != null &&
                                    (fallback.startsWith("http://", true) ||
                                        fallback.startsWith("https://", true))
                                ) {
                                    view.loadUrl(fallback)
                                } else {
                                    context.safeToast(
                                        "未安装对应应用，可点击右上角在系统浏览器中打开",
                                    )
                                }
                            }
                            return true
                        }

                        is WebUrlAction.Block -> {
                            logCardDebug("scheme 拦截: url=$reqUrl toast=${action.toastMessage}")
                            action.toastMessage?.let { context.safeToast(it) }
                            return true
                        }
                    }
                }

                override fun onPageFinished(view: WebView, newUrl: String?) {
                    canGoBack = view.canGoBack()
                    currentPageUrl = newUrl
                    CookieManager.getInstance().flush()
                    if (!mainFrameFailed) {
                        WebCookiePersistence.persistForUrl(newUrl)
                    }
                    loadActive = false
                    loadTimedOut = false // 首次（或再次）到达 onPageFinished：解除超时判定
                    if (loadProgress < 100 && view.progress >= 100) {
                        loadProgress = 100
                    }
                    currentOnPageFinished?.invoke(view.title, newUrl)
                    if (!mainFrameFailed) {
                        scheduleBlankProbe(view)
                    }
                    // 重定向循环检测：同 URL 在本页面生命周期内 onPageFinished 达 3 次
                    // = 循环（阈值取 3 防 SPA 自身正常刷新误判）→ 显示失败卡
                    if (newUrl != null) {
                        finishCounts[newUrl] = (finishCounts[newUrl] ?: 0) + 1
                        if (finishCounts[newUrl] ?: 0 >= 3) {
                            mainFrameFailed = true
                            bridgeInFlight = false
                        }
                        logCardDebug("onPageFinished: $newUrl (第${finishCounts[newUrl]}次)")
                    }

                    // 会话桥（WebSessionBridge）：
                    // ① 正向注入——落在登录页且 App 有 token（与上次注入的不同，上限 2 次）：
                    //    写入 sessionStorage（官方 Vuex 初始化从这里恢复会话）→ 跳 homeUrl，
                    //    SPA 重载后进入已登录态（App 登录一次 → 官方页免登）。
                    //    若同步缓存尚未预热完（冷启动后秒点官方页），切 IO 读取一次兜底再注入。
                    // ② 反向回收——落在业务页：按实测兜底链读页面 token 回调宿主
                    //    （官方页登录一次 → 数据表免登）；读不到 = 页面会话失效。
                    currentSessionBridge?.let { bridge ->
                        if (newUrl?.contains("/plat/login") == true) {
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
                                    val resolved = runCatching { asyncProvider() }.getOrNull()
                                    if (view.url?.contains("/plat/login") == true) {
                                        tryInjectToken(resolved)
                                    } else {
                                        bridgeInFlight = false
                                        pageVisualReady = true
                                    }
                                }
                            }
                        } else if (newUrl?.contains("yktwx2.huel.edu.cn") == true) {
                            // 跳出登录页（注入成功后落地业务页）→ 撤掉遮罩
                            bridgeInFlight = false
                        }
                        // 反向回收（整页加载兜底通道；SPA 路由主通道在 doUpdateVisitedHistory）
                        if (newUrl?.contains("yktwx2.huel.edu.cn") == true) {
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
                    val bridge = currentSessionBridge
                    val bridgeToken = bridge?.tokenProvider()
                    val bridgePending = bridge != null &&
                        commitUrl?.contains("/plat/login") == true &&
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
                    canGoBack = view.canGoBack()
                    if (!url.isNullOrBlank()) currentPageUrl = url
                    CookieManager.getInstance().flush()
                    WebCookiePersistence.persistForUrl(url)
                    // SPA 路由切换（pushState/replaceState）必触发——token 回收主通道 +
                    // CardDebug 取证（确认登录成功时 URL 变化与 token 键名）
                    if (url?.contains("yktwx2.huel.edu.cn") == true && currentSessionBridge != null) {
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
                        httpErrorStatus = null
                        mainFrameFailed = true
                        loadActive = false
                        bridgeInFlight = false
                        pageVisualReady = true
                    }
                    super.onReceivedError(view, request, error)
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    if (request.isForMainFrame && isServerErrorHttpStatus(errorResponse.statusCode)) {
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

    // 加载超时兜底：仅在实际发起整页加载后 15 秒内仍未完成 → 停止转圈显示失败卡
    // （切回复用页面不启动计时，彻底杜绝复用 15 秒误弹失败卡）
    LaunchedEffect(resolvedPoolKey, poolGeneration, loadActive, loadAttempt) {
        if (!loadActive) return@LaunchedEffect
        delay(15_000L)
        if (loadActive && loadProgress < 100 && !mainFrameFailed && !blankDetected) {
            loadTimedOut = true
            loadActive = false
            bridgeInFlight = false
            pageVisualReady = true
            logCardDebug("加载超时（15s 未达 onPageFinished）: $currentUrl")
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
                finishCounts.clear()
                httpErrorStatus = null
                mainFrameFailed = false
                blankDetected = false
                loadTimedOut = false
                bridgeInFlight = false
                injectionCount = 0
                injectedToken[0] = null
                pageVisualReady = false
                EmbeddedWebViewPool.rememberInitialUrl(resolvedPoolKey, url)
                markLoadStarted()
                webView.loadUrl(url)
            }
            reloadKey > 0 -> {
                finishCounts.clear()
                httpErrorStatus = null
                mainFrameFailed = false
                blankDetected = false
                loadTimedOut = false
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
                    webView.loadUrl(url)
                } else {
                    webView.reload()
                }
            }
            webView.url == null || EmbeddedWebViewPool.lastInitialUrl(resolvedPoolKey) != url -> {
                finishCounts.clear()
                httpErrorStatus = null
                mainFrameFailed = false
                blankDetected = false
                loadTimedOut = false
                bridgeInFlight = false
                pageVisualReady = false
                EmbeddedWebViewPool.rememberInitialUrl(resolvedPoolKey, url)
                markLoadStarted()
                webView.loadUrl(url)
            }
        }
    }

    BackHandler(enabled = true) {
        if (webView.canGoBack()) webView.goBack() else onBack?.invoke()
    }

    // 生命周期：后台（微信支付拉起等）暂停并取消探测；回前台撤掉误判的失败卡并重新探测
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
                    if (webView.url != null) {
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
            CookieManager.getInstance().flush()
            val failedOnExit = mainFrameFailed || loadTimedOut || blankDetected || httpErrorStatus != null
            if (failedOnExit) {
                EmbeddedWebViewPool.evictIfMatches(resolvedPoolKey, webView)
            } else {
                WebCookiePersistence.persistForUrl(webView.url)
                readAndAdoptToken(webView)
                EmbeddedWebViewPool.detach(
                    key = resolvedPoolKey,
                    appContext = context.applicationContext,
                    expectedView = webView,
                )
            }
        }
    }

    // 底部留白取 max(imeBottom, navigationBarsBottom)；本页始终隐藏悬浮 Dock，无需再叠加 dock 余量
    val bottomInsets = WindowInsets.ime
        .union(WindowInsets.navigationBars)
        .only(WindowInsetsSides.Bottom)

    Box(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .windowInsetsPadding(bottomInsets),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    onBack?.let { back ->
                        GlassIconButton(onClick = back) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                    Column(
                        Modifier.weight(1f).padding(
                            horizontal = if (onBack == null) 16.dp else 8.dp,
                            vertical = 6.dp,
                        ),
                    ) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        subtitle?.let {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    GlassIconButton(onClick = { triggerReload() }) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "刷新页面",
                        )
                    }
                    // 逃生通道：WebView 内打不开（登录控件异常 / 支付渠道限制）时
                    // 拿当前真实页面地址交系统浏览器打开
                    if (showOpenInBrowserAction) {
                        Spacer(Modifier.width(4.dp))
                        GlassIconButton(
                            onClick = {
                                val current = webView.url
                                val target = if (
                                    current != null &&
                                    (current.startsWith("http://", true) ||
                                        current.startsWith("https://", true))
                                ) {
                                    current
                                } else {
                                    url
                                }
                                try {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(target))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                } catch (e: Throwable) {
                                    logCardDebug(
                                        "系统浏览器打开失败: target=$target " +
                                            "err=${e.javaClass.simpleName}",
                                    )
                                    context.safeToast("未找到可用的系统浏览器")
                                }
                            },
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "在系统浏览器中打开",
                            )
                        }
                    }
                }
            }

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
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        GlassButton(
                                            onClick = { triggerReload() },
                                            style = GlassButtonStyle.Prominent,
                                        ) { Text("重试") }
                                        GlassButton(onClick = {
                                            val target = webView.url ?: url
                                            runCatching {
                                                context.startActivity(
                                                    android.content.Intent(
                                                        android.content.Intent.ACTION_VIEW,
                                                        android.net.Uri.parse(target),
                                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                                )
                                            }
                                        }) { Text("用浏览器打开") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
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
