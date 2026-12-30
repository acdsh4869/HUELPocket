package com.huelpocket.app.data.update

import android.content.Context
import android.util.Log
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * 国内高速直链（小飞机网盘 + Cloudflare Pages `_worker.js`）的固定域名白名单。
 *
 * 发布约定（每次真正发版都要走完这两步）：
 *  1. `versionCode` +1、更新 `versionName`，发 GitHub Release 并附上 APK —— **提醒与否只由它决定**；
 *  2. 把**同一个 APK**（文件名带版本号）上传到小飞机网盘生成单文件分享链接，将对应直链
 *     （如 `https://huelpocket-dl.pages.dev/s/<shareId>`，带提取码时附 `?code=xxx`）
 *     写进 GitHub Release 正文的 `## 下载` 段 —— App 拉到 release JSON 后自动提取。
 *
 * 安全边界：
 *  · 只接受 `https://`、host 严格等于 [DIRECT_MIRROR_HOST]、路径匹配 `/s/<shareId>` 或 `/<shareId>`、
 *    查询参数仅限 `pwd`/`code`/`idx` 的链接，防止 Release 正文混入任意外链；
 *  · Release 未写直链或域名不匹配时，弹窗隐藏直链按钮，GitHub 下载照常可用。
 */
const val DIRECT_MIRROR_HOST = "huelpocket-dl.pages.dev"

/**
 * 一次可用的「新版本」信息。字段全部来自 GitHub Releases 的 latest 接口：
 *
 *  · [version] —— tag 去掉 v/V 前缀后的主版本（与本地 versionName 同口径比较）；
 *  · [notes]   —— release body，就是发布时写的更新说明；
 *  · [pageUrl] —— release 页（浏览器兜底入口）；
 *  · [downloadUrl] —— assets 里第一个 .apk 的直链（走 GitHub 的 CDN，校园网直连不保证）；
 *  · [directMirrorUrl] —— 从 release body 提取的同源国内高速直链（`https://huelpocket-dl.pages.dev/s/...`）。
 */
data class AppRelease(
    val version: String,
    val notes: String,
    val pageUrl: String,
    val downloadUrl: String?,
    val directMirrorUrl: String? = null,
)

/**
 * 检测更新的纯逻辑（有单测，见 AppUpdateTest）。
 *
 * 版本比较刻意用 **versionName 语义比较**而不是 versionCode：
 * versionCode 是构建期间的数字，远端 release 只有 tag/versionName，
 * 用同一口径即可；激进用户从 0.32.4 direct 跳 0.33.0 也天然正确。
 */
object AppUpdate {

    // 预编译正则：compareVersions / summarizeNotes 会被反复调用（每次刷新红点、每次弹窗），
    // 正则字面量写在循环体里等于每次 new 一个 Pattern，白白增加 CPU 与分配。
    private val VERSION_CORE = Regex("^\\d+(?:\\.\\d+)*")
    private val DIGITS_ONLY = Regex("\\d+")
    private val DOWNLOAD_TITLE = Regex("^(下载|Download)", RegexOption.IGNORE_CASE)
    private val QUALITY_TITLE = Regex("质量|测试|构建|Lint|Quality|Test")
    private val SECRET_WORDS = Regex("密码|提取码|password|pwd", RegexOption.IGNORE_CASE)
    private val BARE_URL = Regex("https?://")
    private val HTTPS_URL_CANDIDATE = Regex("https://[^\\s<>\"'`()\\[\\]{}）】，。；、]+")
    private val DIRECT_SHARE_PATH = Regex("^/(?:s/)?[A-Za-z0-9_-]{4,32}$")
    private val ALLOWED_DIRECT_QUERY_KEYS = setOf("pwd", "code", "idx")

