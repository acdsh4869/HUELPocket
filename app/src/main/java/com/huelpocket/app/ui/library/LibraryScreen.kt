package com.huelpocket.app.ui.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.QrScannerScreen
import com.huelpocket.app.ui.web.EmbeddedWebViewScreen
import com.huelpocket.app.ui.web.WebCookiePersistence
import com.huelpocket.app.ui.web.resolveLibraryStartUrl
import com.huelpocket.glassui.GlassButton
import com.huelpocket.glassui.GlassButtonStyle
import com.huelpocket.glassui.GlassTheme
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

private const val XUEXITONG_PACKAGE = "com.chaoxing.mobile"

/** CAS 登录链入口（service 参数与学校官方一致） */
private const val LIBRARY_CAS_URL =
    "https://cas.huel.edu.cn/cas/login?service=https%3a%2f%2fzhstsg-jx.5read.com%2fclogin%2flogin%3ftype%3dxxt%26schoolId%3d1399"

/**
 * 官方座位预约入口（侦察确认，不要改动/再猜）：
 * 学校官方指南二维码解码 + 超星通用 appid 佐证。
 *
 * ⚠️ 该 URL 无超星会话时会被 302 强制跳微信 OAuth，绝不能冷打开——
 * 必须先在 WebView 内完成 CAS 登录建立超星会话，再显式 loadUrl 此地址。
 */
private const val SEAT_ENTRY_URL =
    "https://v1.chaoxing.com/wechatAuth/appDetail?appid=9f1e96512641ab37&fid=f1b4f65e74fa09b7"

/** 判定「CAS 登录链已完成落地」的 host 标记 */
private val LIBRARY_LANDING_MARKERS = listOf("5read.com", "chaoxing.com", "libsou.com")

/** 个人中心 / 登录页特征：落在这些页说明没到达预约页，交给 target 机制再跳一次 */
private val PERSONAL_CENTER_MARKERS =
    listOf("i.mooc.chaoxing.com/space", "passport", "/clogin/login", "/cas/login")

/** 微信 OAuth 特征：命中说明超星会话没建立成功 */
private fun isWechatOAuth(url: String?): Boolean =
    url != null && (url.contains("open.weixin.qq.com", true) || url.contains("/oauth2", true))

/** 判断 host 是否属于学校图书馆/超星受信任域（精确匹配主域或子域，防止子串伪造） */
private fun isTrustedLibraryHost(host: String?): Boolean {
    val h = host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
    return h == "chaoxing.com" || h.endsWith(".chaoxing.com") ||
        h == "5read.com" || h.endsWith(".5read.com") ||
        h == "libsou.com" || h.endsWith(".libsou.com")
}

private data class ParsedHttpUrl(
    val scheme: String,
    val host: String,
    val path: String,
    val rawQuery: String?,
)

/** 解析 http/https URL（Android Uri 优先，JVM 单测回退 java.net.URI；拒绝 `@` 与 `\` 权威段混淆） */
private fun parseLibraryHttpUrl(rawUrl: String?): ParsedHttpUrl? {
    val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val androidUri = try {
        Uri.parse(trimmed)
    } catch (_: RuntimeException) {
        null
    }
    if (androidUri != null) {
        val scheme = androidUri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (!androidUri.userInfo.isNullOrEmpty()) return null
        val authority = androidUri.encodedAuthority.orEmpty()
        if (authority.contains('@') || authority.contains('\\')) return null
        val host = androidUri.host?.takeIf { it.isNotBlank() } ?: return null
        return ParsedHttpUrl(scheme, host, androidUri.path.orEmpty(), androidUri.encodedQuery)
    }
    val jvmUri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = jvmUri.scheme?.lowercase() ?: return null
    if (scheme != "https" && scheme != "http") return null
    if (!jvmUri.userInfo.isNullOrEmpty()) return null
    val authority = jvmUri.rawAuthority.orEmpty()
    if (authority.contains('@') || authority.contains('\\')) return null
    val host = jvmUri.host?.takeIf { it.isNotBlank() } ?: return null
    return ParsedHttpUrl(scheme, host, jvmUri.path.orEmpty(), jvmUri.rawQuery)
}

