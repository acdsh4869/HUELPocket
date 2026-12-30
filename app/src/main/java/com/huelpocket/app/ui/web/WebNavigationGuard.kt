package com.huelpocket.app.ui.web

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.life.safeToast
import com.huelpocket.glassui.GlassIconButton

/**
 * 连续高频重定向死循环检测器（纯逻辑，可单测）。
 *
 * 历史缺陷：旧版用终身累计的 `finishCounts[url] >= 3` 判断死循环，
 * 导致用户在正常浏览（如「阅览室列表 → 选座页 → 返回列表 → 另一个房间 → 返回列表」）
 * 只要回到同一列表页第 3 次就会 100% 误判成死循环并弹「页面加载失败」。
 *
 * 正确口径：只有在短时间窗口（默认 6 秒）内、中间未跳转到其他 URL、
 * **连续**命中同一 URL 达到阈值（默认 4 次）才判定为真正的重定向死循环。
 */
internal class RedirectLoopDetector(
    private val windowMs: Long = 6_000L,
    private val threshold: Int = 4,
) {
    private var lastUrl: String? = null
    private var consecutiveCount: Int = 0
    private var windowStartMs: Long = 0L

    /** 记录一次 `onPageFinished`，返回 `true` 表示命中真正的连续重定向死循环。 */
    fun onPageFinished(url: String?, nowMs: Long): Boolean {
        val clean = url?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (clean == lastUrl && (nowMs - windowStartMs) in 0L..windowMs) {
            consecutiveCount++
            return consecutiveCount >= threshold
        }
        lastUrl = clean
        consecutiveCount = 1
        windowStartMs = nowMs
        return false
    }

    /** 主动返回、手动刷新或外部重启时清零状态。 */
    fun reset() {
        lastUrl = null
        consecutiveCount = 0
        windowStartMs = 0L
    }
}

/** 主帧 `onReceivedError` 的分类决策（纯逻辑，可单测）。 */
internal enum class WebMainFrameErrorAction {
    /** 忽略（被用户返回/新导航中断、或来自已被替代的旧请求） */
    IGNORE,
    /** 自动刷新恢复一次（典型场景：POST 表单页按返回触发 `ERR_CACHE_MISS`） */
    RECOVER_BY_RELOAD,
    /** 真实网络/主机/超时错误，展示友好失败卡 */
    SHOW_FAILURE,
}

/**
 * 区分真实页面加载失败与返回/重定向过程中的瞬态噪声错误。
 *
 * - 快速按返回或前端 JS 抢跳会中止前一个主帧请求，Chromium 会上报 `ERR_ABORTED` 或
 *   针对刚离开页（[abandonedUrl]）的延迟错误，这类绝不能把已经正常恢复的上一页盖成「页面加载失败」；
 * - 正在加载中（[isPageLoading] = true）若经历 HTTP 302 跳转 `A → B` 后在 `B` 发生真实网络失败，
 *   `failingUrl (B)` 会不同于初始 `currentActiveUrl (A)`，此时仍应正常展示失败卡而非裸错误页；
 * - 仅在页面已稳定落地（[isPageLoading] = false）且错误来自其他旧 URL 时，才按过期噪声忽略；
 * - 从表单提交后的结果页按返回，Chromium 常报 `ERR_CACHE_MISS`，首次自动 `reload()` 即可恢复。
 */
