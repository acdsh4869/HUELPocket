package com.huelpocket.app.ui.web

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.nav.LocalDockClearance
import com.huelpocket.glassui.GlassButton
import com.huelpocket.glassui.GlassButtonStyle
import com.huelpocket.glassui.GlassIconButton
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 判断用户是否已经在登录页输入了内容：'1' = 有输入（不能重载），'0' = 没输入（可以重登并重载）。
 *
 * 判据只看「**可见**输入框里有没有**非空内容**」，**不看焦点**：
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
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EasWebViewScreen(
    title: String,
    url: String,
    subtitle: String = "数据来自教务系统官方页面",
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var canGoBack by remember { mutableStateOf(false) }
    var mainFrameFailed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var sessionReloading by remember { mutableStateOf(false) }
    // 自动重登每屏只做一次：注入失败（密码已改/会话服务异常）时避免无限重载
    var autoReloginTried by remember(url) { mutableStateOf(false) }
    // 渲染进程被系统回收后递增：强制换一个池实例（旧实例已不可用，触碰即崩）
    var poolGeneration by remember { mutableIntStateOf(0) }

    /** 页面里是否已有用户输入（有就不能重载，否则输入会被冲掉）。 */
    suspend fun hasUserInput(view: WebView): Boolean {
        val raw = runCatching {
            suspendCancellableCoroutine { cont ->
                view.evaluateJavascript(USER_TYPING_JS) { r -> cont.resume(r) }
            }
        }.getOrNull()
        return parseTypingResult(raw)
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
            setCookie(EAS_COOKIE_ROOT, "JSESSIONID=$sessionId; Path=/jwglxt")
            setCookie(EAS_COOKIE_URL, "JSESSIONID=$sessionId; Path=/jwglxt")
            flush()
        }
        EmbeddedWebViewPool.rememberInjectedSessionId(EAS_POOL_KEY, sessionId)
        return lastInjected != null && lastInjected != sessionId
    }

    val webView = remember(url, poolGeneration) {
        EmbeddedWebViewPool.obtain(context, EAS_POOL_KEY).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

                override fun onPageFinished(view: WebView, newUrl: String?) {
                    canGoBack = view.canGoBack()
                    CookieManager.getInstance().flush()
                    // 本次加载已完成：解除重载守卫
                    sessionReloading = false

                    // ① WebView → App：用户直接在官方页登录成功后，把页面自己拿到的会话
                    //    采纳回 TokenStore。不采纳的话数据表还在用旧会话（网页能看、卡片空）；
                    //    采纳后 lastInjectedSessionId 同步成新值，回前台时不会再被旧会话顶掉。
                    val webSessionId = extractCookieValue(
                        CookieManager.getInstance().getCookie(newUrl ?: EAS_COOKIE_URL),
                        "JSESSIONID",
                    )
                    if (shouldAdoptWebSession(
                            url = newUrl,
                            webSessionId = webSessionId,
                            storedSessionId = AppGraph.tokenStore.zfSessionId,
                        ) && webSessionId != null
                    ) {
                        AppGraph.tokenStore.zfSessionId = webSessionId
                        AppGraph.tokenStore.zfLastLoginAt = System.currentTimeMillis()
                        EmbeddedWebViewPool.rememberInjectedSessionId(EAS_POOL_KEY, webSessionId)
                        CookieManager.getInstance().flush()
                    }

                    // 已经离开登录页落到业务页 = 免登成功：解除「本屏只试一次」的锁，
                    // 让下次会话过期时还能再自动重登。
                    if (isEasJwglxtPage(newUrl) && !isEasLoginPage(newUrl)) {
                        autoReloginTried = false
                    }

                    // 会话失效（被踢回登录页）→ 静默重登 → 重新注入 → 重载（恢复免登）。
                    //
                    // ⚠️ 红线：**用户已经在输入框里打了字时绝不重载**。重载会清空输入框、
                    //    丢焦点、收起键盘，表现为「刚输入的字符突然消失、键盘弹回」
                    //    （红米 + 百度输入法实测）。原实现无条件 loadUrl，而 beginLogin
                    //    网络往返 1–3 秒 —— 正好落在用户开始打字之后，输入必被冲掉；
                    //    旧守卫 sessionReloading 在 loadUrl 后立即复位，形同虚设。
                    //    现在：进页先查一次，重登完再查一次（挡住网络往返期间开始的输入），
                    //    任一次有输入就只重登、不重载。
                    if (isEasLoginPage(newUrl) && !sessionReloading && !autoReloginTried) {
                        sessionReloading = true
                        scope.launch {
                            val vault = AppGraph.refreshCredentialVault.read()
                            val typing = hasUserInput(view)
                            if (shouldAutoReload(
                                    isLoginPage = true,
                                    sessionReloading = false, // 已在上面置 true，这里只看其余条件
                                    autoReloginTried = autoReloginTried,
                                    hasVault = vault != null,
                                    hasUserInput = typing,
                                ) && vault != null
                            ) {
                                autoReloginTried = true
                                val ok = runCatching {
                                    AppGraph.authRepository.beginLogin(vault.first, vault.second)
                                }.map { it is com.huelpocket.app.data.auth.AuthRepository.LoginStep.Success }
                                    .getOrDefault(false)
                                if (ok) {
                                    injectSessionCookie(view)
                                    // 二次复核：重登期间用户可能已开始打字 → 放弃重载
                                    if (!hasUserInput(view)) {
                                        view.loadUrl(url)
                                        return@launch // 重载中，守卫交给下一次 onPageFinished
                                    }
                                }
                            }
                            sessionReloading = false
                        }
                    }
                    super.onPageFinished(view, newUrl)
                }

                /**
                 * 渲染进程被系统回收（低内存 / 小米红米后台清理）。
                 *
                 * 此时 WebView 实例已彻底不可用：留在视图树里下一次触摸就崩，
                 * 复用池实例则永远白屏。返回 true 接管（不让系统杀 App），
                 * 实例出池 + 换 generation 重建，随后自动重新加载 [url]。
                 */
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                    EmbeddedWebViewPool.evict(EAS_POOL_KEY)
                    poolGeneration++
                    return true
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) mainFrameFailed = true
                    super.onReceivedError(view, request, error)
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
     */
    fun ensureSessionThenLoad() {
        val changed = injectSessionCookie(webView)
        val current = webView.url
        if (current == null || (changed && isEasLoginPage(current))) {
            webView.loadUrl(url)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ensureSessionThenLoad() }

    androidx.compose.runtime.LaunchedEffect(url, reloadKey, poolGeneration) {
        if (reloadKey > 0) {
            mainFrameFailed = false
            webView.reload()
        } else {
            ensureSessionThenLoad()
        }
    }

    // 返回优先级：网页历史 → 关闭二级页回所属 tab；绝不直接跳回总览
    BackHandler(enabled = true) {
        if (webView.canGoBack()) webView.goBack() else onBack?.invoke()
    }

    // 只解除视图树挂载；不 destroy、不清数据（实例留在池里，切回来还是原页面）。
    // 卸载前把 Cookie 落盘，否则进程随后被杀时新会话会丢。
    DisposableEffect(url) {
        onDispose {
            CookieManager.getInstance().flush()
            (webView.parent as? ViewGroup)?.removeView(webView)
        }
    }

    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    onBack?.let { back ->
                        GlassIconButton(onClick = back) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(2.dp))
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Box(Modifier.weight(1f)) {
                // key(webView)：渲染进程回收后换成新实例，AndroidView 必须跟着重建
                key(webView) {
                    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
                }
                if (mainFrameFailed) {
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(20.dp).fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("页面加载失败", style = MaterialTheme.typography.titleMedium)
                                GlassButton(
                                    onClick = { reloadKey++ },
                                    style = GlassButtonStyle.Prominent,
                                ) { Text("重试") }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(LocalDockClearance.current))
        }
    }
}

/** 教务登录页（会话失效时会被踢到这里） */
internal fun isEasLoginPage(url: String?): Boolean =
    url?.contains("login_slogin.html") == true

/** 是否落在教务（xk.huel.edu.cn/jwglxt）页面 —— 业务页与登录页都算 */
internal fun isEasJwglxtPage(url: String?): Boolean {
    if (url == null) return false
    return url.contains("xk.huel.edu.cn") && url.contains("/jwglxt")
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
