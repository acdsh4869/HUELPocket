package com.huelpocket.app.data.backup

import com.huelpocket.app.data.repo.FocusRepository
import com.huelpocket.app.domain.FocusBackupImportResult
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
 * - 断网/失败时静默置 `pendingUpload = true`，下次 App 切回前台调用 [syncOnForeground] 自动补传；
 * - 多设备场景：切回前台且距上次拉取 ≥ 5 分钟时，静默拉取云端备份做无损去重合并（只增不删）。
 */
class WebDavSyncManager(
    private val vault: WebDavSyncVault,
    private val client: WebDavSyncClient,
    private val focusRepositoryProvider: () -> FocusRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var debounceJob: Job? = null

    val state: StateFlow<WebDavConfig> = vault.state

    /** IO 线程预热加密配置，不阻塞主线程 */
    fun warmUp() {
        scope.launch { vault.load() }
    }

    /** 记录或标签变更后调用：已绑定且开启自动同步时，4 秒防抖静默上传 */
    fun scheduleAutoSync() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            val cfg = vault.load()
            if (!cfg.isConfigured || !cfg.autoSyncEnabled) return@launch
            vault.markPendingUpload(true)
            delay(AUTO_SYNC_DEBOUNCE_MS)
            performUploadInternal(cfg)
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

            // 若云端已有历史备份，先无损合并到本地再把完整并集传回，避免新设备覆盖旧云端记录
            var mergedHint = ""
            when (val pullRes = performPullInternal(enabledCfg, silent = true)) {
                is WebDavSyncClient.Result.Ok -> {
                    val r = pullRes.value
                    if (r.importedSessions > 0) {
                        mergedHint = "，已自动合并云端 ${r.importedSessions} 条历史记录"
                    }
                }
                is WebDavSyncClient.Result.Error -> {
                    // 404（首次绑定云端尚无文件）属正常情况，直接继续上传
                }
            }

            when (val upRes = performUploadInternal(vault.load())) {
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
        scope.launch {
            vault.load()
            vault.setAutoSyncEnabled(enabled)
            if (enabled && vault.state.value.pendingUpload) {
                performUploadInternal(vault.state.value)
            }
        }
    }

    fun unbind() {
        debounceJob?.cancel()
        scope.launch { vault.clear() }
    }

    private suspend fun performUploadInternal(cfg: WebDavConfig): WebDavSyncClient.Result<Int> =
        syncMutex.withLock {
            val json = runCatching {
                focusRepositoryProvider().exportBackupJson()
            }.getOrElse { err ->
                return@withLock WebDavSyncClient.Result.Error("导出本地记录失败：${err.message ?: "未知错误"}")
            }
            when (val res = client.uploadBackup(cfg, json)) {
                is WebDavSyncClient.Result.Ok -> {
                    vault.markSynced(System.currentTimeMillis())
                    res
                }
                is WebDavSyncClient.Result.Error -> {
                    vault.markPendingUpload(true)
                    res
                }
            }
        }

    private suspend fun performPullInternal(
        cfg: WebDavConfig,
        silent: Boolean,
    ): WebDavSyncClient.Result<FocusBackupImportResult> = syncMutex.withLock {
        when (val res = client.downloadBackup(cfg)) {
            is WebDavSyncClient.Result.Error -> res
            is WebDavSyncClient.Result.Ok -> {
                val imported = runCatching {
                    focusRepositoryProvider().importBackupJson(res.value)
                }.getOrElse { err ->
                    return@withLock WebDavSyncClient.Result.Error("云端备份格式异常：${err.message ?: "未知错误"}")
                }
                val now = System.currentTimeMillis()
                vault.markPulled(now)
                if (!silent) {
                    vault.markSynced(now)
                }
                WebDavSyncClient.Result.Ok(imported)
            }
        }
    }

    private companion object {
        const val AUTO_SYNC_DEBOUNCE_MS = 4_000L
        const val FOREGROUND_PULL_INTERVAL_MS = 5 * 60 * 1000L
    }
}
