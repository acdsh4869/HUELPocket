package com.huelpocket.app.data.backup

import android.content.Context
import android.content.SharedPreferences
import com.huelpocket.app.core.crypto.EncryptedPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CloudSyncConfig(
    val recoveryCode: String = "",
    val autoSyncEnabled: Boolean = false,
    val lastSyncAt: Long = 0L,
    val pendingUpload: Boolean = false,
) {
    val isEnabled: Boolean get() = autoSyncEnabled && recoveryCode.isNotBlank()
}

/**
 * 端到端加密云同步配置仓库（仅保存在本机 EncryptedSharedPreferences）。
 */
class CloudSyncVault(context: Context) {

    private val appContext = context.applicationContext

    /** 惰性初始化：首次访问放在 IO 线程，避免在主线程触发 Android Keystore 阻塞掉帧 */
    private val prefs: SharedPreferences by lazy {
        EncryptedPrefs.createOrRecover(
            context = appContext,
            fileName = "cloud_sync_credentials",
        )
    }

    private val _state = MutableStateFlow(CloudSyncConfig())
    val state: StateFlow<CloudSyncConfig> = _state.asStateFlow()

    fun load(): CloudSyncConfig {
        val snap = readSnapshot()
        _state.value = snap
        return snap
    }

    fun enable(recoveryCode: String, syncedAt: Long = 0L, pendingUpload: Boolean = false) {
        val formatted = CloudSyncCrypto.normalizeRecoveryCode(recoveryCode)
            ?.let { CloudSyncCrypto.formatRecoveryCode(it) }
            ?: recoveryCode.trim()
        prefs.edit()
            .putString(KEY_CODE, formatted)
            .putBoolean(KEY_ENABLED, true)
            .putLong(KEY_LAST_SYNC_AT, syncedAt)
            .putBoolean(KEY_PENDING_UPLOAD, pendingUpload)
            .apply()
        _state.value = CloudSyncConfig(
            recoveryCode = formatted,
            autoSyncEnabled = true,
            lastSyncAt = syncedAt,
            pendingUpload = pendingUpload,
        )
    }

    fun markSynced(timestampMs: Long) {
        prefs.edit()
            .putLong(KEY_LAST_SYNC_AT, timestampMs)
            .putBoolean(KEY_PENDING_UPLOAD, false)
            .apply()
        _state.value = _state.value.copy(
            lastSyncAt = timestampMs,
            pendingUpload = false,
        )
    }

    fun markPendingUpload(pending: Boolean) {
        if (_state.value.pendingUpload == pending) return
        prefs.edit().putBoolean(KEY_PENDING_UPLOAD, pending).apply()
        _state.value = _state.value.copy(pendingUpload = pending)
    }

    fun disable() {
        prefs.edit().clear().apply()
        _state.value = CloudSyncConfig()
    }

    private fun readSnapshot(): CloudSyncConfig = CloudSyncConfig(
        recoveryCode = prefs.getString(KEY_CODE, "").orEmpty(),
        autoSyncEnabled = prefs.getBoolean(KEY_ENABLED, false),
        lastSyncAt = prefs.getLong(KEY_LAST_SYNC_AT, 0L),
        pendingUpload = prefs.getBoolean(KEY_PENDING_UPLOAD, false),
    )

    private companion object {
        const val KEY_CODE = "recovery_code"
        const val KEY_ENABLED = "auto_sync_enabled"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
        const val KEY_PENDING_UPLOAD = "pending_upload"
    }
}
