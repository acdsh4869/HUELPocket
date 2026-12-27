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

/**
 * 协调自动静默云同步与手动一键上传/恢复。
 *
 * - 任意专注记录/标签变更时调用 [scheduleAutoSync]，内部防抖 2.5 秒合并为一次加密上传；
 * - 若离线或失败，标记 `pendingUpload = true`，下次打开 App 或下次记录变更时自动补传；
 * - 绝不阻塞专注流程，也不弹打扰式错误提示。
 */
class CloudSyncManager(
    private val vault: CloudSyncVault,
    private val client: CloudSyncClient,
    private val focusRepositoryProvider: () -> FocusRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var debounceJob: Job? = null

    val state: StateFlow<CloudSyncConfig> = vault.state

    /** 记录或标签发生变更后调用：已开启云同步时防抖静默上传（全程 IO 线程，不阻塞主线程） */
    fun scheduleAutoSync() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            val cfg = vault.load()
            if (!cfg.isEnabled) return@launch
            vault.markPendingUpload(true)
            delay(AUTO_SYNC_DEBOUNCE_MS)
            performUploadInternal(cfg.recoveryCode)
        }
    }

    /** App 回到前台或打开备份页时调用：IO 线程预热加密配置，若有待补传记录则后台静默补传 */
    fun syncIfPending() {
        scope.launch {
            val cfg = vault.load()
            if (!cfg.isEnabled || !cfg.pendingUpload) return@launch
            performUploadInternal(cfg.recoveryCode)
        }
    }

    /** 一键开启自动云同步：生成新恢复码并立刻上传当前全部本地记录 */
    suspend fun enableNewSync(): Pair<String, CloudSyncClient.Result<CloudSyncClient.UploadAck>> {
        val newCode = CloudSyncCrypto.generateRecoveryCode()
        vault.enable(newCode, syncedAt = 0L, pendingUpload = true)
        val res = performUploadInternal(newCode)
        return newCode to res
    }

    /** 手动立即上传 */
    suspend fun uploadNow(): CloudSyncClient.Result<CloudSyncClient.UploadAck> {
        val cfg = vault.load()
        if (!cfg.isEnabled) {
            return CloudSyncClient.Result.Error("尚未开启自动云同步")
        }
        return performUploadInternal(cfg.recoveryCode)
    }

    /**
     * 使用指定恢复码从云端无损合并恢复，并自动绑定开启该恢复码的自动同步。
     */
    suspend fun restoreAndBind(rawCode: String): CloudSyncClient.Result<FocusBackupImportResult> =
        syncMutex.withLock {
            val normalized = CloudSyncCrypto.normalizeRecoveryCode(rawCode)
                ?: return@withLock CloudSyncClient.Result.Error("恢复码格式不正确，请粘贴完整的 HP-XXXX-... 恢复码")
            val formatted = CloudSyncCrypto.formatRecoveryCode(normalized)

            when (val res = client.download(formatted)) {
                is CloudSyncClient.Result.Error -> res
                is CloudSyncClient.Result.Ok -> {
                    val importResult = runCatching {
                        focusRepositoryProvider().importBackupJson(res.value.plaintextJson)
                    }.getOrElse { err ->
                        return@withLock CloudSyncClient.Result.Error("恢复失败：${err.message ?: "云端备份格式异常"}")
                    }
                    val now = System.currentTimeMillis()
                    vault.enable(formatted, syncedAt = now, pendingUpload = false)
                    CloudSyncClient.Result.Ok(importResult)
                }
            }
        }

    /** 关闭自动云同步（仅清除本机绑定，不删除本机学习记录） */
    fun disableSync() {
        debounceJob?.cancel()
        vault.disable()
    }

    private suspend fun performUploadInternal(
        recoveryCode: String,
    ): CloudSyncClient.Result<CloudSyncClient.UploadAck> = syncMutex.withLock {
        val json = runCatching {
            focusRepositoryProvider().exportBackupJson()
        }.getOrElse { err ->
            return@withLock CloudSyncClient.Result.Error("导出本地记录失败：${err.message ?: "未知错误"}")
        }
        when (val res = client.upload(recoveryCode, json)) {
            is CloudSyncClient.Result.Ok -> {
                val syncedAt = res.value.serverUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                vault.markSynced(syncedAt)
                res
            }
            is CloudSyncClient.Result.Error -> {
                vault.markPendingUpload(true)
                res
            }
        }
    }

    private companion object {
        const val AUTO_SYNC_DEBOUNCE_MS = 2_500L
    }
}