private fun extractQueryParam(rawQuery: String?, key: String): String? {
    if (rawQuery.isNullOrBlank()) return null
    for (pair in rawQuery.split('&')) {
        val idx = pair.indexOf('=')
        if (idx <= 0) continue
        val name = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrNull()
        if (name == key) {
            return runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull()
        }
    }
    return null
}

/** 是否为图书馆/超星系 URL（用于扫码占座页决定是否自动走 CAS 登录保活链路） */
internal fun isLibrarySystemUrl(url: String?): Boolean {
    val parsed = parseLibraryHttpUrl(url) ?: return false
    return isTrustedLibraryHost(parsed.host)
}

/**
 * 识别并提取超星座位「扫码签到/扫码」微信中转页的 `redirect_uri`。
 *
 * 真机实测链路：用户在 `office.chaoxing.com/front/third/apps/seat/index` 点「签到」会跳往
 * `https://office.chaoxing.com/api/wx/front/apps/reserve/scanner?redirect_uri=...`，
 * 该页 `scancode.js` 只会调用微信 `wx.scanQRCode()`，在非微信 WebView 内永不回调导致白屏失败。
 * 拦截该地址并严格校验 host 与回跳目标均为超星/图书馆受信任域后，即可用原生离线扫码器无缝接管。
 */
internal fun extractChaoxingScannerRedirectUri(url: String?): String? {
    val parsed = parseLibraryHttpUrl(url) ?: return null
    val host = parsed.host.lowercase()
    if (host != "chaoxing.com" && !host.endsWith(".chaoxing.com")) return null
    if (!parsed.path.contains("/apps/reserve/scanner", ignoreCase = true)) return null

    var redirect = extractQueryParam(parsed.rawQuery, "redirect_uri")?.trim()
        ?.takeIf { it.isNotEmpty() } ?: return null
    // 兼容偶发二次 URL 编码（如 https%3A%2F%2F...）
    if (redirect.startsWith("http%3A", ignoreCase = true) ||
        redirect.startsWith("https%3A", ignoreCase = true)
    ) {
        redirect = runCatching { URLDecoder.decode(redirect, "UTF-8") }.getOrNull()
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    }
    val redirectParsed = parseLibraryHttpUrl(redirect) ?: return null
    if (!isTrustedLibraryHost(redirectParsed.host)) return null
    return redirect
}

/**
 * 按超星 `scancode.js` 官方协议拼出扫码签到回跳地址：
 * `redirect_uri + "&qrresult=" + encodeURIComponent(qrResult)`（无 `?` 时改用 `?`）。
 */
internal fun buildChaoxingScannerCallbackUrl(redirectUri: String, qrResult: String): String {
    val separator = if (redirectUri.contains('?')) '&' else '?'
    val encoded = URLEncoder.encode(qrResult, "UTF-8")
        .replace("+", "%20")
        .replace("%21", "!")
        .replace("%27", "'")
        .replace("%28", "(")
        .replace("%29", ")")
        .replace("%7E", "~")
    return "${redirectUri}${separator}qrresult=$encoded"
}

/** 直入式图书馆子页（重构后不再有独立 tab 与菜单页） */
enum class LibraryTabView { Appointment, Scan, ScannedUrl }

/**
 * 图书馆子页：只从学习 tab 的两张卡**直入**（扫码占座 / 预约座位），
 * 没有「菜单页」这一层 —— 重构前的独立 tab 与菜单页已彻底删除。
 *
 * 返回语义（缺陷修复）：本组件的所有内部返回（系统返回键/手势、页内返回按钮）
 * 都直接退出到所属 tab（学习页对应区域），**绝不落入任何旧页面**。
 * 退出前把内部 view 复位回 startView，避免 rememberSaveable 在下次进入时
 * 恢复出中间态（ScannedUrl 等）盖过 startView。
 */
