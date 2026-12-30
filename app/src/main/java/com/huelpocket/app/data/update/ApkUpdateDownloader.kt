package com.huelpocket.app.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.huelpocket.app.core.net.HttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** 单包下载大小上限（80 MB）：防上游异常或错误大文件撑爆 cacheDir */
internal const val MAX_UPDATE_APK_BYTES: Long = 80L * 1024L * 1024L

private const val MAX_REDIRECT_HOPS = 6
private const val UPDATES_SUBDIR = "updates"
private const val PROGRESS_EMIT_INTERVAL_MS = 80L
private const val DOWNLOAD_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36"

private val XIAOFEIJI_DOWNLOAD_HOST =
    Regex("^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:feejii\\.com|feijix\\.com|feijipan\\.com)$")
private val XIAOFEIJI_BLOCKED_PREFIX = Regex("^(?:www|share|api)\\.")
private val GITHUB_DOWNLOAD_HOST =
    Regex("^(?:github\\.com|(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+githubusercontent\\.com)$")
private val SAFE_VERSION_CHARS = Regex("[^A-Za-z0-9._-]")

internal data class ApkCandidateSource(
    val url: String,
    val label: String,
)

/**
 * 校验每一跳下载地址是否处于受信任白名单内（纯函数，可单测）。
 *
 * 允许：
 *  - `https://huelpocket-dl.pages.dev`（自建 Cloudflare Pages 直链入口）；
 *  - 小飞机官方下载子域（`*.feejii.com` / `*.feijix.com` / `*.feijipan.com`，排除 `www`/`share`/`api`）；
 *  - GitHub 官方附件与对象存储域（`github.com` / `*.githubusercontent.com`）。
 *
 * 严格拒绝明文 `http://`、非默认端口、`user@host` 混淆以及任何第三方域名重定向。
 */
internal fun isAllowedApkDownloadUrl(
    rawUrl: String?,
    directMirrorHost: String = DIRECT_MIRROR_HOST,
): Boolean {
    val trimmed = rawUrl?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.length > 2048) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.userInfo != null || uri.port != -1) return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    val mirror = directMirrorHost.trim().lowercase(Locale.ROOT)
    if (mirror.isNotEmpty() && host == mirror) return true
    if (XIAOFEIJI_DOWNLOAD_HOST.matches(host) && !XIAOFEIJI_BLOCKED_PREFIX.containsMatchIn(host)) {
        return true
    }
    return GITHUB_DOWNLOAD_HOST.matches(host)
}

/**
 * 按优先级构造候选 APK 下载源：优先国内高速直链，其次 GitHub Release APK 附件。
 */
internal fun buildApkCandidateSources(release: AppRelease): List<ApkCandidateSource> {
    val result = ArrayList<ApkCandidateSource>(2)
    release.directMirrorUrl?.takeIf { isAllowedApkDownloadUrl(it) }?.let {
        result += ApkCandidateSource(url = it, label = "国内高速直链")
    }
    release.downloadUrl?.takeIf { isAllowedApkDownloadUrl(it) }?.let {
        result += ApkCandidateSource(url = it, label = "备用通道")
    }
    return result
}

/** 把版本号清洗为安全的本地 APK 文件名，彻底杜绝路径穿越字符。 */
internal fun sanitizeApkFileName(version: String): String {
    val cleaned = version.trim()
        .removePrefix("v")
        .removePrefix("V")
        .replace(SAFE_VERSION_CHARS, "_")
        .trim('_')
        .take(32)
        .ifEmpty { "latest" }
    return "huelpocket-v$cleaned.apk"
}

/** 计算下载进度（0f..1f）；未知总字节数（<=0）时返回 null（交由 UI 展示不定态动效）。 */
internal fun computeDownloadProgress(downloadedBytes: Long, totalBytes: Long): Float? {
    if (totalBytes <= 0L) return null
    return (downloadedBytes.coerceAtLeast(0L).toDouble() / totalBytes.toDouble())
        .toFloat()
        .coerceIn(0f, 1f)
}