internal fun classifyMainFrameError(
    errorCode: Int,
    description: String?,
    failingUrl: String?,
    currentActiveUrl: String?,
    alreadyRetriedCacheMiss: Boolean,
    isPageLoading: Boolean = false,
    abandonedUrl: String? = null,
): WebMainFrameErrorAction {
    val desc = description.orEmpty()
    // 1. 返回中断 / 被前端或客户端取消：属于正常导航打断，绝非加载失败
    if (desc.contains("ERR_ABORTED", ignoreCase = true) ||
        desc.contains("ERR_BLOCKED_BY_CLIENT", ignoreCase = true)
    ) {
        return WebMainFrameErrorAction.IGNORE
    }
    // 2. 刚通过返回离开的页面延迟报错：绝不能盖掉已回退到的上一页
    if (!abandonedUrl.isNullOrBlank() &&
        !failingUrl.isNullOrBlank() &&
        failingUrl == abandonedUrl &&
        failingUrl != currentActiveUrl
    ) {
        return WebMainFrameErrorAction.IGNORE
    }
    // 3. 页面已稳定落地（非加载中）时收到的其他旧 URL 延迟报错：按过期噪声忽略
    if (!isPageLoading &&
        !failingUrl.isNullOrBlank() &&
        !currentActiveUrl.isNullOrBlank() &&
        failingUrl != currentActiveUrl &&
        !currentActiveUrl.equals("about:blank", ignoreCase = true)
    ) {
        return WebMainFrameErrorAction.IGNORE
    }
    // 4. 表单回退常见 `ERR_CACHE_MISS`：首次自动刷新恢复，避免直接抛失败卡
    if (desc.contains("ERR_CACHE_MISS", ignoreCase = true)) {
        return if (alreadyRetriedCacheMiss) {
            WebMainFrameErrorAction.SHOW_FAILURE
        } else {
            WebMainFrameErrorAction.RECOVER_BY_RELOAD
        }
    }
    // 5. `ERROR_UNKNOWN (-1)` 且描述为空通常也是过渡取消，但有明确错误码/描述时按真实失败处理
    if (errorCode == WebViewClient.ERROR_UNKNOWN && desc.isBlank()) {
        return WebMainFrameErrorAction.IGNORE
    }
    return WebMainFrameErrorAction.SHOW_FAILURE
}

/**
 * 判断主帧 `onReceivedHttpError`（如 500/502/503/504）是否应当展示服务端故障卡（纯逻辑，可单测）。
 *
 * 与 [classifyMainFrameError] 保持同一套防过期噪声口径：
 * 若用户已经返回离开 [abandonedUrl]，或页面已稳定停在另一 URL，迟到的旧 5xx 绝不能覆盖当前正常页。
 */
internal fun shouldTreatHttpErrorAsFailure(
    statusCode: Int,
    failingUrl: String?,
    currentActiveUrl: String?,
    isPageLoading: Boolean,
    abandonedUrl: String? = null,
): Boolean {
    if (!isServerErrorHttpStatus(statusCode)) return false
    if (!abandonedUrl.isNullOrBlank() &&
        !failingUrl.isNullOrBlank() &&
        failingUrl == abandonedUrl &&
        failingUrl != currentActiveUrl
    ) {
        return false
    }
    if (!isPageLoading &&
        !failingUrl.isNullOrBlank() &&
        !currentActiveUrl.isNullOrBlank() &&
        failingUrl != currentActiveUrl &&
        !currentActiveUrl.equals("about:blank", ignoreCase = true)
    ) {
        return false
    }
    return true
}

private val PAYMENT_TRANSIT_HOSTS = setOf(
    "wx.tenpay.com",
    "pay.weixin.qq.com",
    "mclient.alipay.com",
    "qr.alipay.com",
    "openapi.alipay.com",
    "openapi.alipaydev.com",
    "gateway.95516.com",
)

private val CAMPUS_PAY_HOST = "cwcsf.huel.edu.cn"

private fun extractNormalizedHost(url: String): String {
    val lower = url.trim().lowercase()
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return ""
    return lower.substringAfter("://")
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringBefore(':')
}

/**
 * 判断 URL 是否为认证/支付/OAuth 中转壳页（纯逻辑，可单测）。
 *
 * 这些页面本身通常只有空白 HTML + 一次性跳转脚本，或包含一次性已消费的 CAS `ticket=ST-...`：
 * 1. 白屏探测（含微信/支付宝切回前台的 `ON_RESUME`）绝不能对它们误报「页面加载失败」；
 * 2. 点击「返回」时应自动跨过这些失效中转页，避免回退后触发过期 ticket 报错、空壳白屏或被强行弹回。
 */
