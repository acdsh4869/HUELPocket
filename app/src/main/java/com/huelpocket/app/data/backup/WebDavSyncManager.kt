package com.huelpocket.app.data.backup

import android.util.Log
import com.huelpocket.app.data.repo.FocusRepository
import com.huelpocket.app.domain.FocusBackupImportResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 标准 WebDAV 全自动同步调度器：
 * - 本地记录/标签变更时调用 [scheduleAutoSync]，在 IO 线程防抖 4 秒合并为一次静默上传（适配坚果云频率限制）；
 * - 上传前始终先拉取并无损合并云端备份，并携带 ETag (`If-Match`) 条件写入（遇 HTTP 412 冲突自动重走一次 Pull→Merge→Put），
 *   绝不在非 404 错误时盲目覆盖多设备较新数据；
 * - 断网/失败时静默置 `pendingUpload = true`，下次 App 切回前台调用 [syncOnForeground] 自动补传；
 * - 多设备场景：切回前台且距上次拉取 ≥ 5 分钟时，静默拉取云端备份做无损去重合并（只增不删）。
 */
class WebDavSyncManager(
    private val vault: WebDavSyncVault,
    private val client: WebDavSyncClient,
    private val focusRepositoryProvider: () -> FocusRepository,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "WebDAV sync coroutine uncaught exception", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val syncMutex = Mutex()
    private val debounceLock = Any()
    private var debounceJob: Job? = null

    val state: StateFlow<WebDavConfig> = vault.state

    private data class PullMergeOutcome(
        val imported: FocusBackupImportResult,
        val etag: String?,
    )

    private fun cancelDebounceJob() {
        synchronized(debounceLock) {
            debounceJob?.cancel()
            debounceJob = null
        }
    }

    /** IO 线程预热加密配置，不阻塞主线程 */
    fun warmUp() {
        scope.launch { vault.load() }
    }

    /** 记录或标签变更后调用：已绑定且开启自动同步时，4 秒防抖静默上传 */
    fun scheduleAutoSync() {
        synchronized(debounceLock) {
            debounceJob?.cancel()
            debounceJob = scope.launch {
                val cfg = vault.load()
                if (!cfg.isConfigured || !cfg.autoSyncEnabled) return@launch
                vault.markPendingUpload(true)
                delay(AUTO_SYNC_DEBOUNCE_MS)
                val latestCfg = vault.load()
                if (!latestCfg.isConfigured || !latestCfg.autoSyncEnabled) return@launch
                performUploadInternal(latestCfg)
            }
        }
    }

    /**
     * App 切回前台时调用（全程 IO 线程）：
     * 1. 若有断网欠传，立刻静默补传；
     * 2. 否则若距上次拉取 ≥ 5 分钟，静默拉取云端并无损合并（支持多设备自动同步）。
     */
    fun syncOnForeground() {
        scope.launch {
            val cfg = vault.load()
            if (!cfg.isConfigured || !cfg.autoSyncEnabled) return@launch
            if (cfg.pendingUpload) {
                performUploadInternal(cfg)
                return@launch
            }
            val now = System.currentTimeMillis()
            if (now - cfg.lastPullAt >= FOREGROUND_PULL_INTERVAL_MS) {
                performPullInternal(cfg, silent = true)
            }
        }
    }

    /** 验证连接、保存配置、开启自动同步，并立刻执行一次无损合并 + 上传 */
    suspend fun testSaveAndSync(candidate: WebDavConfig): WebDavSyncClient.Result<String> =
        withContext(Dispatchers.IO) {
            when (val testRes = client.testConnection(candidate)) {
                is WebDavSyncClient.Result.Error -> return@withContext testRes
                is WebDavSyncClient.Result.Ok -> Unit
            }

            val enabledCfg = candidate.copy(autoSyncEnabled = true)
            vault.save(enabledCfg)

            syncMutex.withLock {
                // 若云端已有历史备份，必须先成功拉取并无损合并，或明确确认 404（首次上传）；
                // 任何非 404 拉取失败（5xx/超时/鉴权/JSON 损坏）严禁覆盖上传。
                var mergedHint = ""
                val initialEtag: String? = when (val pullRes = pullAndMergeLocked(enabledCfg, silent = true)) {
                    is WebDavSyncClient.Result.Ok -> {
                        val r = pullRes.value.imported
                        if (r.importedSessions > 0) {
                            mergedHint = "，已自动合并云端 ${r.importedSessions} 条历史记录"
                        }
                        pullRes.value.etag
                    }
                    is WebDavSyncClient.Result.Error -> {
                        if (pullRes.httpCode != 404) {
                            vault.markPendingUpload(true)
                            return@withLock WebDavSyncClient.Result.Error(
                                "配置已保存，但拉取云端备份失败，已中止上传以防覆盖云端数据：${pullRes.message}",
                                pullRes.httpCode,
                            )
                        }
                        // 404（首次绑定云端尚无文件）属正常情况，无 ETag 直接继续首次上传
                        null
                    }
                }

                when (val upRes = uploadAfterPullLocked(vault.load(), initialEtag)) {
                    is WebDavSyncClient.Result.Ok -> {
                        val kb = (upRes.value / 1024.0).coerceAtLeast(0.1)
                        WebDavSyncClient.Result.Ok(
                            "连接验证通过并已开启自动同步$mergedHint（本次已备份约 %.1f KB）".format(kb),
                        )
                    }
                    is WebDavSyncClient.Result.Error -> {
                        WebDavSyncClient.Result.Ok(
                            "连接验证通过并已保存配置（首次上传待补传：${upRes.message}）",
                        )
                    }
                }
            }
        }

    /** 手动立即上传 */
    suspend fun uploadNow(): WebDavSyncClient.Result<Int> = withContext(Dispatchers.IO) {
        val cfg = vault.load()
        if (!cfg.isConfigured) {
            return@withContext WebDavSyncClient.Result.Error("尚未配置 WebDAV 账号")
        }
        performUploadInternal(cfg)
    }

    /** 手动从云端拉取并无损合并 */
    suspend fun restoreNow(): WebDavSyncClient.Result<FocusBackupImportResult> =
        withContext(Dispatchers.IO) {
            val cfg = vault.load()
            if (!cfg.isConfigured) {
                return@withContext WebDavSyncClient.Result.Error("尚未配置 WebDAV 账号")
            }
            performPullInternal(cfg, silent = false)
        }

    fun setAutoSyncEnabled(enabled: Boolean) {
        if (!enabled) {
            cancelDebounceJob()
        }
        scope.launch {
            vault.load()
            vault.setAutoSyncEnabled(enabled)
            if (enabled) {
                val latest = vault.load()
                if (latest.isConfigured && latest.autoSyncEnabled && latest.pendingUpload) {
                    performUploadInternal(latest)
                }
            }
        }
    }

    fun unbind() {
        cancelDebounceJob()
        scope.launch { vault.clear() }
    }

    /** 兼容别名：断开并清除本机 WebDAV 配置 */
    fun disconnect() {
        unbind()
    }

    private suspend fun performUploadInternal(cfg: WebDavConfig): WebDavSyncClient.Result<Int> =
        syncMutex.withLock {
            // 上传前必须先 Pull→Merge：404 视为首次上传（无 ETag），其他错误一律中止上传并保留 pendingUpload
            val initialEtag: String? = when (val pullRes = pullAndMergeLocked(cfg, silent = true)) {
                is WebDavSyncClient.Result.Ok -> pullRes.value.etag
                is WebDavSyncClient.Result.Error -> {
                    if (pullRes.httpCode == 404) {
                        null
                    } else {
                        vault.markPendingUpload(true)
                        return@withLock pullRes
                    }
                }
            }
            uploadAfterPullLocked(cfg, initialEtag)
        }

    /**
     * 在已持有 [syncMutex] 且完成一次拉取合并的前提下导出并条件上传；
     * 若服务端返回 HTTP 412（Precondition Failed，云端被其他设备并发更新），重试一次 Pull→Merge→Put。
     */
    private suspend fun uploadAfterPullLocked(
        cfg: WebDavConfig,
        initialEtag: String?,
    ): WebDavSyncClient.Result<Int> {
        var currentEtag = initialEtag
        for (attempt in 1..2) {
            val json = try {
                focusRepositoryProvider().exportBackupJson()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                vault.markPendingUpload(true)
                return WebDavSyncClient.Result.Error("导出本地记录失败：${err.message ?: "未知错误"}")
            }

            when (val res = client.uploadBackup(cfg, json, ifMatchEtag = currentEtag)) {
                is WebDavSyncClient.Result.Ok -> {
                    vault.markSynced(System.currentTimeMillis())
                    return res
                }
                is WebDavSyncClient.Result.Error -> {
                    if (res.httpCode == 412 && attempt == 1) {
                        // 并发冲突：重新 Pull → Merge，携带最新 ETag 再 PUT 一次
                        currentEtag = when (val retryPull = pullAndMergeLocked(cfg, silent = true)) {
                            is WebDavSyncClient.Result.Ok -> retryPull.value.etag
                            is WebDavSyncClient.Result.Error -> {
                                if (retryPull.httpCode == 404) {
                                    null
                                } else {
                                    vault.markPendingUpload(true)
                                    return retryPull
                                }
                            }
                        }
                        continue
                    }
                    vault.markPendingUpload(true)
                    return res
                }
            }
        }
        vault.markPendingUpload(true)
        return WebDavSyncClient.Result.Error("上传冲突，请稍后重试", 412)
    }

    private suspend fun performPullInternal(
        cfg: WebDavConfig,
        silent: Boolean,
    ): WebDavSyncClient.Result<FocusBackupImportResult> = syncMutex.withLock {
        when (val res = pullAndMergeLocked(cfg, silent = silent)) {
            is WebDavSyncClient.Result.Ok -> WebDavSyncClient.Result.Ok(res.value.imported)
            is WebDavSyncClient.Result.Error -> res
        }
    }

    /** 需在持有 [syncMutex] 时调用 */
    private suspend fun pullAndMergeLocked(
        cfg: WebDavConfig,
        silent: Boolean,
    ): WebDavSyncClient.Result<PullMergeOutcome> {
        return when (val res = client.downloadBackupWithMeta(cfg)) {
            is WebDavSyncClient.Result.Error -> res
            is WebDavSyncClient.Result.Ok -> {
                val imported = try {
                    focusRepositoryProvider().importBackupJson(res.value.json)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    return WebDavSyncClient.Result.Error("云端备份格式异常：${err.message ?: "未知错误"}")
                }
                val now = System.currentTimeMillis()
                vault.markPulled(now)
                if (!silent) {
                    vault.markSynced(now)
                }
                WebDavSyncClient.Result.Ok(
                    PullMergeOutcome(
                        imported = imported,
                        etag = res.value.etag,
                    ),
                )
            }
        }
    }

    private companion object {
        const val TAG = "WebDavSyncManager"
        const val AUTO_SYNC_DEBOUNCE_MS = 4_000L
        const val FOREGROUND_PULL_INTERVAL_MS = 5 * 60 * 1000L
    }
}