/** 字节数友好格式化（如 `11.8 MB`、`640 KB`）。 */
internal fun formatByteSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val mb = safe / (1024.0 * 1024.0)
    if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb)
    val kb = safe / 1024.0
    if (kb >= 1.0) return String.format(Locale.US, "%.0f KB", kb)
    return "$safe B"
}

/** 实时速率友好格式化（如 `4.2 MB/s`、`680 KB/s`）。 */
internal fun formatTransferSpeed(bytesPerSec: Double): String {
    if (!bytesPerSec.isFinite() || bytesPerSec <= 1.0) return ""
    val mb = bytesPerSec / (1024.0 * 1024.0)
    if (mb >= 1.0) return String.format(Locale.US, "%.1f MB/s", mb)
    val kb = bytesPerSec / 1024.0
    return String.format(Locale.US, "%.0f KB/s", kb.coerceAtLeast(1.0))
}

/** 校验 ZIP/APK 魔数（`PK\x03\x04`），第一时间拦截误把 HTML 报错页当 APK 落盘的情况。 */
internal fun isValidZipApkHeader(headerBytes: ByteArray): Boolean =
    headerBytes.size >= 4 &&
        headerBytes[0] == 0x50.toByte() &&
        headerBytes[1] == 0x4B.toByte() &&
        headerBytes[2] == 0x03.toByte() &&
        headerBytes[3] == 0x04.toByte()

/**
 * 校验解析出的 APK 包名与版本号是否合法（纯函数，可单测）。
 * @return 合法返回 null，不合法返回面向用户的中文说明。
 */
internal fun validateApkArchiveMetadata(
    archivePackageName: String?,
    archiveVersionCode: Long,
    currentPackageName: String,
    currentVersionCode: Long,
): String? {
    if (archivePackageName.isNullOrBlank()) {
        return "安装包解析失败，文件可能已损坏，请稍后重试"
    }
    if (archivePackageName != currentPackageName) {
        return "安装包标识校验不通过（非本应用），已拒绝安装"
    }
    if (archiveVersionCode < currentVersionCode) {
        return "下载到的安装包版本低于当前版本，已取消安装"
    }
    return null
}

/**
 * 应用内 APK 流式下载、安全校验与系统安装器拉起中心。
 *
 * - 复用 [HttpClients.base] 共享连接池，手动逐跳校验 3xx 重定向域名白名单；
 * - 进程级单例持有下载状态与协程：用户临时关掉更新弹窗再打开，进度无缝衔接不断流；
 * - 下载落盘在 `cacheDir/updates/`（经 `FileProvider` 仅向系统安装器授予临时只读 URI），
 *   并在冷启动时自动清理历史安装包。
 */
object ApkUpdateDownloader {

    sealed interface State {
        data object Idle : State

        data class Downloading(
            val version: String,
            val downloadedBytes: Long,
            val totalBytes: Long,
            val bytesPerSec: Double,
            val sourceLabel: String,
        ) : State {
            val progress: Float? get() = computeDownloadProgress(downloadedBytes, totalBytes)
        }

        data class Verifying(
            val version: String,
            val totalBytes: Long,
        ) : State

        data class Ready(
            val version: String,
            val file: File,
            val fileSize: Long,
        ) : State

        data class Error(
            val version: String,
            val message: String,
        ) : State
    }

