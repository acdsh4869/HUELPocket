package com.huelpocket.app.ui.web

import android.webkit.CookieManager

/**
 * WebView 会话 Cookie 跨更新保活工具。
 *
 * 根因：Android 每次覆盖安装新 APK 都会强杀 App 进程；Chromium 规定没有 `Max-Age`/`Expires`
 * 的 Session Cookie 只驻留内存，进程一死即清空（图书馆 CAS/超星、校园缴费 ASP.NET_SessionId
 * 全部中招）。在业务页落地成功后，将受信任校园域下的非空 Cookie 补写持久化 `Max-Age` 并立即
 * `flush()`，只要服务端本身未主动失效，覆盖更新与冷重启后即可继续免登。
 *
 * 安全边界：
 *  - 只处理明确列出的校内受信任域名，绝不触碰第三方支付/外部链接的 Cookie；
 *  - 登录页本身不触发持久化，避免把未登录的临时会话固化下来。
 */
internal data class CookiePair(
    val name: String,
    val value: String,
)

internal data class CookieTarget(
    val url: String,
    val path: String,
    val secure: Boolean = true,
)

/** 默认持久化有效期：30 天（真正失效时间仍由服务端会话控制） */
internal const val DEFAULT_PERSIST_MAX_AGE_SECONDS: Long = 30L * 24L * 3600L

/**
 * 把 `CookieManager.getCookie(url)` 返回的 `k=v; k2=v2` 串拆成去重后的键值对。
 * 空键、空值会被过滤掉；同名键保留最后一个非空值。
 */
internal fun parseCookieHeader(raw: String?): List<CookiePair> {
    if (raw.isNullOrBlank()) return emptyList()
    val ordered = LinkedHashMap<String, String>()
    raw.split(';').forEach { segment ->
        val idx = segment.indexOf('=')
        if (idx <= 0) return@forEach
        val name = segment.substring(0, idx).trim()
        val value = segment.substring(idx + 1).trim()
        if (name.isEmpty() || value.isEmpty()) return@forEach
        if (name.contains('\r') || name.contains('\n') || value.contains('\r') || value.contains('\n')) {
            return@forEach
        }
        ordered[name] = value
    }
    return ordered.entries.map { CookiePair(it.key, it.value) }
}

/**
 * 拼出可写回 `CookieManager.setCookie` 的持久化 `Set-Cookie` 头。
 */
internal fun buildPersistentSetCookieHeader(
    pair: CookiePair,
    path: String,
    maxAgeSeconds: Long = DEFAULT_PERSIST_MAX_AGE_SECONDS,
    secure: Boolean = true,
): String {
    val safePath = path.ifBlank { "/" }
    val safeAge = maxAgeSeconds.coerceAtLeast(60L)
    return buildString {
        append(pair.name)
        append('=')
        append(pair.value)
        append("; Path=")
        append(safePath)
        append("; Max-Age=")
        append(safeAge)
        if (secure) append("; Secure")
    }
}

private val CAS_TARGET = CookieTarget("https://cas.huel.edu.cn/cas", "/cas")
private val LIBRARY_5READ_TARGET = CookieTarget("https://zhstsg-jx.5read.com/", "/")
private val CHAOXING_V1_TARGET = CookieTarget("https://v1.chaoxing.com/", "/")
private val CHAOXING_OFFICE_TARGET = CookieTarget("https://office.chaoxing.com/", "/")
private val CHAOXING_SPACE_TARGET = CookieTarget("https://i.mooc.chaoxing.com/", "/")
private val CAMPUS_PAY_TARGET = CookieTarget("https://cwcsf.huel.edu.cn/", "/")
private val EAS_TARGET = CookieTarget("https://xk.huel.edu.cn/jwglxt", "/jwglxt")
private val CARD_TARGET = CookieTarget("https://yktwx2.huel.edu.cn/", "/")

/**
 * 根据当前落地 URL 返回需要升级为持久化的校园 Cookie 目标清单。
 *
 * 登录页与非校园外部域返回空列表：不固化未登录态，也不碰第三方域。
 */
internal fun persistentCookieTargetsForUrl(url: String?): List<CookieTarget> {
    if (url.isNullOrBlank()) return emptyList()
    val lower = url.lowercase()
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return emptyList()
    val host = lower.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':')
    return when {
        host.endsWith("5read.com") || host.endsWith("chaoxing.com") || host.endsWith("libsou.com") -> {
            if (lower.contains("/clogin/login") || lower.contains("passport")) {
                emptyList()
            } else {
                listOf(
                    CAS_TARGET,
                    LIBRARY_5READ_TARGET,
                    CHAOXING_V1_TARGET,
                    CHAOXING_OFFICE_TARGET,
                    CHAOXING_SPACE_TARGET,
                )
            }
        }
        host == "cwcsf.huel.edu.cn" -> {
            if (lower.contains("/login")) {
                emptyList()
            } else {
                listOf(CAMPUS_PAY_TARGET, CAS_TARGET)
            }
        }
        host == "xk.huel.edu.cn" -> {
            if (lower.contains("login_slogin.html")) {
                emptyList()
            } else {
                listOf(EAS_TARGET, CAS_TARGET)
            }
        }
        host == "yktwx2.huel.edu.cn" -> {
            if (lower.contains("/plat/login")) {
                emptyList()
            } else {
                listOf(CARD_TARGET, CAS_TARGET)
            }
        }
        else -> emptyList()
    }
}

