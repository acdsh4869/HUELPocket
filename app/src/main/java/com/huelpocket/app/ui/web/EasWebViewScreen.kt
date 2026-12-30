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
import android.webkit.WebSettings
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.nav.HideBottomDockWhileActive
import com.huelpocket.glassui.GlassButton
import com.huelpocket.glassui.GlassButtonStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * 在登录页挂载一次性输入法/输入交互守卫：
 * - `compositionstart` / `compositionend`：捕获百度输入法等拼音组词未上屏态（此时 input.value 可能仍为空）；
 * - `input` / `beforeinput`：捕获任何真实键入或回删清空瞬间（不依赖 focus，避免被正方自动聚焦误判）。
 */
private val INSTALL_TYPING_GUARD_JS = """
(function(){
  try {
    if (window.__hpInputGuardInstalled) return '1';
    window.__hpInputGuardInstalled = true;
    window.__hpUserInteracted = false;
    window.__hpComposing = false;
    function mark(){ window.__hpUserInteracted = true; }
    document.addEventListener('compositionstart', function(){
      window.__hpComposing = true;
      window.__hpUserInteracted = true;
    }, true);
    document.addEventListener('compositionend', function(){
      window.__hpComposing = false;
      window.__hpUserInteracted = true;
    }, true);
    document.addEventListener('input', mark, true);
    document.addEventListener('beforeinput', mark, true);
    return '1';
  } catch (e) { return '0'; }
})()
""".trimIndent()

/**
 * 判断用户是否已经在登录页输入了内容：'1' = 有输入（不能重载），'0' = 没输入（可以重登并重载）。
 *
 * 判据结合「已触发 compositionstart/input 交互标记」与「可见输入框内有非空内容」，**不看焦点**：
 * 正方登录页加载后会自动聚焦用户名框，若把焦点算成「在输入」，自动重登将永不执行。
 * 必须排除 type=hidden：该页有 18 个隐藏域（csrftoken / xxdm / dlsfbxyzm …）
 * value 全非空，不过滤的话本函数恒返回 '1'。
 *
 * 读不到 / 出错 → 返回 '1'（按「有输入」处理，宁可放弃本次免登也不冲掉用户输入）。
 */
private val USER_TYPING_JS = """
(function(){
  function visible(el){
    if (!el) return false;
    if (el.type === 'hidden') return false;
    if (el.offsetParent === null) return false;
    var r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }
  try {
    if (window.__hpComposing === true || window.__hpUserInteracted === true) return '1';
    var ins = document.querySelectorAll('input, textarea');
    for (var i = 0; i < ins.length; i++) {
      if (visible(ins[i]) && ins[i].value && ins[i].value.length > 0) return '1';
    }
    return '0';
  } catch (e) { return '1'; }
})()
""".trimIndent()

/**
 * 教务 WebView 的固定池 key。
 *
 * 不随 url 变化：从「学习」卡进入、切 Tab 回来、返回键退出再进入，
 * 拿到的都是同一个实例（页面滚动位置、表单输入、history 全都还在）。
 */
private const val EAS_POOL_KEY = "eas_home"

/** 会话 Cookie 写入域：根路径给登录跳转用，`/jwglxt` 给业务页用 */
private const val EAS_COOKIE_ROOT = "https://xk.huel.edu.cn/"
private const val EAS_COOKIE_URL = "https://xk.huel.edu.cn/jwglxt"

/**
 * 教务官方页免登容器（二期）。
 *
 * 打开前把 OkHttp 会话的 JSESSIONID 注入 CookieManager（域 xk.huel.edu.cn），
 * WebView 免登直达功能页；页面跳回登录页 = 会话失效 → 静默重登 → 重新注入 → 重载。
 *
 * 会话是**双向**的：
 * - App → WebView：TokenStore 里的会话在首次进入 / 会话真的换新时注入；
 * - WebView → App：用户直接在官方页登录成功后，页面落下的 JSESSIONID 会被采纳回
 *   TokenStore（否则数据表仍拿着过期会话，表现为「网页能看、卡片空」）。
 *
 * 实例来自 [EmbeddedWebViewPool]：切 Tab / 返回都不销毁，避免每次重建导致重新登录。
 */