@Composable
fun LibraryScreen(startView: LibraryTabView, onExit: () -> Unit) {
    var view by rememberSaveable { mutableStateOf(startView.name) }
    var scannedUrl by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    // 所有内部返回的唯一出口：复位 → 退出到父级（学习 tab 对应区域）
    val exitToParent = {
        view = startView.name
        onExit()
    }

    // 兜底 BackHandler：仅当当前没有子页注册自己的 BackHandler 时生效
    // （子页 BackHandler 组合顺序更靠后、优先级更高，正常路径都由它们接管）
    BackHandler(enabled = true) { exitToParent() }

    when {
        view == LibraryTabView.Appointment.name -> {
            LibrarySeatWebViewHost(
                title = "预约座位",
                poolKey = "library_seat",
                targetSeatUrl = SEAT_ENTRY_URL,
                alwaysRequireChaoxingSession = true,
                failureTitle = "页面加载失败",
                failureHint = "请检查网络后重试，或点击底部按钮在系统浏览器中打开。",
                onBack = exitToParent,
            )
        }

        view == LibraryTabView.Scan.name -> {
            QrScannerScreen(
                title = "扫码占座",
                hint = "对准图书馆桌面上的座位二维码",
                onBack = exitToParent,
                onScanned = { raw ->
                    scannedUrl = raw
                    view = LibraryTabView.ScannedUrl.name
                },
                acceptFilter = { it.startsWith("http://", true) || it.startsWith("https://", true) },
                onRejected = { /* 非座位二维码：留在扫码页继续扫 */ },
            )
        }

        view == LibraryTabView.ScannedUrl.name && scannedUrl != null -> {
            val targetUrl = scannedUrl.orEmpty()
            LibrarySeatWebViewHost(
                title = "扫码占座 / 签到",
                // 固定 poolKey 复用同一个扫码 WebView，避免每次扫新 URL 无限涨池泄漏内存
                poolKey = "library_scan",
                targetSeatUrl = targetUrl,
                alwaysRequireChaoxingSession = isLibrarySystemUrl(targetUrl),
                alwaysReloadOnEnter = true,
                failureTitle = "链接打开失败，可能不是座位码",
                failureHint = "请扫描图书馆桌面上的座位二维码，或用学习通原版扫一扫。",
                failureExtraActionLabel = "打开学习通扫一扫",
                onFailureExtraAction = {
                    openXuexitong(context)
                    exitToParent()
                },
                onBack = exitToParent,
            )
        }

        else -> {
            // 防御分支：ScannedUrl 但还没有扫码结果（理论上不可达）——立即退出，不渲染旧页面
            LaunchedEffect(Unit) { exitToParent() }
            Spacer(Modifier.size(1.dp))
        }
    }
}

/**
 * 图书馆座位 WebView 宿主（预约座位 & 扫码占座共用）：
 * 1. 自动复用持久超星会话，遇微信 OAuth 跳走时静默回落一次 CAS 登录链并跳回 [targetSeatUrl]；
 * 2. 原生拦截超星 `/api/wx/front/apps/reserve/scanner?redirect_uri=...`：
 *    预约完点击页内「签到」时直接叠起原生离线扫码器，扫桌面码后把 `qrresult` 回写同一 WebView 完成签到，
 *    不再卡死在微信 `wx.scanQRCode` 空白转圈页。
 */