private val CHAOXING_SESSION_KEYS = setOf("UID", "_uid", "vc3", "uf", "_d")
private val CAS_SESSION_KEYS = setOf("TGC", "CASTGC", "SESSION")

/** 是否存在超星/图书馆的已登录 Cookie 标记 */
internal fun hasChaoxingSessionCookies(cookieHeader: String?): Boolean =
    parseCookieHeader(cookieHeader).any { it.name in CHAOXING_SESSION_KEYS }

/** 是否存在学校 CAS 统一身份认证会话 Cookie 标记 */
internal fun hasCasSessionCookies(cookieHeader: String?): Boolean =
    parseCookieHeader(cookieHeader).any { it.name in CAS_SESSION_KEYS }

/**
 * 决定图书馆「预约座位」的初始入口：
 * - 已有超星持久会话 → 直接进预约入口（跳过 CAS 往返）；
 * - 否则先走 CAS 认证链建立会话。
 */
internal fun resolveLibraryStartUrl(
    hasChaoxingSession: Boolean,
    seatEntryUrl: String,
    casLoginUrl: String,
): String = if (hasChaoxingSession) seatEntryUrl else casLoginUrl

internal object WebCookiePersistence {

    /**
     * 把当前落地校园页关联的会话 Cookie 升级为带 `Max-Age` 的持久 Cookie 并刷盘。
     * @return 成功写回的 Cookie 条数（失败静默返回 0，不影响页面浏览）
     */
    fun persistForUrl(url: String?): Int {
        val targets = persistentCookieTargetsForUrl(url)
        if (targets.isEmpty()) return 0
        return runCatching {
            val cm = CookieManager.getInstance()
            var written = 0
            targets.forEach { target ->
                val pairs = parseCookieHeader(cm.getCookie(target.url))
                pairs.forEach { pair ->
                    cm.setCookie(
                        target.url,
                        buildPersistentSetCookieHeader(
                            pair = pair,
                            path = target.path,
                            secure = target.secure,
                        ),
                    )
                    written++
                }
            }
            if (written > 0) cm.flush()
            written
        }.getOrDefault(0)
    }

    /** 检查超星预约页是否已有持久化会话 Cookie */
    fun hasChaoxingSession(): Boolean = runCatching {
        val cm = CookieManager.getInstance()
        hasChaoxingSessionCookies(cm.getCookie(CHAOXING_V1_TARGET.url)) ||
            hasChaoxingSessionCookies(cm.getCookie(CHAOXING_OFFICE_TARGET.url)) ||
            hasChaoxingSessionCookies(cm.getCookie(CHAOXING_SPACE_TARGET.url))
    }.getOrDefault(false)

    /** 检查图书馆或 CAS 统一认证是否已有活跃/持久会话（账号中心展示用） */
    fun hasLibraryOrCasSession(): Boolean = runCatching {
        val cm = CookieManager.getInstance()
        hasChaoxingSessionCookies(cm.getCookie(CHAOXING_V1_TARGET.url)) ||
            hasChaoxingSessionCookies(cm.getCookie(CHAOXING_OFFICE_TARGET.url)) ||
            hasChaoxingSessionCookies(cm.getCookie(CHAOXING_SPACE_TARGET.url)) ||
            hasCasSessionCookies(cm.getCookie(CAS_TARGET.url))
    }.getOrDefault(false)

    /** 检查校园缴费页是否有本地持久 Cookie */
    fun hasCampusPaySession(): Boolean = runCatching {
        val cm = CookieManager.getInstance()
        parseCookieHeader(cm.getCookie(CAMPUS_PAY_TARGET.url)).isNotEmpty()
    }.getOrDefault(false)

    /** 主动清除图书馆 / CAS / 校园缴费的本地 WebView 会话 Cookie */
    fun clearCampusWebSessions() {
        runCatching {
            val cm = CookieManager.getInstance()
            val targets = listOf(
                CAS_TARGET,
                LIBRARY_5READ_TARGET,
                CHAOXING_V1_TARGET,
                CHAOXING_OFFICE_TARGET,
                CHAOXING_SPACE_TARGET,
                CAMPUS_PAY_TARGET,
            )
            targets.forEach { target ->
                parseCookieHeader(cm.getCookie(target.url)).forEach { pair ->
                    val expired = "${pair.name}=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=${target.path}"
                    cm.setCookie(target.url, expired)
                }
            }
            cm.flush()
        }
    }
}