@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EasWebViewScreen(
    title: String,
    url: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
) {
    // 全屏教务 WebView 期间隐藏底部悬浮 Dock
    HideBottomDockWhileActive()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceColorArgb = surfaceColor.toArgb()
    var canGoBack by remember { mutableStateOf(false) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    var httpErrorStatus by remember { mutableStateOf<Int?>(null) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var loadActive by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var loadTimedOut by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var sessionReloading by remember { mutableStateOf(false) }
    // 首帧/重载/自动重登不透明遮罩：页面真正画出内容前用主题底色盖住旧帧与白底
    var pageVisualReady by remember { mutableStateOf(false) }
    // 主线程同步防重入标记：beginLogin 异步往返期间若再次触发 onPageFinished，绝不重置守卫或并发重登
    val reloginInFlight = remember(url) { booleanArrayOf(false) }
    // 自动重登每屏只做一次：注入失败（密码已改/会话服务异常）时避免无限重载
    var autoReloginTried by remember(url) { mutableStateOf(false) }
    // 渲染进程被系统回收后递增：强制换一个池实例（旧实例已不可用，触碰即崩）
    var poolGeneration by remember { mutableIntStateOf(0) }
    // 当前落地 URL：用于停在登录页（例如遇验证码）时展示「一键填入」胶囊
    var currentPageUrl by remember { mutableStateOf<String?>(null) }
    var autofillDismissed by remember { mutableStateOf(false) }
    var autofillCreds by remember { mutableStateOf<Pair<String, String>?>(null) }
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

    /** 页面里是否已有用户输入（有就不能重载，否则输入会被冲掉）。 */
    suspend fun hasUserInput(view: WebView): Boolean {
        val raw = try {
            suspendCancellableCoroutine<String?> { cont ->
                view.evaluateJavascript(USER_TYPING_JS) { r ->
                    if (cont.isActive) cont.resume(r)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        return parseTypingResult(raw)
    }

    /** 在教务登录页挂载 compositionstart/input 交互守卫（幂等） */
    fun installTypingGuardIfLoginPage(view: WebView, pageUrl: String?) {
        if (isEasLoginPage(pageUrl)) {
            runCatching { view.evaluateJavascript(INSTALL_TYPING_GUARD_JS, null) }
        }
    }

    /**
     * 把 TokenStore 里的会话写进 CookieManager。
     *
     * @return true = 这次**覆盖了一个不同的旧会话**（调用方据此决定是否重载页面）。
     *
     * 只在两种情况下写：
     * ① TokenStore 的会话比上次注入的新（真的重登过）；
     * ② CookieManager 里根本没有 JSESSIONID（首启 / 进程重建 / 被清）。
     * 其余情况一律不写 —— 否则回前台、切 Tab 时旧会话会顶掉 WebView 自己登录
     * 拿到的新会话（原来的「切一下就要重新登录」就是这么来的）。
     */
    fun injectSessionCookie(targetView: WebView): Boolean {
        val sessionId = AppGraph.tokenStore.zfSessionId.orEmpty()
        if (sessionId.isBlank()) return false
        val lastInjected = EmbeddedWebViewPool.lastInjectedSessionId(EAS_POOL_KEY)
        val cookieSessionId = extractCookieValue(
            CookieManager.getInstance().getCookie(targetView.url ?: EAS_COOKIE_URL),
            "JSESSIONID",
        )
        if (sessionId == lastInjected && !cookieSessionId.isNullOrBlank()) return false
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(targetView, true)
            val persistent = "JSESSIONID=$sessionId; Path=/jwglxt; Max-Age=$DEFAULT_PERSIST_MAX_AGE_SECONDS; Secure"
            setCookie(EAS_COOKIE_ROOT, persistent)
            setCookie(EAS_COOKIE_URL, persistent)
            flush()
        }
        EmbeddedWebViewPool.rememberInjectedSessionId(EAS_POOL_KEY, sessionId)
        return lastInjected != null && lastInjected != sessionId
    }

    // 已发起加载的 URL 去重表（[0]）；与 webView 同生命周期
    val lastDispatchedUrl = remember(url, poolGeneration) { arrayOfNulls<String>(1) }
    val activeLoadingUrl = remember(url, poolGeneration) { arrayOfNulls<String>(1) }
    val abandonedUrl = remember(url, poolGeneration) { arrayOfNulls<String>(1) }
    val cacheMissRetried = remember(url, poolGeneration) { booleanArrayOf(false) }
    val redirectLoopDetector = remember(url, poolGeneration) { RedirectLoopDetector() }

    fun markEasLoadStarted() {
        loadTimedOut = false
        loadActive = true
        loadAttempt++
    }

    fun clearEasErrorStates() {
        httpErrorStatus = null
        mainFrameFailed = false
        loadTimedOut = false
    }

    val webView = remember(url, poolGeneration) {
        EmbeddedWebViewPool.obtain(context, EAS_POOL_KEY, backgroundColorArgb = surfaceColorArgb).apply {
            // 池复用：已加载好的页面二次打开秒出，不闪遮罩（首开/换页则为 false）
            loadProgress = if (this.url != null) this.progress else 0
            pageVisualReady = this.url != null && this.progress >= 80
            canGoBack = hasNavigableWebBack(this)
            settings.javaScriptEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setDownloadListener { dlUrl, userAgent, contentDisposition, mimeType, _ ->
                enqueueWebDownload(context, dlUrl, userAgent, contentDisposition, mimeType)
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, startUrl: String?, favicon: Bitmap?) {
                    canGoBack = hasNavigableWebBack(view)
                    if (!startUrl.isNullOrBlank() && !startUrl.equals("about:blank", ignoreCase = true)) {
                        if (abandonedUrl[0] != startUrl) {
                            abandonedUrl[0] = null
                        }
                        activeLoadingUrl[0] = startUrl
                        clearEasErrorStates()
                        markEasLoadStarted()
                    }
                    super.onPageStarted(view, startUrl, favicon)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = handleWebUrlAction(
                    context = context,
                    view = view,
                    requestUrl = request.url,
                    allowGenericExternalSchemes = false,
                )

                override fun doUpdateVisitedHistory(view: WebView, visitedUrl: String?, isReload: Boolean) {
                    canGoBack = hasNavigableWebBack(view)
                    if (!visitedUrl.isNullOrBlank()) currentPageUrl = visitedUrl
                    activeLoadingUrl[0] = null
                    super.doUpdateVisitedHistory(view, visitedUrl, isReload)
                }

                override fun onPageCommitVisible(view: WebView, commitUrl: String?) {
                    if (!commitUrl.isNullOrBlank()) currentPageUrl = commitUrl
                    activeLoadingUrl[0] = null
                    installTypingGuardIfLoginPage(view, commitUrl)
                    // 已画出首帧内容且不是在重登/换会话/登录页：立即撤遮罩，不等到 onPageFinished
                    if (!reloginInFlight[0] && !sessionReloading && !isEasLoginPage(commitUrl)) {
                        pageVisualReady = true
                    }
                    super.onPageCommitVisible(view, commitUrl)
                }

                override fun onPageFinished(view: WebView, newUrl: String?) {
                    canGoBack = hasNavigableWebBack(view)
                    currentPageUrl = newUrl
                    activeLoadingUrl[0] = null
                    abandonedUrl[0] = null
                    loadActive = false
                    loadTimedOut = false
                    if (loadProgress < 100 && view.progress >= 100) {
                        loadProgress = 100
                    }
                    if (!mainFrameFailed && newUrl != null && !newUrl.equals("about:blank", ignoreCase = true)) {
                        cacheMissRetried[0] = false
                    }
                    if (!mainFrameFailed &&
                        redirectLoopDetector.onPageFinished(newUrl, System.currentTimeMillis())
                    ) {
                        mainFrameFailed = true
                        sessionReloading = false
                        pageVisualReady = true
                    }
                    val persisted = if (!isEasLoginPage(newUrl)) {
                        WebCookiePersistence.persistForUrl(newUrl)
                    } else {
                        0
                    }
                    if (persisted == 0) {
                        CookieManager.getInstance().flush()
                    }
                    installTypingGuardIfLoginPage(view, newUrl)
                    // 仅当没有异步 beginLogin 协程在途时，才解除重载守卫（防异步期间二次 onPageFinished 并发重入）
                    if (!reloginInFlight[0]) {
                        sessionReloading = false
                        // 无凭证/无重登流程需要手动登录：立即撤遮罩，不让转圈卡住
                        pageVisualReady = true
                    }

                    // ① WebView → App：严格校验为 https://xk.huel.edu.cn/jwglxt 业务页（非登录页）后，
                    //    将页面自己拿到的会话异步写入 TokenStore（Dispatchers.IO，避免主线程加密写盘）；
                    //    采纳后 lastInjectedSessionId 同步成新值，回前台时不会再被旧会话顶掉。
                    if (isEasJwglxtPage(newUrl) && !isEasLoginPage(newUrl)) {
                        val webSessionId = extractCookieValue(
                            CookieManager.getInstance().getCookie(newUrl ?: EAS_COOKIE_URL),
                            "JSESSIONID",
                        )
                        if (!webSessionId.isNullOrBlank()) {
                            scope.launch {
                                val adopted = withContext(Dispatchers.IO) {
                                    if (shouldAdoptWebSession(
                                            url = newUrl,
                                            webSessionId = webSessionId,
                                            storedSessionId = AppGraph.tokenStore.zfSessionId,
                                        )
                                    ) {
                                        AppGraph.tokenStore.zfSessionId = webSessionId
                                        AppGraph.tokenStore.zfLastLoginAt = System.currentTimeMillis()
                                        true
                                    } else {
                                        false
                                    }
                                }
                                if (adopted) {
                                    EmbeddedWebViewPool.rememberInjectedSessionId(EAS_POOL_KEY, webSessionId)
                                }
                            }
                        }
                    }

                    // 已经离开登录页落到业务页 = 免登成功：解除「本屏只试一次」的锁，
                    // 让下次会话过期时还能再自动重登。
                    if (isEasJwglxtPage(newUrl) && !isEasLoginPage(newUrl)) {
                        autoReloginTried = false
                    }

                    // 会话失效（被踢回登录页）→ 静默重登 → 重新注入 → 重载（恢复免登）。
                    //
                    // ⚠️ 红线：**用户已经在输入框里打了字或正在拼音组词时绝不重载**。
                    //    这里在主线程同步置位 reloginInFlight 与 sessionReloading 防止重入，
                    //    并在 beginLogin 返回后二次确认仍停在登录页且无输入，才触发 loadUrl。
                    if (isEasLoginPage(newUrl) && !reloginInFlight[0] && !sessionReloading && !autoReloginTried) {
                        reloginInFlight[0] = true
                        sessionReloading = true
                        scope.launch {
                            var triggeredReload = false
                            try {
                                val vault = withContext(Dispatchers.IO) {
                                    AppGraph.refreshCredentialVault.read()
                                }
                                val typing = hasUserInput(view)
                                if (shouldAutoReload(
                                        isLoginPage = true,
                                        sessionReloading = false, // 已在上面同步置 true，这里只看其余条件
                                        autoReloginTried = autoReloginTried,
                                        hasVault = vault != null,
                                        hasUserInput = typing,
                                    ) && vault != null
                                ) {
                                    autoReloginTried = true
                                    val ok = try {
                                        AppGraph.authRepository.beginLogin(vault.first, vault.second) is
                                            com.huelpocket.app.data.auth.AuthRepository.LoginStep.Success
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                        false
                                    }
                                    if (ok) {
                                        injectSessionCookie(view)
                                        // 二次复核：重登往返期间用户可能已手动登录离开登录页，或已开始输入 → 放弃重载
                                        if (isEasLoginPage(view.url) && !hasUserInput(view)) {
                                            triggeredReload = true
                                            pageVisualReady = false
                                            lastDispatchedUrl[0] = url
                                            view.loadUrl(url)
                                        }
                                    }
                                }
                            } finally {
                                reloginInFlight[0] = false
                                if (!triggeredReload) {
                                    sessionReloading = false
                                }
                            }
                        }
                    }
                    super.onPageFinished(view, newUrl)
                }

                /**
                 * 渲染进程被系统回收（低内存 / 小米红米后台清理）。
                 *
                 * 此时 WebView 实例已彻底不可用：留在视图树里下一次触摸就崩，
                 * 复用池实例则永远白屏。返回 true 接管（不让系统杀 App），
                 * 实例出池 + 归零 reloadKey（避免在新空 WebView 上走 reload() 停在白屏）+ 换 generation 重建。
                 */
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                    reloginInFlight[0] = false
                    sessionReloading = false
                    httpErrorStatus = null
                    loadActive = false
                    loadTimedOut = false
                    EmbeddedWebViewPool.evict(EAS_POOL_KEY)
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
                        when (
                            classifyMainFrameError(
                                errorCode = error.errorCode,
                                description = error.description?.toString(),
                                failingUrl = request.url?.toString(),
                                currentActiveUrl = activeLoadingUrl[0] ?: view.url,
                                alreadyRetriedCacheMiss = cacheMissRetried[0],
                                isPageLoading = loadActive,
                                abandonedUrl = abandonedUrl[0],
                            )
                        ) {
                            WebMainFrameErrorAction.IGNORE -> Unit
                            WebMainFrameErrorAction.RECOVER_BY_RELOAD -> {
                                cacheMissRetried[0] = true
                                clearEasErrorStates()
                                view.reload()
                            }
                            WebMainFrameErrorAction.SHOW_FAILURE -> {
                                httpErrorStatus = null
                                mainFrameFailed = true
                                loadActive = false
                                sessionReloading = false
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
                        sessionReloading = false
                        pageVisualReady = true
                    }
                    super.onReceivedHttpError(view, request, errorResponse)
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    loadProgress = newProgress
                    if (newProgress >= 100) {
                        loadActive = false
                    }
                    super.onProgressChanged(view, newProgress)
                }
            }
        }
    }

    /**
     * 进入 / 回前台时的统一入口：先补 Cookie，只在「页面还没加载」或
     * 「会话换新了且当前停在登录页」时才 loadUrl。
     *
     * 已经停在已登录页面且会话没变时**绝不重载** —— 重载会丢滚动位置、
     * 丢表单输入，观感上就是「切个 Tab 回来页面自己刷了一遍」。
     *
     * 首帧去重：ON_RESUME 与 LaunchedEffect 会连续各调一次，此时 `webView.url` 仍为 null，
     * 旧实现会连发两次 loadUrl（双请求 / 白闪 / 竞态）。现在交给 [shouldDispatchEasLoad] 卡死。
     */
    fun ensureSessionThenLoad() {
        val changed = injectSessionCookie(webView)
        val current = webView.url
        if (shouldDispatchEasLoad(
                currentWebViewUrl = current,
                lastDispatchedUrl = lastDispatchedUrl[0],
                targetUrl = url,
                sessionChanged = changed,
            )
        ) {
            redirectLoopDetector.reset()
            cacheMissRetried[0] = false
            clearEasErrorStates()
            pageVisualReady = false
            lastDispatchedUrl[0] = url
            activeLoadingUrl[0] = url
            markEasLoadStarted()
            webView.loadUrl(url)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ensureSessionThenLoad() }

    LaunchedEffect(url, reloadKey, poolGeneration) {
        if (reloadKey > 0) {
            redirectLoopDetector.reset()
            cacheMissRetried[0] = false
            clearEasErrorStates()
            pageVisualReady = false
            if (webView.url == null) {
                ensureSessionThenLoad()
            } else {
                lastDispatchedUrl[0] = webView.url
                activeLoadingUrl[0] = webView.url
                markEasLoadStarted()
                webView.reload()
            }
        } else {
            ensureSessionThenLoad()
        }
    }

    // 加载超时兜底：仅在页面首帧尚未画出且进度停滞在 80% 以下持续 20 秒时触发
    LaunchedEffect(poolGeneration, loadActive, loadAttempt) {
        if (!loadActive) return@LaunchedEffect
        delay(20_000L)
        if (!pageVisualReady && loadActive && loadProgress < 80 && !mainFrameFailed) {
            loadTimedOut = true
            loadActive = false
            sessionReloading = false
            pageVisualReady = true
        }
    }

    // 主题/深浅色切换时同步 WebView 底色，避免加载间隙或半透明帧露出白底
    LaunchedEffect(webView, surfaceColorArgb) {
        webView.setBackgroundColor(surfaceColorArgb)
    }

    // 遮罩安全兜底：异常重定向 / 跳离主帧导致事件缺失时，8s 后强制撑开
    LaunchedEffect(pageVisualReady, sessionReloading) {
        if (pageVisualReady && !sessionReloading) return@LaunchedEffect
        delay(8_000L)
        pageVisualReady = true
    }

    /** 教务页智能后退：跳过 login_slogin.html 与失效中转页，避免回退后触发自动重登弹回死循环 */
    fun navigateBackInEas() {
        val steps = computeWebBackSteps(webView)
        if (steps < 0) {
            abandonedUrl[0] = webView.url
            activeLoadingUrl[0] = null
            loadActive = false
            redirectLoopDetector.reset()
            cacheMissRetried[0] = false
            clearEasErrorStates()
            pageVisualReady = true
            webView.goBackOrForward(steps)
            canGoBack = hasNavigableWebBack(webView)
        } else {
            onBack?.invoke()
        }
    }

    fun openEasInBrowser() {
        openWebUrlInExternalBrowser(
            context = context,
            currentUrl = webView.url,
            fallbackUrl = url,
        )
    }

    // 返回优先级：网页历史 → 关闭二级页回所属 tab；绝不直接跳回总览
    BackHandler(enabled = true) { navigateBackInEas() }

    // 卸载前落盘 Cookie，失败态直接淘汰坏实例避免下次复用错误页，正常态通过 detach 归还池
    DisposableEffect(url, webView) {
        onDispose {
            if (mainFrameFailed || loadTimedOut || httpErrorStatus != null) {
                CookieManager.getInstance().flush()
                EmbeddedWebViewPool.evictIfMatches(EAS_POOL_KEY, webView)
            } else {
                if (WebCookiePersistence.persistForUrl(webView.url) == 0) {
                    CookieManager.getInstance().flush()
                }
                EmbeddedWebViewPool.detach(
                    key = EAS_POOL_KEY,
                    appContext = context.applicationContext,
                    expectedView = webView,
                )
            }
        }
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
                visible = !autofillDismissed && !sessionReloading && !mainFrameFailed && !loadTimedOut,
                site = autofillSite,
                account = autofillCreds?.first,
                onFillClick = {
                    val site = autofillSite ?: return@WebAutofillBanner
                    val creds = autofillCreds ?: return@WebAutofillBanner
                    val js = buildAutofillJs(site, creds.first, creds.second)
                    webView.evaluateJavascript(js) { raw ->
                        runCatching {
                            android.widget.Toast.makeText(
                                context,
                                autofillFeedbackMessage(site, raw),
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
                onDismiss = { autofillDismissed = true },
            )

            Box(Modifier.weight(1f)) {
                // key(webView)：渲染进程回收后换成新实例，AndroidView 必须跟着重建
                key(webView) {
                    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
                }

                // 不透明主题色加载遮罩：首帧/重载/自动重登期间盖住旧帧与白底（入场无动画，退场 180ms 淡出）
                EasLoadingOverlay(
                    visible = (!pageVisualReady || sessionReloading) && !mainFrameFailed && !loadTimedOut,
                    surfaceColor = surfaceColor,
                    message = if (sessionReloading) "正在同步登录状态…" else "正在加载教务页面…",
                )

                // 页内切换加载进度条
                if (loadProgress in 1..99) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (mainFrameFailed || loadTimedOut) {
                    val (resolvedTitle, resolvedHint) = resolveWebFailureCopy(
                        httpErrorStatus = httpErrorStatus,
                        defaultTitle = "页面加载失败",
                        defaultHint = "请检查校园网或网络状态后重试，也可在系统浏览器中打开。",
                    )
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
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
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
                                        GlassButton(onClick = { navigateBackInEas() }) {
                                            Text("返回上一页")
                                        }
                                    }
                                    GlassButton(
                                        onClick = {
                                            cacheMissRetried[0] = false
                                            clearEasErrorStates()
                                            reloadKey++
                                        },
                                        style = GlassButtonStyle.Prominent,
                                    ) { Text("重试") }
                                    GlassButton(onClick = { openEasInBrowser() }) {
                                        Text("用浏览器打开")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 底部单手悬浮操作条（键盘弹起自动收起，最大化教务表格可视面积）
            WebBottomControlBar(
                title = title,
                subtitle = subtitle,
                canGoBack = canGoBack,
                onNavigateBack = { navigateBackInEas() },
                onRefresh = {
                    cacheMissRetried[0] = false
                    clearEasErrorStates()
                    reloadKey++
                },
                onOpenInBrowser = { openEasInBrowser() },
                onClose = onBack,
            )
        }
    }
}

/**
 * 教务 WebView 不透明加载遮罩。
 *
 * 单独抽成非 [androidx.compose.foundation.layout.ColumnScope] 上下文，
 * 以免误调 `ColumnScope.AnimatedVisibility` 重载。
 */
@Composable
private fun EasLoadingOverlay(
    visible: Boolean,
    surfaceColor: androidx.compose.ui.graphics.Color,
    message: String,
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
                Spacer(Modifier.height(10.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private const val EAS_TRUSTED_HOST = "xk.huel.edu.cn"

/**
 * 严格解析教务 HTTPS URL（优先 Android `Uri.parse`，JVM 单测安全回退 `java.net.URI`）。
 * 强制校验 `scheme == https`、无 `userInfo`/`@`/`\` 混淆且 `host` 精确等于 [EAS_TRUSTED_HOST]。
 */
private fun parseStrictEasHttpsPath(rawUrl: String?): String? {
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
        if (!androidUri.host.equals(EAS_TRUSTED_HOST, ignoreCase = true)) return null
        return androidUri.path.orEmpty()
    }
    val jvmUri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
    if (!jvmUri.scheme.equals("https", ignoreCase = true)) return null
    if (!jvmUri.userInfo.isNullOrEmpty()) return null
    val rawAuthority = jvmUri.rawAuthority.orEmpty()
    if (rawAuthority.contains('\\') || rawAuthority.contains('@')) return null
    if (!jvmUri.host.equals(EAS_TRUSTED_HOST, ignoreCase = true)) return null
    return jvmUri.path.orEmpty()
}

/** 教务登录页（会话失效时会被踢到这里） */
internal fun isEasLoginPage(url: String?): Boolean {
    val path = parseStrictEasHttpsPath(url) ?: return false
    return path.contains("login_slogin.html", ignoreCase = true)
}

/**
 * 是否应该发起一次教务 `loadUrl(targetUrl)`（纯函数，便于单测锁定口径）。
 *
 * 背景：进入页面时 `LifecycleEventEffect(ON_RESUME)` 与 `LaunchedEffect` 会各调一次
 * `ensureSessionThenLoad()`。首帧 `webView.url` 仍是 null，旧实现在两处都直接
 * `loadUrl`，导致**双请求 + 白闪 + onPageFinished 竞态**。
 *
 * 判定：
 * - `currentWebViewUrl == null && lastDispatchedUrl != targetUrl` → true（首次加载，去重后只发一次）；
 * - `sessionChanged && isEasLoginPage(currentWebViewUrl)` → true（新会话覆盖登录页，需要刷新）；
 * - 其余（页面已加载、或已发过同一目标 URL）→ false，杜绝重复 loadUrl。
 */
internal fun shouldDispatchEasLoad(
    currentWebViewUrl: String?,
    lastDispatchedUrl: String?,
    targetUrl: String,
    sessionChanged: Boolean,
): Boolean {
    if (currentWebViewUrl == null) return lastDispatchedUrl != targetUrl
    return sessionChanged && isEasLoginPage(currentWebViewUrl)
}

/** 是否落在教务（https://xk.huel.edu.cn/jwglxt）页面 —— 业务页与登录页都算 */
internal fun isEasJwglxtPage(url: String?): Boolean {
    val path = parseStrictEasHttpsPath(url) ?: return false
    return path.startsWith("/jwglxt", ignoreCase = true)
}

/**
 * 从 `k=v; k2=v2` 形式的 Cookie 头里取某个键的值（纯函数，便于单测锁定口径）。
 *
 * 键名按**整段**匹配（`XJSESSIONID` 不会被当成 `JSESSIONID`）；
 * 取不到 / 空值 / 头为 null 一律返回 null。
 */
internal fun extractCookieValue(cookieHeader: String?, name: String): String? {
    if (cookieHeader.isNullOrBlank() || name.isBlank()) return null
    return cookieHeader.split(';')
        .asSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("$name=") }
        ?.substringAfter('=')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
}

/**
 * WebView 自己拿到的会话是否应该被采纳回 TokenStore（纯函数，便于单测）。
 *
 * 三条同时满足才采纳：
 * ① 当前页面是教务业务页（`xk.huel.edu.cn/jwglxt`）且不是登录页 —— 登录页上的
 *    JSESSIONID 是「未登录会话」，采纳它会让数据表拿着空会话去请求；
 * ② 页面会话非空；
 * ③ 与已存的会话不同 —— 相同就没必要重复写盘 + 刷新登录时间。
 */
internal fun shouldAdoptWebSession(
    url: String?,
    webSessionId: String?,
    storedSessionId: String?,
): Boolean {
    if (!isEasJwglxtPage(url) || isEasLoginPage(url)) return false
    val web = webSessionId?.trim().orEmpty()
    if (web.isEmpty()) return false
    return web != storedSessionId?.trim()
}

/**
 * 自动重登是否应该重载页面（纯函数，便于单测锁定口径）。
 *
 * 只有「在登录页 + 有可续登凭证 + 用户还没开始输入 + 本屏没试过 + 不在重载中」
 * 才允许重载。任何一条不满足都不动页面 —— 尤其 hasUserInput=true 时必须放弃，
 * 否则会把用户正在输入的内容冲掉（红米 + 百度输入法实测的 bug）。
 */
internal fun shouldAutoReload(
    isLoginPage: Boolean,
    sessionReloading: Boolean,
    autoReloginTried: Boolean,
    hasVault: Boolean,
    hasUserInput: Boolean,
): Boolean = isLoginPage && !sessionReloading && !autoReloginTried && hasVault && !hasUserInput

/**
 * 解析 evaluateJavascript 的输入探测结果：'1' = 有输入。
 * null（WebView 未就绪/已销毁）保守按「有输入」处理。
 */
internal fun parseTypingResult(raw: String?): Boolean {
    if (raw == null) return true
    return raw.trim().removeSurrounding("\"") == "1"
}