@Composable
private fun LibrarySeatWebViewHost(
    title: String,
    poolKey: String,
    targetSeatUrl: String,
    alwaysRequireChaoxingSession: Boolean,
    alwaysReloadOnEnter: Boolean = false,
    failureTitle: String,
    failureHint: String,
    failureExtraActionLabel: String? = null,
    onFailureExtraAction: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    var seatRestartKey by remember(targetSeatUrl) { mutableIntStateOf(0) }
    var authExpired by remember(targetSeatUrl) { mutableStateOf(false) }
    var entryUrl by remember(targetSeatUrl) {
        mutableStateOf(
            if (alwaysRequireChaoxingSession) {
                resolveLibraryStartUrl(
                    hasChaoxingSession = WebCookiePersistence.hasChaoxingSession(),
                    seatEntryUrl = targetSeatUrl,
                    casLoginUrl = LIBRARY_CAS_URL,
                )
            } else {
                targetSeatUrl
            },
        )
    }
    var casFallbackUsed by remember(targetSeatUrl) { mutableStateOf(entryUrl == LIBRARY_CAS_URL) }

    // 页内「扫码签到」浮层状态：WebView 保持挂载不卸载，扫码完把 qrresult 直接 loadUrl 回同一实例
    var pendingCheckInRedirect by remember(targetSeatUrl) { mutableStateOf<String?>(null) }
    var pendingCheckInLoader by remember(targetSeatUrl) { mutableStateOf<((String) -> Unit)?>(null) }

    Box(Modifier.fillMaxSize()) {
        EmbeddedWebViewScreen(
            title = title,
            url = entryUrl,
            poolKey = poolKey,
            targetUrlAfterLogin = if (entryUrl == LIBRARY_CAS_URL) targetSeatUrl else null,
            landingUrlMarkers = LIBRARY_LANDING_MARKERS,
            rejumpUrlMarkers = listOf("i.mooc.chaoxing.com/space", "passport"),
            externalRestartKey = seatRestartKey,
            alwaysReloadOnEnter = alwaysReloadOnEnter,
            failureTitle = failureTitle,
            failureHint = failureHint,
            failureExtraActionLabel = failureExtraActionLabel,
            onFailureExtraAction = onFailureExtraAction,
            onInterceptUrl = { reqUrl, loadUrl ->
                val redirectUri = extractChaoxingScannerRedirectUri(reqUrl)
                if (redirectUri != null) {
                    pendingCheckInRedirect = redirectUri
                    pendingCheckInLoader = loadUrl
                    true
                } else {
                    false
                }
            },
            onPageFinished = { _, url ->
                when {
                    // 微信 OAuth = 超星会话失效：若此前走的是直达快捷路，先自动回落 CAS 认证链
                    isWechatOAuth(url) -> {
                        if (!casFallbackUsed) {
                            casFallbackUsed = true
                            entryUrl = LIBRARY_CAS_URL
                            authExpired = false
                            seatRestartKey++
                        } else {
                            authExpired = true
                        }
                    }
                    // 个人中心/登录页：target 机制会自动再跳一次目标入口
                    url != null && PERSONAL_CENTER_MARKERS.any { url.contains(it, true) } -> {
                        authExpired = false
                    }
                    url != null && isLibrarySystemUrl(url) -> {
                        authExpired = false
                    }
                }
            },
            onBack = onBack,
        )

        val checkInRedirect = pendingCheckInRedirect
        if (checkInRedirect != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                QrScannerScreen(
                    title = "扫码签到",
                    hint = "对准预约座位的桌面二维码完成签到",
                    onBack = {
                        pendingCheckInRedirect = null
                        pendingCheckInLoader = null
                    },
                    onScanned = { raw ->
                        val callbackUrl = buildChaoxingScannerCallbackUrl(checkInRedirect, raw)
                        val loader = pendingCheckInLoader
                        pendingCheckInRedirect = null
                        pendingCheckInLoader = null
                        loader?.invoke(callbackUrl)
                    },
                    acceptFilter = { it.isNotBlank() },
                )
            }
        }

        if (authExpired && checkInRedirect == null) {
            GlassCard(
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(24.dp),
            ) {
                Column(
                    Modifier.padding(20.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("登录态失效，请重新进入", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "图书馆会话未建立成功，需要重新完成统一身份认证。",
                        style = MaterialTheme.typography.bodySmall,
                        color = GlassTheme.colors.textSecondary,
                    )
                    GlassButton(
                        onClick = {
                            authExpired = false
                            entryUrl = LIBRARY_CAS_URL
                            casFallbackUsed = true
                            seatRestartKey++
                        },
                        style = GlassButtonStyle.Prominent,
                    ) { Text("重新进入") }
                }
            }
        }
    }
}

/**
 * 拉起学习通。
 *
 * Android 11+ 包可见性限制：未在 <queries> 声明的包名对 PackageManager 不可见，
 * getLaunchIntentForPackage 会静默返回 null 被误判为「未安装」——
 * 因此这里用显式包名 Intent + resolveActivity，且仅 ActivityNotFoundException 才提示安装。
 */
private fun openXuexitong(context: Context) {
    val intent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        setPackage(XUEXITONG_PACKAGE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val resolveInfo = runCatching {
        context.packageManager.resolveActivity(intent, 0)
    }.getOrNull()
    val activityInfo = resolveInfo?.activityInfo ?: return
    try {
        context.startActivity(
            intent.setClassName(activityInfo.packageName, activityInfo.name),
        )
    } catch (_: android.content.ActivityNotFoundException) {
        // 无法拉起学习通：静默返回（用户仍可自行打开学习通）
    }
}