    private const val TAG = "ApkUpdateDownloader"

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "ApkUpdateDownloader coroutine uncaught exception", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val http by lazy {
        HttpClients.base.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** 串行化 updates/ 目录的下载、取消收尾与旧包清理，避免误删活跃 .part 文件 */
    private val lifecycleMutex = Mutex()
    private val lock = Any()
    private var activeJob: Job? = null
    private var activeVersion: String? = null
    private var generation: Long = 0L

    private fun isCurrentGeneration(gen: Long): Boolean = synchronized(lock) { generation == gen }

    private fun emitIfCurrent(gen: Long, next: State) {
        synchronized(lock) {
            if (generation == gen) {
                _state.value = next
            }
        }
    }

    /**
     * 开始下载 [release] 对应的 APK（优先国内高速直链，失败自动回退 GitHub 附件）。
     * 若本机缓存里已有同版本且通过校验的 APK，直接进入 [State.Ready]。
     */
    fun startDownload(context: Context, release: AppRelease) {
        val appContext = context.applicationContext
        val sources = buildApkCandidateSources(release)
        if (sources.isEmpty()) {
            synchronized(lock) {
                if (activeJob?.isActive != true) {
                    _state.value = State.Error(release.version, "当前版本暂无可直连的安装包地址，请稍后重试")
                }
            }
            return
        }

        val previousJob: Job?
        val myGen: Long
        synchronized(lock) {
            val cur = _state.value
            if (activeJob?.isActive == true &&
                activeVersion == release.version &&
                (cur is State.Downloading || cur is State.Verifying)
            ) {
                return
            }
            previousJob = activeJob
            myGen = ++generation
            activeVersion = release.version
            _state.value = State.Downloading(
                version = release.version,
                downloadedBytes = 0L,
                totalBytes = -1L,
                bytesPerSec = 0.0,
                sourceLabel = sources.first().label,
            )
            previousJob?.cancel()
            activeJob = scope.launch {
                try {
                    // 等待旧任务彻底退出（含取消 OkHttp 与清理其 .part）后再持目录锁启动新下载
                    previousJob?.join()
                    lifecycleMutex.withLock {
                        if (!isActive || !isCurrentGeneration(myGen)) return@withLock
                        runDownloadPipeline(appContext, release.version, sources, myGen)
                    }
                } finally {
                    synchronized(lock) {
                        if (generation == myGen) {
                            activeJob = null
                            activeVersion = null
                        }
                    }
                }
            }
        }
    }

    /** 主动取消下载并删除未完成的临时 `.part` 文件。 */
    fun cancel() {
        val jobToCancel: Job?
        synchronized(lock) {
            generation++
            jobToCancel = activeJob
            activeJob = null
            activeVersion = null
            _state.value = State.Idle
        }
        jobToCancel?.cancel()
    }

    /** 若当前处于非进行态（Error / 其他版本残留），重置回 Idle。 */
    fun clearErrorIfAny() {
        synchronized(lock) {
            if (_state.value is State.Error) {
                _state.value = State.Idle
            }
        }
    }

    /** 检查是否已获得「安装未知应用」系统权限（Android 8.0+）。 */
    fun canRequestPackageInstalls(context: Context): Boolean =
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    /** 打开当前应用的「安装未知应用」系统设置页。 */
    fun openInstallPermissionSettings(context: Context): Boolean =
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)