    /**
     * 一次 release 到另一个 release 的比较：1 = a 更新，0 = 相同，-1 = a 更旧。
     *
     * 口径（对 AppUpdateTest 承诺）：
     *  · 前缀 v/V 自动剥掉；每段只取**开头连续数字**当值（"0-rc1" 当 0），非法段当 0；
     *  · 数字段严格相等时，走**预发后缀规则**：无后缀（正式版）比带后缀新 ——
     *    `0.33.0-rc1 < 0.33.0`，这对装机了 rc 的用户意味着：正式版发布后红点会亮；
     *  · 两个都带后缀（rc 之间）比后缀里的数字（rc2 > rc1）。
     */
    fun compareVersions(a: String?, b: String?): Int {
        fun parts(v: String?): Pair<List<Int>, String?> {
            if (v == null) return emptyList<Int>() to null
            val s = v.trim().removePrefix("v").removePrefix("V")
            val digits = VERSION_CORE.find(s)?.value
            val core = digits ?: ""
            val suffix = if (core.length < s.length) s.drop(core.length).trim() else null
            val nums = core.split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
                .takeIf { core.isNotEmpty() } ?: emptyList()
            return nums to suffix
        }
        val (left, leftSuffix) = parts(a)
        val (right, rightSuffix) = parts(b)
        val n = maxOf(left.size, right.size)
        for (i in 0 until n) {
            val x = left.getOrElse(i) { 0 }
            val y = right.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y).coerceIn(-1, 1)
        }
        // 数字打平：预发后缀定先后 —— 正式 > 预发；rc 之间比后缀数字
        if (leftSuffix != rightSuffix) {
            if (leftSuffix == null) return 1
            if (rightSuffix == null) return -1
            fun tail(s: String): Int =
                DIGITS_ONLY.find(s)?.value?.toIntOrNull() ?: 0
            return tail(leftSuffix).compareTo(tail(rightSuffix)).coerceIn(-1, 1)
        }
        return 0
    }

    /**
     * 红点 = 远端有比本地**新**的版本，且不是用户已经点过「不再提醒」的那一个。
     * 屏蔽只认具体版本：之后出了更新的版本，仍然会提醒 —— 所以这里只判不等。
     */
    fun shouldShowDot(current: String?, latest: String?, muted: String?): Boolean =
        latest != null &&
            compareVersions(latest, current) > 0 &&
            (muted == null || compareVersions(latest, muted) != 0)

    /**
     * 把 release 正文（markdown）压成弹窗里能看的纯文本。
     *
     * 弹窗只有一个 `Text()`，不做 markdown 渲染，所以原样丢进去就会把
     * `##` `-` `**` 全当成正文显示。另外发布说明里有些东西**不该出现在弹窗**：
     *
     *  · 下载段落（附件名、镜像链接、访问密码）—— 弹窗自己就有两个下载按钮，
     *    再列一遍地址只是噪音；密码尤其不该弹在用户面前；
     *  · 质量段落（测试条数、Lint、R8）—— 那是给开发者看的，不是“这次更新对我有什么用”。
     *
     * 纯函数，有单测（[AppUpdateTest]）。
     */
    fun summarizeNotes(raw: String, maxLines: Int = 12): String {
        if (raw.isBlank()) return ""
        val out = mutableListOf<String>()
        var skipSection = false
        for (line in raw.lines()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            if (t.startsWith("#")) {
                val title = t.trimStart('#').trim()
                // 下载段之后全不要：里面是附件名、镜像地址和访问密码。
                // 只认「下载/Download」作标题开头，不能把「安装」也算进来 ——
                // 像「本次需要卸载重装一次」这种升级提示本就该给用户看。
                if (DOWNLOAD_TITLE.containsMatchIn(title)) {
                    break
                }
                // 质量/测试段整段跳过
                skipSection = QUALITY_TITLE.containsMatchIn(title)
                if (!skipSection) out += title
                continue
            }
            if (skipSection) continue
            // 密码、提取码：绝不进弹窗
            if (SECRET_WORDS.containsMatchIn(t)) {
                continue
            }
            // 链接：弹窗已有下载按钮，裸地址只占地方
            if (BARE_URL.containsMatchIn(t)) continue
            val isBullet = t.startsWith("-") || t.startsWith("*")
            val body = t.removePrefix("-").removePrefix("*").replace("**", "").trim()
            if (body.isEmpty()) continue
            out += if (isBullet) "• $body" else body
        }
        return out.take(maxLines).joinToString("\n")
    }

    /** 本机 versionName；读不到（理论不可能）返回空串，红点判定的所有比较都按「最旧」处理 */
    fun localVersion(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: ""

    /**
     * 通用下载链接合法性校验：非空、http/https、有 host 才算合法，否则一律返回 null。
     * 非法地址不抛异常、不进弹窗 —— 顶多少一个按钮，GitHub 下载不受影响。
     */
    fun mirrorUrl(raw: String): String? =
        raw.trim().takeIf { url ->
            runCatching {
                val u = URI(url)
                (u.scheme == "http" || u.scheme == "https") && !u.host.isNullOrEmpty()
            }.getOrDefault(false)
        }

    /**
     * 校验一条链接是否为合法的 [allowedHost] 高速直链（与 `_worker.js` 路由白名单完全对齐）：
     *  - 必须 `https://`、无 userInfo、默认 443 端口、host 严格等于 [allowedHost]；
     *  - 路径必须匹配 `^/(?:s/)?[A-Za-z0-9_-]{4,32}$`（拒绝根路径 `/` 与 `/robots.txt`）；
     *  - 查询参数若存在，只允许 `pwd` / `code` / `idx` 且不重复、非空（`idx` 须在 1..110）。
     */
    fun isValidDirectMirrorUrl(raw: String?, allowedHost: String = DIRECT_MIRROR_HOST): Boolean {
        val trimmed = raw?.trim().orEmpty()
        val hostAllow = allowedHost.trim()
        if (trimmed.isEmpty() || hostAllow.isEmpty() || trimmed.length > 512) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null || uri.port != -1) return false
        if (!uri.host.equals(hostAllow, ignoreCase = true)) return false
        if (!DIRECT_SHARE_PATH.matches(uri.rawPath.orEmpty())) return false
        val query = uri.rawQuery
        if (query != null) {
            if (query.isEmpty()) return false
            val seen = HashSet<String>(4)
            for (part in query.split('&')) {
                val eq = part.indexOf('=')
                if (eq <= 0 || eq == part.lastIndex) return false
                val key = part.substring(0, eq)
                val value = part.substring(eq + 1)
                if (key !in ALLOWED_DIRECT_QUERY_KEYS || !seen.add(key)) return false
                if (key == "idx") {
                    val idx = value.toIntOrNull() ?: return false
                    if (idx !in 1..110) return false
                }
            }
        }
        return true
    }

    /**
     * 从 GitHub Release 正文中提取首条符合 [allowedHost] 白名单的国内高速直链。
     *
     * 支持裸链接、Markdown 链接 `[下载](https://...)` 或反引号包裹格式，自动剥离尾部标点与 `#fragment`。
     * 未命中或不符合白名单时返回 null，绝不采纳任何第三方域名。
     */
    fun extractDirectMirrorUrl(
        notes: String,
        allowedHost: String = DIRECT_MIRROR_HOST,
    ): String? {
        if (notes.isBlank() || allowedHost.isBlank()) return null
        for (match in HTTPS_URL_CANDIDATE.findAll(notes)) {
            val candidate = match.value
                .substringBefore('#')
                .trimEnd('.', ',', ';', ':')
            if (isValidDirectMirrorUrl(candidate, allowedHost)) {
                return candidate
            }
        }
        return null
    }
}

