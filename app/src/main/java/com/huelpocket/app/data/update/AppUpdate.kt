package com.huelpocket.app.data.update

import android.content.Context
import com.huelpocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
 * 蓝奏云「固定文件夹」分享地址 —— 只做国内下载镜像。
 *
 * 发布约定（每次真正发版都要走完这两步）：
 *  1. `versionCode` +1、更新 `versionName`，发 GitHub Release 并附上 APK —— **提醒与否只由它决定**；
 *  2. 把**同一个 APK**（文件名带版本号）上传到上面这个蓝奏云固定文件夹，旧包及时移除或明确区分
 *     —— 它只决定**镜像下载到哪里**。
 *
 * 因为上传目标是同一个文件夹而不是某个文件，只要分享链接不变，App 一行都不用改；
 * 换文件夹才会换链接（换链接才需要改这里）。
 *
 * 该文件夹带访问密码：口令只写进 GitHub Release 的更新说明（弹窗会显示 notes），不进代码也不进文档。
 *
 * 刻意留空或写成非法地址 = 不显示蓝奏云按钮，GitHub 下载照常。
 * 检测版本永远只问 GitHub Releases：单独替换蓝奏云里的 APK 不会让 App 提醒。
 */
const val LANZOU_MIRROR_URL = "https://huelpocket.lanzoue.com/b01i5ze71i"

/**
 * 一次可用的「新版本」信息。字段全部来自 GitHub Releases 的 latest 接口：
 *
 *  · [version] —— tag 去掉 v/V 前缀后的主版本（与本地 versionName 同口径比较）；
 *  · [notes]   —— release body，就是发布时写的更新说明；
 *  · [pageUrl] —— release 页（浏览器兜底入口）；
 *  · [downloadUrl] —— assets 里第一个 .apk 的直链（走 GitHub 的 CDN，校园网直连不保证）。
 */
data class AppRelease(
    val version: String,
    val notes: String,
    val pageUrl: String,
    val downloadUrl: String?,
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
     * 镜像地址是否可用：非空、http/https、有 host 才算配置好了，否则一律当「没配置」。
     * 非法地址不抛异常、不进弹窗 —— 顶多少一个按钮，GitHub 下载不受影响。
     */
    fun mirrorUrl(raw: String = LANZOU_MIRROR_URL): String? =
        raw.trim().takeIf { url ->
            runCatching {
                val u = URI(url)
                (u.scheme == "http" || u.scheme == "https") && !u.host.isNullOrEmpty()
            }.getOrDefault(false)
        }
}

/** GitHub Releases 的只读拉取。公开仓不需要 token；访问 `api.github.com` 即可，`github.com` 被校园网拦也不影响检测。 */
object AppReleaseClient {

    private const val RELEASES_URL =
        "https://api.github.com/repos/acdsh4869/HUELPocket/releases/latest"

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

    private val json = Json { ignoreUnknownKeys = true }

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
        AppRelease(
            version = version.removePrefix("v").removePrefix("V"),
            notes = (root["body"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            pageUrl = (root["html_url"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { AppUpdate.mirrorUrl(it) != null }
                ?: "https://github.com/acdsh4869/HUELPocket/releases/latest",
            downloadUrl = (apk?.get("browser_download_url") as? JsonPrimitive)
                ?.contentOrNull?.let { AppUpdate.mirrorUrl(it) },
        )
    }.getOrNull()?.takeIf { it.version.isNotBlank() }

    suspend fun latest(): AppRelease? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(RELEASES_URL)
                .header("Accept", "application/vnd.github+json")
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                parseReleaseJson(response.body?.string().orEmpty())
            }
        }.getOrNull()
    }
}

/**
 * 检测更新的进程内状态中心：更多页入口、弹窗、dock 角标共享同一份。
 *
 *  · 开屏静默查一次（[checkSilently]，失败无声，红点不误报也不打扰）；
 *  · 手动查（[checkExplicit]）给弹窗完整的 Checking→结论 状态；
 *  · 「不再提醒」落在 UiPrefsStore（[setUpdateMutedVersion]），重启后依然生效。
 */
object UpdateCenter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _release = MutableStateFlow<AppRelease?>(null)
    /** 最近一次成功拉到的远端 release；null = 还没查到过（不等于没有新版） */
    val release: StateFlow<AppRelease?> = _release

    /** 手动检查的阶段性状态，弹窗用来显示「正在检查 / 已是最新 / 网络不通」 */
    sealed interface Phase {
        data object Idle : Phase
        data object Checking : Phase
        data object Done : Phase
    }

    private val _phase = MutableStateFlow<Phase>(Phase.Idle)
    val phase: StateFlow<Phase> = _phase

    /** 请求序号：静默检查与手动检查可能并发，只允许「最后一次请求」写回结果 */
    private val requestSeq = java.util.concurrent.atomic.AtomicLong(0L)

    /** 被「不再提醒」的版本号；持久化在 UiPrefsStore，重启后依然生效 */
    val mutedVersion: StateFlow<String?> =
        AppGraph.uiPrefsStore.flow
            .map { it.updateMutedVersion }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** 静默检查：只改 [release]，失败保持 null（红点自然不亮） */
    fun checkSilently() {
        val seq = requestSeq.incrementAndGet()
        scope.launch {
            val result = AppReleaseClient.latest()
            // 只有「最新一次请求」且确实拉到数据时才覆盖：
            // 否则网络抖动的 null 会抹掉已经发现的新版本，或把手动检查的结果盖成 null
            if (result != null && requestSeq.get() == seq) _release.value = result
        }
    }

    /** 手动检查：完整走一遍 Checking → Done，结论状态由 phase + release 表达 */
    fun checkExplicit() {
        val seq = requestSeq.incrementAndGet()
        scope.launch {
            _phase.value = Phase.Checking
            val result = AppReleaseClient.latest()
            // release 只由「最后一次请求」写：旧请求的 null 不能把新结果抹掉；
            // 但 phase 必须收尾，否则弹窗会永远停在「正在检查」
            if (requestSeq.get() == seq) _release.value = result
            _phase.value = Phase.Done
        }
    }

    suspend fun setUpdateMutedVersion(v: String?) {
        AppGraph.uiPrefsStore.setUpdateMutedVersion(v)
    }
}
