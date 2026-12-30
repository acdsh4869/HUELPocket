package com.huelpocket.app.ui.web

import android.content.Context
import android.content.MutableContextWrapper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Tab 级 WebView 复用池。
 *
 * 登录态跟随 Activity 生命周期保留：切 Tab 只把 WebView 从视图树取下，
 * 不 destroy，也不清 Cookie / localStorage / sessionStorage。
 *
 * 白屏排查（2026-10-29）后的设置清单：SPA（Vue2 + Vant）依赖
 * JS + domStorage + database 全开；官方站按 UA 分发页面，必须去掉 WebView
 * 特征 "; wv" 伪装手机 Chrome；debug 包开远程调试（PC chrome://inspect 看报错）。
 *
 * 渲染进程回收（小米/红米后台必杀）：[WebViewClient.onRenderProcessGone] 之后
 * 该实例已不可用，必须 [evict] 出池并从视图树摘除，否则下一次触碰就崩或永久白屏。
 */
internal object EmbeddedWebViewPool {

    /** 池内最多保留的 WebView 数（超过就淘汰最久未用的空闲实例） */
    internal const val MAX_POOLED_WEBVIEWS = 2

    /**
     * LRU 池：`accessOrder = true`，`obtain` 命中会把 key 移到队尾，
     * 淘汰时从队头（最久未访问）开始。
     */
    private val webViews = LinkedHashMap<String, WebView>(4, 0.75f, true)

    /**
     * 当前正被页面展示的池 key。
     *
     * 这些实例**绝不能**被淘汰：摘掉一个正在显示的 WebView 等于直接白屏/丢 DOM。
     */
    private val attachedKeys = mutableSetOf<String>()

    /**
     * 每个池 key 上次注入过的 JSESSIONID。
     *
     * 用于挡住「旧会话覆盖新会话」：WebView 自己登录成功后拿到的会话比
     * TokenStore 里的更新，回前台时若无条件重注入就会把新会话顶掉（表现为
     * 切 Tab 回来又变未登录）。只有值真的变了才需要再写 Cookie。
     */
    private val injectedSessions = mutableMapOf<String, String?>()

    /** 每个池 key 最近一次显式加载的初始 URL（供固定 poolKey 在目标 URL 切换时触发新加载） */
    private val initialUrls = mutableMapOf<String, String>()

    /** 取某个池 key 上次注入的会话（null = 从没注入过） */
    fun lastInjectedSessionId(key: String): String? = injectedSessions[key]

    /**
     * 纯函数：从 LRU 顺序的 key 列表中挑出应当淘汰的空闲 key。
     *
     * 规则：
     *  · `attached` 里的 key（正在展示）**永不**返回；
     *  · 按 [lruKeys] 顺序（最旧在前）返回空闲 key，直到只剩 [maxRetainedIdle] 个空闲；
     *  · `maxRetainedIdle = 0` 时返回全部空闲 key（后台/低内存时的 `trimIdle()`）。
     *
     * 例：lruKeys=[a,b,c]、attached={c}、maxRetainedIdle=0 → [a,b]。
     */
    internal fun selectIdleEvictionKeys(
        lruKeys: List<String>,
        attached: Set<String>,
        maxRetainedIdle: Int,
    ): List<String> {
        val idle = lruKeys.filter { it !in attached }
        val keep = maxRetainedIdle.coerceAtLeast(0)
        if (idle.size <= keep) return emptyList()
        return idle.take(idle.size - keep)
    }

    /** 记下某个池 key 最近一次注入/采纳的会话，供下一次注入比对 */
    fun rememberInjectedSessionId(key: String, sessionId: String?) {
        injectedSessions[key] = sessionId
    }

    /** 取某个池 key 最近一次加载的初始 URL */
    fun lastInitialUrl(key: String): String? = initialUrls[key]

    /** 记下某个池 key 最近一次加载的初始 URL */
    fun rememberInitialUrl(key: String, url: String) {
        initialUrls[key] = url
    }

    /** 仅保留 onRenderProcessGone 的轻量安全 WebViewClient（用于池默认与 detach 解绑） */
    fun safeDetachedClient(key: String): WebViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean = false