/** 发布版本只读拉取：主源走 GitHub Releases API（带 ETag 304 缓存省限流额度），失败自动回退 releases/latest 302 跳转。 */
object AppReleaseClient {

    private const val RELEASES_URL =
        "https://api.github.com/repos/acdsh4869/HUELPocket/releases/latest"
    private const val RELEASES_LATEST_PAGE_URL =
        "https://github.com/acdsh4869/HUELPocket/releases/latest"
    private const val USER_AGENT = "HUELPocket-Android"
    private val RELEASE_TAG_PATH = Regex("/releases/tag/([^/?#]+)")

    /**
     * 检测只求「问一下」：起连/整次都用短超时，开屏静默场景与手动场景都不该卡很久。
     * 底座复用 [com.huelpocket.app.core.net.HttpClients.base]：共享一个 Dispatcher 线程池与
     * ConnectionPool，不再为「查一次更新」单养一个 client。
     */
    private val http = com.huelpocket.app.core.net.HttpClients.base.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private val noRedirectHttp = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedEtag: String? = null

    @Volatile
    private var cachedRelease: AppRelease? = null

    internal fun parseReleaseJson(rawBody: String): AppRelease? = runCatching {
        val root = json.parseToJsonElement(rawBody).jsonObject
        // 字段一律用安全转换：GitHub 在限流/异常时会回 {"message": "..."} 或字段为 JsonNull，
        // 直接 jsonPrimitive.content 会抛异常或吐出字面量 "null"
        val version = (root["tag_name"] as? JsonPrimitive)
            ?.contentOrNull?.trim().orEmpty()
        if (version.isBlank()) return@runCatching null
        val assets = (root["assets"] as? JsonArray) ?: JsonArray(emptyList())
        val apk = assets.mapNotNull { it as? kotlinx.serialization.json.JsonObject }
            .firstOrNull {
                (it["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    .endsWith(".apk", ignoreCase = true)
            }
        val notes = (root["body"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        AppRelease(
            version = version.removePrefix("v").removePrefix("V"),
            notes = notes,
            pageUrl = (root["html_url"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { AppUpdate.mirrorUrl(it) != null }
                ?: RELEASES_LATEST_PAGE_URL,
            downloadUrl = (apk?.get("browser_download_url") as? JsonPrimitive)
                ?.contentOrNull?.let { AppUpdate.mirrorUrl(it) },
            directMirrorUrl = AppUpdate.extractDirectMirrorUrl(notes),
        )
    }.getOrNull()?.takeIf { it.version.isNotBlank() }

    /**
     * 从 `releases/latest` 的 302 Location（如 `.../releases/tag/v0.18.2`）提取规范版本号。
     * 不消耗 GitHub API 60 次/小时匿名限流配额，用作主源被限流或抖动时的纯只读回退。
     */
    internal fun parseReleaseFromRedirectLocation(location: String?): AppRelease? {
        val raw = location?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val tag = RELEASE_TAG_PATH.find(raw)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val version = tag.removePrefix("v").removePrefix("V").trim()
        if (version.isEmpty() || !version.first().isDigit()) return null
        val pageUrl = AppUpdate.mirrorUrl(raw) ?: RELEASES_LATEST_PAGE_URL
        val apkUrl = "https://github.com/acdsh4869/HUELPocket/releases/download/$tag/app-release-$version.apk"
        return AppRelease(
            version = version,
            notes = "",
            pageUrl = pageUrl,
            downloadUrl = apkUrl,
            directMirrorUrl = null,
        )
    }

    private fun fetchViaApi(): AppRelease? = runCatching {
        val reqBuilder = Request.Builder()
            .url(RELEASES_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
        val etag = cachedEtag
        val cached = cachedRelease
        if (!etag.isNullOrBlank() && cached != null) {
            reqBuilder.header("If-None-Match", etag)
        }
        http.newCall(reqBuilder.build()).execute().use { response ->
            if (response.code == 304 && cached != null) {
                return@runCatching cached
            }
            if (!response.isSuccessful) return@runCatching null
            val parsed = parseReleaseJson(response.body?.string().orEmpty()) ?: return@runCatching null
            cachedEtag = response.header("ETag")
            cachedRelease = parsed
            parsed
        }
    }.getOrNull()

    private fun fetchViaLatestRedirect(): AppRelease? = runCatching {
        val request = Request.Builder()
            .url(RELEASES_LATEST_PAGE_URL)
            .head()
            .header("User-Agent", USER_AGENT)
            .build()
        noRedirectHttp.newCall(request).execute().use { response ->
            if (response.code !in 300..399) return@runCatching null
            parseReleaseFromRedirectLocation(response.header("Location"))
        }
    }.getOrNull()

    suspend fun latest(): AppRelease? = withContext(Dispatchers.IO) {
        fetchViaApi() ?: fetchViaLatestRedirect()
    }
}

/**
 * 检测更新的进程内状态中心：更多页入口、弹窗、dock 角标共享同一份。
 *
 *  · 开屏静默查一次（[checkSilently]，失败无声，红点不误报也不打扰）；
 *  · 手动查（[checkExplicit]）给弹窗完整的 Checking→Done/Failed 状态；
 *  · 「不再提醒」落在 UiPrefsStore（[setUpdateMutedVersion]），重启后依然生效。
 */
object UpdateCenter {

    private const val TAG = "UpdateCenter"

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "UpdateCenter coroutine uncaught exception", throwable)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    private val _release = MutableStateFlow<AppRelease?>(null)
    /** 最近一次成功拉到的远端 release；null = 还没查到过（不等于没有新版） */
    val release: StateFlow<AppRelease?> = _release

    /** 手动检查的阶段性状态，弹窗用来显示「正在检查 / 已是最新 / 暂不可达」 */
    sealed interface Phase {
        data object Idle : Phase
        data object Checking : Phase
        data object Done : Phase
        data object Failed : Phase
    }

    private val _phase = MutableStateFlow<Phase>(Phase.Idle)
    val phase: StateFlow<Phase> = _phase

    /** 请求序号：静默检查与手动检查可能并发，只允许「最后一次请求」写回结果 */
    private val requestSeq = java.util.concurrent.atomic.AtomicLong(0L)

    /** 上次发起更新检查的单调时钟（ms），供切前台冷却重查防频控 */
    private val lastCheckedElapsedMs = java.util.concurrent.atomic.AtomicLong(0L)

    /** 被「不再提醒」的版本号；持久化在 UiPrefsStore，重启后依然生效 */
    val mutedVersion: StateFlow<String?> =
        AppGraph.uiPrefsStore.flow
            .map { it.updateMutedVersion }
            .catch { err ->
                Log.w(TAG, "读取忽略更新版本号失败", err)
                emit(null)
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** 静默检查：只改 [release]，失败保持原值（红点自然不误报） */
    fun checkSilently() {
        lastCheckedElapsedMs.set(android.os.SystemClock.elapsedRealtime())
        val seq = requestSeq.incrementAndGet()
        scope.launch {
            val result = AppReleaseClient.latest()
            if (result != null && requestSeq.get() == seq) {
                _release.value = result
            }
        }
    }

    /**
     * 切回前台时的冷却静默重查：距离上次检查超过 [minIntervalMs]（默认 2 小时）才重新检查一次，
     * 解决国产 ROM 长期后台保活不冷启动导致迟迟不亮新版本红点的问题。
     */
    fun checkSilentlyIfStale(minIntervalMs: Long = 2L * 3600_000L) {
        val now = android.os.SystemClock.elapsedRealtime()
        val last = lastCheckedElapsedMs.get()
        if (last == 0L || now - last >= minIntervalMs) {
            checkSilently()
        }
    }

    /**
     * 手动检查：完整走一遍 Checking → Done / Failed。
     * 瞬时网络抖动返回 null 时不抹掉此前已成功获取的 [_release]，避免刚升完最新版被误判成连不上网。
     */
    fun checkExplicit() {
        lastCheckedElapsedMs.set(android.os.SystemClock.elapsedRealtime())
        val seq = requestSeq.incrementAndGet()
        scope.launch {
            _phase.value = Phase.Checking
            val result = AppReleaseClient.latest()
            if (requestSeq.get() == seq) {
                if (result != null) {
                    _release.value = result
                    _phase.value = Phase.Done
                } else {
                    _phase.value = if (_release.value != null) Phase.Done else Phase.Failed
                }
            }
        }
    }

    suspend fun setUpdateMutedVersion(v: String?) {
        AppGraph.uiPrefsStore.setUpdateMutedVersion(v)
    }
}