    /**
     * 通过 `FileProvider` 安全拉起系统安装确认窗。
     * @return 是否成功启动安装界面（失败不崩溃）。
     */
    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (!apkFile.isFile || apkFile.length() <= 0L) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * 冷启动清理历史遗留的更新安装包，避免长期占用手机空间。
     * 正在下载或刚就绪待安装的包不会被误删。
     */
    fun cleanupOldApks(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            lifecycleMutex.withLock {
                val skipCleanup = synchronized(lock) {
                    activeJob?.isActive == true ||
                        _state.value is State.Downloading ||
                        _state.value is State.Verifying ||
                        _state.value is State.Ready
                }
                if (skipCleanup) return@withLock
                runCatching {
                    val dir = File(appContext.cacheDir, UPDATES_SUBDIR)
                    if (dir.isDirectory) {
                        dir.listFiles()?.forEach { runCatching { it.delete() } }
                    }
                }
            }
        }
    }

    private suspend fun runDownloadPipeline(
        appContext: Context,
        version: String,
        sources: List<ApkCandidateSource>,
        gen: Long,
    ) {
        val dir = File(appContext.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }
        val targetFile = File(dir, sanitizeApkFileName(version))
        val partFile = File(dir, "${targetFile.name}.part")

        // 命中本机已校验好的同版本 APK → 秒切可安装，不重复耗流量
        if (targetFile.isFile && targetFile.length() > 0L && verifyApkFile(appContext, targetFile) == null) {
            if (coroutineContext.isActive && isCurrentGeneration(gen)) {
                emitIfCurrent(gen, State.Ready(version, targetFile, targetFile.length()))
            }
            return
        }

        var lastError = "下载失败，请检查网络后重试"
        for ((index, source) in sources.withIndex()) {
            if (!coroutineContext.isActive || !isCurrentGeneration(gen)) return
            runCatching { partFile.delete() }
            try {
                emitIfCurrent(
                    gen,
                    State.Downloading(
                        version = version,
                        downloadedBytes = 0L,
                        totalBytes = -1L,
                        bytesPerSec = 0.0,
                        sourceLabel = source.label,
                    ),
                )
                val downloadedSize = downloadWithValidatedRedirects(
                    initialUrl = source.url,
                    sourceLabel = source.label,
                    version = version,
                    destFile = partFile,
                    gen = gen,
                )
                if (!coroutineContext.isActive || !isCurrentGeneration(gen)) {
                    throw CancellationException("下载已取消")
                }
                emitIfCurrent(gen, State.Verifying(version = version, totalBytes = downloadedSize))
                val verifyError = verifyApkFile(appContext, partFile)
                if (verifyError != null) {
                    runCatching { partFile.delete() }
                    lastError = verifyError
                    continue
                }
                if (!coroutineContext.isActive || !isCurrentGeneration(gen)) {
                    throw CancellationException("下载已取消")
                }
                if (targetFile.exists()) runCatching { targetFile.delete() }
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    runCatching { partFile.delete() }
                }
                // 顺手清掉其他旧版本残留
                dir.listFiles()?.forEach { f ->
                    if (f.name != targetFile.name) runCatching { f.delete() }
                }
                if (coroutineContext.isActive && isCurrentGeneration(gen)) {
                    emitIfCurrent(
                        gen,
                        State.Ready(
                            version = version,
                            file = targetFile,
                            fileSize = targetFile.length(),
                        ),
                    )
                }
                return
            } catch (ce: CancellationException) {
                runCatching { partFile.delete() }
                throw ce
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                lastError = t.message?.takeIf { it.isNotBlank() }
                    ?: if (index < sources.lastIndex) "主通道暂不可用，正在切换备用通道…" else "网络异常，请检查网络后重试"
            }
        }
        if (coroutineContext.isActive && isCurrentGeneration(gen)) {
            emitIfCurrent(gen, State.Error(version = version, message = lastError))
        }
    }

    private suspend fun downloadWithValidatedRedirects(
        initialUrl: String,
        sourceLabel: String,
        version: String,
        destFile: File,
        gen: Long,
    ): Long {
        var currentUrl = initialUrl
        var hops = 0
        while (true) {
            if (!coroutineContext.isActive || !isCurrentGeneration(gen)) {
                throw CancellationException("下载已取消")
            }
            if (!isAllowedApkDownloadUrl(currentUrl)) {
                throw IllegalStateException("下载地址不在安全白名单内，已拦截")
            }
            val request = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", DOWNLOAD_USER_AGENT)
                .header("Accept", "*/*")
                .build()
            val call = http.newCall(request)
            val response = executeCancellable(call)
            response.use { resp ->
                if (resp.code in setOf(301, 302, 303, 307, 308)) {
                    if (hops >= MAX_REDIRECT_HOPS) {
                        throw IllegalStateException("重定向次数过多，请稍后重试")
                    }
                    val loc = resp.header("Location")
                        ?: throw IllegalStateException("下载服务未返回跳转地址")
                    currentUrl = resp.request.url.resolve(loc)?.toString()
                        ?: throw IllegalStateException("下载跳转地址格式无效")
                    hops++
                    return@use
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("下载服务返回异常状态（HTTP ${resp.code}）")
                }
                val body = resp.body ?: throw IllegalStateException("下载响应体为空")
                val totalBytes = body.contentLength()
                if (totalBytes > MAX_UPDATE_APK_BYTES) {
                    throw IllegalStateException("安装包体积超出安全限制")
                }
                return streamBodyToFile(
                    body = body,
                    totalBytes = totalBytes,
                    version = version,
                    sourceLabel = sourceLabel,
                    destFile = destFile,
                    gen = gen,
                )
            }
        }
    }

    private suspend fun executeCancellable(call: Call): Response {
        val job = currentCoroutineContext()[Job]
        val handle = job?.invokeOnCompletion {
            if (it != null) runCatching { call.cancel() }
        }
        return try {
            call.execute()
        } finally {
            handle?.dispose()
        }
    }

    private suspend fun streamBodyToFile(
        body: okhttp3.ResponseBody,
        totalBytes: Long,
        version: String,
        sourceLabel: String,
        destFile: File,
        gen: Long,
    ): Long {
        var downloaded = 0L
        var lastEmitAt = System.nanoTime()
        var lastEmitBytes = 0L
        var smoothedSpeed = 0.0
        val buffer = ByteArray(16 * 1024)

        body.byteStream().use { input ->
            FileOutputStream(destFile).use { output ->
                while (true) {
                    if (!coroutineContext.isActive || !isCurrentGeneration(gen)) {
                        throw CancellationException("下载已取消")
                    }
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    downloaded += read
                    if (downloaded > MAX_UPDATE_APK_BYTES) {
                        throw IllegalStateException("安装包体积超出安全限制")
                    }
                    val now = System.nanoTime()
                    val elapsedMs = (now - lastEmitAt) / 1_000_000L
                    if (elapsedMs >= PROGRESS_EMIT_INTERVAL_MS) {
                        val deltaBytes = downloaded - lastEmitBytes
                        val instantSpeed = deltaBytes * 1000.0 / elapsedMs.coerceAtLeast(1L)
                        smoothedSpeed = if (smoothedSpeed <= 0.0) {
                            instantSpeed
                        } else {
                            smoothedSpeed * 0.65 + instantSpeed * 0.35
                        }
                        lastEmitAt = now
                        lastEmitBytes = downloaded
                        if (coroutineContext.isActive) {
                            emitIfCurrent(
                                gen,
                                State.Downloading(
                                    version = version,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    bytesPerSec = smoothedSpeed,
                                    sourceLabel = sourceLabel,
                                ),
                            )
                        }
                    }
                }
                output.fd.sync()
            }
        }
        if (totalBytes > 0L && downloaded != totalBytes) {
            throw IllegalStateException("下载连接意外中断，请点击重试")
        }
        if (downloaded <= 0L) {
            throw IllegalStateException("下载到的安装包为空，请重试")
        }
        if (coroutineContext.isActive) {
            emitIfCurrent(
                gen,
                State.Downloading(
                    version = version,
                    downloadedBytes = downloaded,
                    totalBytes = if (totalBytes > 0L) totalBytes else downloaded,
                    bytesPerSec = smoothedSpeed,
                    sourceLabel = sourceLabel,
                ),
            )
        }
        return downloaded
    }

    private fun verifyApkFile(appContext: Context, file: File): String? {
        val header = ByteArray(4)
        val read = runCatching {
            FileInputStream(file).use { it.read(header) }
        }.getOrDefault(0)
        if (read < 4 || !isValidZipApkHeader(header)) {
            return "下载到的文件不是有效 APK（可能遭遇网络拦截），请切换网络后重试"
        }
        val pm = appContext.packageManager
        val archiveInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, 0)
            }
        }.getOrNull()

        val currentVersionCode = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    appContext.packageName,
                    PackageManager.PackageInfoFlags.of(0L),
                ).longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(appContext.packageName, 0).longVersionCode
            }
        }.getOrDefault(0L)

        val archiveVersionCode = archiveInfo?.longVersionCode ?: 0L
        return validateApkArchiveMetadata(
            archivePackageName = archiveInfo?.packageName,
            archiveVersionCode = archiveVersionCode,
            currentPackageName = appContext.packageName,
            currentVersionCode = currentVersionCode,
        )
    }
}