internal fun isTransientTransitUrl(url: String?): Boolean {
    val clean = url?.trim()?.takeIf { it.isNotEmpty() } ?: return true
    val lower = clean.lowercase()
    if (lower == "about:blank") return true
    val host = extractNormalizedHost(lower)
    if (host in PAYMENT_TRANSIT_HOSTS) return true
    if (host == "open.weixin.qq.com") return true
    if (lower.contains("/clogin/login") ||
        lower.contains("/wechatauth/appdetail") ||
        lower.contains("/apps/reserve/scanner")
    ) {
        return true
    }
    // 单次消费的 CAS Service Ticket：回退到带 ticket=ST- 的 URL 必触发服务端拒绝或空白失败页
    val queryPart = lower.substringAfter('?', missingDelimiterValue = "").substringBefore('#')
    if (queryPart.contains("ticket=st-")) return true
    return false
}

private fun isAuthSubFlowPath(lowerUrl: String): Boolean =
    lowerUrl.contains("forget") ||
        lowerUrl.contains("reset") ||
        lowerUrl.contains("register") ||
        lowerUrl.contains("findpwd") ||
        lowerUrl.contains("mmzh") ||
        lowerUrl.contains("privacy") ||
        lowerUrl.contains("agreement")

private fun isCampusPayLoginUrl(url: String): Boolean {
    val lower = url.lowercase()
    return extractNormalizedHost(lower) == CAMPUS_PAY_HOST &&
        (lower.contains("/login") || lower.contains("#/login"))
}

private fun isCampusPayAuthenticatedUrl(url: String): Boolean {
    val lower = url.lowercase()
    return extractNormalizedHost(lower) == CAMPUS_PAY_HOST &&
        !isCampusPayLoginUrl(lower) &&
        !isAuthSubFlowPath(lower)
}

/**
 * 已处于业务登录态的页面按返回时，是否应跳过该历史登录页（避免「退出首页 → 退回登录页 → 自动重登弹回首页」死循环）。
 */
private fun shouldSkipLoginEntryOnBack(currentUrl: String, candidateUrl: String): Boolean {
    val curLower = currentUrl.lowercase()
    if (isAuthSubFlowPath(curLower)) return false
    val candLower = candidateUrl.lowercase()
    // CAS 统一身份认证登录页：已跳出 CAS 落到校内业务页（图书馆/缴费/教务等）后按返回，不再退回登录页
    if (extractNormalizedHost(candLower) == "cas.huel.edu.cn" &&
        candLower.contains("/cas/login") &&
        extractNormalizedHost(curLower) != "cas.huel.edu.cn"
    ) {
        return true
    }
    // 一卡通：已进入 /plat/ 业务页，跳过初始 /plat/login
    if (isCardTrustedUrl(currentUrl) && !isCardLoginUrl(currentUrl) && isCardLoginUrl(candidateUrl)) {
        return true
    }
    // 教务系统：已进入 /jwglxt 业务页，跳过 login_slogin.html（否则自动重登会再次把用户弹回来）
    if (isEasJwglxtPage(currentUrl) && !isEasLoginPage(currentUrl) && isEasLoginPage(candidateUrl)) {
        return true
    }
    // 校园缴费：已进入业务页，跳过登录页
    if (isCampusPayAuthenticatedUrl(currentUrl) && isCampusPayLoginUrl(candidateUrl)) {
        return true
    }
    return false
}

/**
 * 计算按下「返回」时应当在 WebView 历史栈里后退的步数（纯逻辑，可单测）。
 *
 * - 返回负整数（`-1`、`-2`…）：调用 `webView.goBackOrForward(steps)` 一步跨过无效中转页/登录页/重复项；
 * - 返回 `0`：历史栈前方已无任何有效内容页（只剩 CAS/支付中转/已跳过的登录页），应直接退出内置网页回到 App。
 */
