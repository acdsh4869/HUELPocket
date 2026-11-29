package com.huelpocket.app.ui.web

import android.annotation.SuppressLint
import android.webkit.CookieManager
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
 * 教务官方页免登容器（二期）。
 *
 * 打开前把 OkHttp 会话的 JSESSIONID 注入 CookieManager（域 xk.huel.edu.cn），
 * WebView 免登直达功能页；页面跳回登录页 = 会话失效 → 静默重登 → 重新注入 → 重载。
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

    fun injectSessionCookie() {
        val sessionId = AppGraph.tokenStore.zfSessionId.orEmpty()
        if (sessionId.isBlank()) return
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setCookie("https://xk.huel.edu.cn/", "JSESSIONID=$sessionId; Path=/jwglxt")
            setCookie("https://xk.huel.edu.cn/jwglxt", "JSESSIONID=$sessionId; Path=/jwglxt")
            flush()
        }
    }

    /** 页面里是否已有用户输入（有就不能重载，否则输入会被冲掉）。 */
    suspend fun hasUserInput(view: WebView): Boolean {
        val raw = runCatching {
            suspendCancellableCoroutine { cont ->
                view.evaluateJavascript(USER_TYPING_JS) { r -> cont.resume(r) }
            }
        }.getOrNull()
        return parseTypingResult(raw)
    }

    val webView = remember(url) {
        WebView(context).apply {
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
                    // 会话失效（被踢回登录页）→ 静默重登 → 重新注入 → 重载（恢复免登）。
                    //
                    // ⚠️ 红线：**用户已经在输入框里打了字时绝不重载**。重载会清空输入框、
                    //    丢焦点、收起键盘，表现为「刚输入的字符突然消失、键盘弹回」
                    //    （红米 + 百度输入法实测）。原实现无条件 loadUrl，而 beginLogin
                    //    网络往返 1–3 秒 —— 正好落在用户开始打字之后，输入必被冲掉；
                    //    旧守卫 sessionReloading 在 loadUrl 后立即复位，形同虚设。
                    //    现在：进页先查一次，重登完再查一次（挡住网络往返期间开始的输入），
                    //    任一次有输入就只重登、不重载。
                    if (newUrl?.contains("login_slogin.html") == true && !sessionReloading && !autoReloginTried) {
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
                                    injectSessionCookie()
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

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { injectSessionCookie() }

    androidx.compose.runtime.LaunchedEffect(url, reloadKey) {
        if (reloadKey > 0) {
            mainFrameFailed = false
            webView.reload()
        } else {
            injectSessionCookie()
            webView.loadUrl(url)
        }
    }

    // 返回优先级：网页历史 → 关闭二级页回所属 tab；绝不直接跳回总览
    BackHandler(enabled = true) {
        if (webView.canGoBack()) webView.goBack() else onBack?.invoke()
    }

    DisposableEffect(url) {
        onDispose { CookieManager.getInstance().flush() }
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
                AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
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