        /**
         * 渲染进程被系统回收（低内存 / 小米红米后台清理）：本实例已不可用。
         * 返回 true = 已接管，不再让系统杀 App；实例立即出池，下次 obtain 新建。
         */
        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail?,
        ): Boolean {
            evict(key)
            return true
        }
    }

    /**
     * 宿主页面卸载（onDispose）时调用：
     * 1. 从视图树摘下；
     * 2. 把 MutableContextWrapper.baseContext 复位为 applicationContext，避免单例池泄漏 Activity；
     * 3. 切回仅保留 onRenderProcessGone 的轻量 WebViewClient，解绑持有页面引用的回调闭包。
     *
     * [expectedView] 非空且池内已被新一代实例替换时，仅清理旧实例，绝不误伤新实例。
     */
    fun detach(key: String, appContext: Context, expectedView: WebView? = null) {
        val safeAppContext = appContext.applicationContext
        val pooled = webViews[key]
        if (expectedView != null && pooled !== expectedView) {
            (expectedView.parent as? ViewGroup)?.removeView(expectedView)
            (expectedView.context as? MutableContextWrapper)?.baseContext = safeAppContext
            return
        }
        val view = pooled ?: return
        attachedKeys.remove(key)
        (view.parent as? ViewGroup)?.removeView(view)
        (view.context as? MutableContextWrapper)?.baseContext = safeAppContext
        // 暂停：后台 Tab 的 JS 定时器（setInterval 轮询）与 GPU 合成层随之停下，
        // DOM / 历史 / Cookie 全部保留，切回来 onResume 立即恢复。
        runCatching { view.onPause() }
        runCatching {
            view.webViewClient = safeDetachedClient(key)
            view.webChromeClient = WebChromeClient()
            view.setDownloadListener(null)
        }
    }

    /**
     * 把一个池实例彻底作废：摘出视图树 + 销毁 + 清掉注入记录。
     *
     * 只在「实例已经不可用」时调用（渲染进程被回收）；正常切 Tab 走 [obtain] 复用，不销毁。
     */
    fun evict(key: String) {
        attachedKeys.remove(key)
        val view = webViews.remove(key) ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        // 渲染进程已死时 destroy 内部仍可能抛（实例状态不一致），失败也不该把调用方带崩
        runCatching { view.destroy() }
        injectedSessions.remove(key)
        initialUrls.remove(key)
    }

    /**
     * 仅当池内当前实例仍是 [expectedView] 时才淘汰，防止旧页面 dispose 误伤新一代实例。
     * 用于断网 / HTTP 5xx / 超时 / 白屏等失败态退出：不把坏页面留在复用池里。
     */
    fun evictIfMatches(key: String, expectedView: WebView) {
        val pooled = webViews[key]
        if (pooled === expectedView) {
            evict(key)
        } else {
            (expectedView.parent as? ViewGroup)?.removeView(expectedView)
        }
    }

    /**
     * 只回收**空闲**（不在任何页面展示）的 WebView，给系统内存让路。
     *
     * 安全边界：
     *  · 正在展示的实例永不回收（见 [attachedKeys]）；
     *  · 回收前先 `CookieManager.flush()`，把登录 Cookie 落盘（否则下次启动会掉登录）；
     *  · 不在主线程时先抛回主线程（WebView 只能在创建它的 looper 上销毁）。
     */
    fun trimIdle() {
        val looper = android.os.Looper.myLooper()
        if (looper != android.os.Looper.getMainLooper()) {
            mainHandler.post { trimIdle() }
            return
        }
        val idle = selectIdleEvictionKeys(
            lruKeys = webViews.keys.toList(),
            attached = attachedKeys,
            maxRetainedIdle = 0,
        )
        if (idle.isEmpty()) return
        // 先把 Cookie 写盘：销毁 WebView 之后就没机会再刷了
        runCatching { CookieManager.getInstance().flush() }
        idle.forEach { key ->
            runCatching { evict(key) }
        }
    }

    /** 仅 [trimIdle] 用：延迟创建，避免在 JVM 单测里触碰 android.os 存根 */
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * 取（或新建）一个池实例。
     *
     * [backgroundColorArgb] 非空时，无论新建还是复用命中都会立刻 [WebView.setBackgroundColor]：
     * WebView 默认背景是白色，深色/暖色主题下首帧会先闪一下白底再出页面；
     * 与宿主 `MaterialTheme.colorScheme.surface` 对齐后，白屏/半透明帧不再突兀。
     */
    fun obtain(activityContext: Context, key: String, backgroundColorArgb: Int? = null): WebView {
        // 命中 / 新建都算「正在展示」：只有 detach 才解除
        attachedKeys.add(key)
        webViews[key]?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
            (existing.context as? MutableContextWrapper)?.baseContext = activityContext
            if (backgroundColorArgb != null) {
                existing.setBackgroundColor(backgroundColorArgb)
            }
            // 与 detach 里的 onPause 成对：恢复 JS 定时器与合成层
            runCatching { existing.onResume() }
            return existing
        }

        val contextWrapper = MutableContextWrapper(activityContext)
        return WebView(contextWrapper).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            if (backgroundColorArgb != null) {
                setBackgroundColor(backgroundColorArgb)
            }
            settings.javaScriptEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // 教务系统表格宽，双指缩放要能用（内置缩放条不显示，避免挡住页面）
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            // 官方站按 UA 分发：去掉 WebView 特征 "; wv"，等价手机 Chrome
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
            isVerticalScrollBarEnabled = true

            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webViewClient = safeDetachedClient(key)
            webChromeClient = WebChromeClient()

            // debug 包开 WebView 远程调试：PC chrome://inspect 可连，看 Console/Network
            if (com.huelpocket.app.BuildConfig.DEBUG) {
                WebView.setWebContentsDebuggingEnabled(true)
            }
            webViews[key] = this
            // 新建后立即把池压到上限：只淘汰「空闲」的旧实例，当前这个刚 attach，动不到
            if (webViews.size > MAX_POOLED_WEBVIEWS) {
                val lru = webViews.keys.toList()
                val idleCount = lru.count { it !in attachedKeys }
                val overflow = webViews.size - MAX_POOLED_WEBVIEWS
                val keepIdle = (idleCount - overflow).coerceAtLeast(0)
                selectIdleEvictionKeys(lru, attachedKeys, keepIdle).forEach { k ->
                    runCatching { evict(k) }
                }
            }
        }
    }
}