internal fun resolveBackNavigationSteps(
    currentIndex: Int,
    historyUrls: List<String?>,
): Int {
    if (currentIndex <= 0 || historyUrls.isEmpty()) return 0
    val safeIndex = currentIndex.coerceAtMost(historyUrls.lastIndex)
    val currentUrl = historyUrls[safeIndex]?.trim().orEmpty()
    for (i in (safeIndex - 1) downTo 0) {
        val candidate = historyUrls[i]?.trim().orEmpty()
        if (candidate.isEmpty()) continue
        if (candidate == currentUrl) continue
        if (isTransientTransitUrl(candidate)) continue
        if (currentUrl.isNotEmpty() && shouldSkipLoginEntryOnBack(currentUrl, candidate)) continue
        return i - safeIndex
    }
    return 0
}

/** 读取 WebView 真实历史栈并计算智能后退步数（`0` = 无可退内容页，应退出）。 */
internal fun computeWebBackSteps(webView: WebView): Int {
    val list = runCatching { webView.copyBackForwardList() }.getOrNull()
    if (list == null || list.size == 0) {
        return if (webView.canGoBack()) -1 else 0
    }
    val urls = List(list.size) { idx -> list.getItemAtIndex(idx)?.url }
    return resolveBackNavigationSteps(list.currentIndex, urls)
}

/** 当前是否还存在可返回的真实内容页（跳过中转页与已登录态前的登录页）。 */
internal fun hasNavigableWebBack(webView: WebView): Boolean = computeWebBackSteps(webView) < 0

/**
 * 内嵌网页共用的外部协议 / Intent 分发执行器（[EmbeddedWebViewScreen] 与 [EasWebViewScreen] 共用）。
 *
 * @return `true` 表示已拦截处理（WebView 不再加载），`false` 表示交给 WebView 正常加载。
 */
internal fun handleWebUrlAction(
    context: Context,
    view: WebView,
    requestUrl: Uri,
    allowGenericExternalSchemes: Boolean,
    onDebugLog: ((String) -> Unit)? = null,
): Boolean {
    val reqUrl = requestUrl.toString()
    val action = resolveWebUrlAction(
        url = reqUrl,
        scheme = requestUrl.scheme,
        allowGenericExternalSchemes = allowGenericExternalSchemes,
    )
    return when (action) {
        WebUrlAction.LoadInWebView -> false

        is WebUrlAction.LaunchExternal -> {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, requestUrl)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                action.launchToast?.let { context.safeToast(it) }
            } catch (e: Throwable) {
                onDebugLog?.invoke(
                    "外部 scheme 拉起失败: app=${action.appLabel} url=$reqUrl err=${e.javaClass.simpleName}",
                )
                val hint = if (action.appLabel != null) {
                    "未安装${action.appLabel}，请安装后重试或在系统浏览器中打开"
                } else {
                    "未安装对应应用，可点击底部按钮在系统浏览器中打开"
                }
                context.safeToast(hint)
            }
            true
        }

        WebUrlAction.LaunchAndroidIntent -> {
            try {
                val parsed = Intent.parseUri(reqUrl, Intent.URI_INTENT_SCHEME)
                parsed.addCategory(Intent.CATEGORY_BROWSABLE)
                parsed.component = null
                parsed.selector = null
                parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(parsed)
            } catch (e: Throwable) {
                onDebugLog?.invoke("intent 解析/拉起失败: url=$reqUrl err=${e.javaClass.simpleName}")
                val fallback = runCatching {
                    Intent.parseUri(reqUrl, Intent.URI_INTENT_SCHEME)
                        .getStringExtra("browser_fallback_url")
                }.getOrNull()
                if (fallback != null &&
                    (fallback.startsWith("http://", true) || fallback.startsWith("https://", true))
                ) {
                    view.loadUrl(fallback)
                } else {
                    context.safeToast("未安装对应应用，可点击底部按钮在系统浏览器中打开")
                }
            }
            true
        }

        is WebUrlAction.Block -> {
            onDebugLog?.invoke("scheme 拦截: url=$reqUrl toast=${action.toastMessage}")
            action.toastMessage?.let { context.safeToast(it) }
            true
        }
    }
}

/** 在系统浏览器中打开当前网页（若当前不是 http/https，则回落到初始 [fallbackUrl]）。 */
internal fun openWebUrlInExternalBrowser(
    context: Context,
    currentUrl: String?,
    fallbackUrl: String,
    onDebugLog: ((String) -> Unit)? = null,
) {
    val target = if (
        currentUrl != null &&
        (currentUrl.startsWith("http://", true) || currentUrl.startsWith("https://", true))
    ) {
        currentUrl
    } else {
        fallbackUrl
    }
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(target))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (e: Throwable) {
        onDebugLog?.invoke("系统浏览器打开失败: target=$target err=${e.javaClass.simpleName}")
        context.safeToast("未找到可用的系统浏览器")
    }
}

/**
 * 统一文件下载接管（教务成绩/课表导出、校园缴费电子票据 PDF 等）：
 * 携带当前域 Cookie 与 UA 交由系统 [DownloadManager] 落盘到「下载」目录（API 31+ 无需存储权限）。
 */
internal fun enqueueWebDownload(
    context: Context,
    url: String?,
    userAgent: String?,
    contentDisposition: String?,
    mimeType: String?,
) {
    val cleanUrl = url?.trim()?.takeIf { it.isNotEmpty() } ?: return
    if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
        !cleanUrl.startsWith("https://", ignoreCase = true)
    ) {
        context.safeToast("该文件暂不支持直接下载，请点击底部按钮在系统浏览器中导出")
        return
    }
    val fileName = URLUtil.guessFileName(cleanUrl, contentDisposition, mimeType)
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .ifBlank { "download" }
    val enqueued = runCatching {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: return@runCatching false
        val request = DownloadManager.Request(Uri.parse(cleanUrl)).apply {
            setTitle(fileName)
            setDescription("正在下载文件…")
            if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
            val cookie = runCatching { CookieManager.getInstance().getCookie(cleanUrl) }.getOrNull()
            if (!cookie.isNullOrBlank()) addRequestHeader("Cookie", cookie)
            if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        dm.enqueue(request)
        true
    }.getOrDefault(false)

    if (enqueued) {
        context.safeToast("已开始下载：$fileName")
    } else {
        openWebUrlInExternalBrowser(context, cleanUrl, cleanUrl)
    }
}

/**
 * 内嵌网页共用的底部紧凑悬浮操作条（单手拇指热区，键盘弹起时自动收起）：
 * `← 后退（无有效历史时直接退出） · 标题 · ↻ 刷新 · ↗ 浏览器（可选） · × 退出`。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WebBottomControlBar(
    title: String,
    subtitle: String? = null,
    canGoBack: Boolean,
    onNavigateBack: () -> Unit,
    onRefresh: () -> Unit,
    onClose: (() -> Unit)?,
    onOpenInBrowser: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val imeVisible = WindowInsets.isImeVisible
    AnimatedVisibility(
        visible = !imeVisible,
        enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom),
        modifier = modifier,
    ) {
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                GlassIconButton(onClick = onNavigateBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (canGoBack) "网页后退" else "返回",
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                GlassIconButton(onClick = onRefresh) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新页面",
                    )
                }
                if (onOpenInBrowser != null) {
                    GlassIconButton(onClick = onOpenInBrowser) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "在系统浏览器中打开",
                        )
                    }
                }
                if (onClose != null) {
                    GlassIconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭网页",
                        )
                    }
                }
            }
        }
    }
}
