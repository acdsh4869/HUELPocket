package com.huelpocket.app.data.backup

import android.content.Context
import android.content.SharedPreferences
import com.huelpocket.app.core.crypto.EncryptedPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI

data class WebDavConfig(
    val serverUrl: String = DEFAULT_SERVER_URL,
    val username: String = "",
    val appPassword: String = "",
    val remoteFolder: String = DEFAULT_REMOTE_FOLDER,
    val autoSyncEnabled: Boolean = true,
    val lastSyncAt: Long = 0L,
    val lastPullAt: Long = 0L,
    val pendingUpload: Boolean = false,
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && appPassword.isNotBlank()

    companion object {
        const val DEFAULT_SERVER_URL = "https://dav.jianguoyun.com/dav/"
        const val DEFAULT_REMOTE_FOLDER = "HUELPocket"
        const val BACKUP_FILE_NAME = "focus-backup.json"
        const val JIANGUOYUN_DOWNLOAD_URL = "https://www.jianguoyun.com/s/downloads"
    }
}

data class NormalizedWebDavEndpoints(
    val rootUrl: String,
    val folderUrl: String,
    val fileUrl: String,
    val cleanFolder: String,
)

/**
 * 规范化并校验 WebDAV 端点：
 * - 公网强制 `https://`；仅局域网私有网段（NAS：192.168.x.x / 10.x.x.x / 172.16-31.x.x / localhost）允许 `http://`；
 * - 严格拒绝 `..` 路径穿越与非法目录字符。
 */
fun normalizeWebDavEndpoints(config: WebDavConfig): NormalizedWebDavEndpoints {
    val rawServer = config.serverUrl.trim().ifBlank { WebDavConfig.DEFAULT_SERVER_URL }
    val uri = runCatching { URI(rawServer) }.getOrNull()
        ?: throw IllegalArgumentException("服务器地址格式不正确")

    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    if (host.isBlank()) throw IllegalArgumentException("服务器地址缺少主机名")

    when (scheme) {
        "https" -> Unit
        "http" -> {
            if (!isPrivateLanHost(host)) {
                throw IllegalArgumentException("公网 WebDAV 仅支持 HTTPS，局域网 NAS 才允许 HTTP")
            }
        }
        else -> throw IllegalArgumentException("服务器地址必须以 https:// 开头")
    }

    val rootUrl = rawServer.trimEnd('/') + "/"
    val rawFolder = config.remoteFolder.trim().trim('/')
    val cleanFolder = if (rawFolder.isEmpty()) WebDavConfig.DEFAULT_REMOTE_FOLDER else rawFolder

    if (cleanFolder.contains("..") || cleanFolder.contains('\\') || cleanFolder.any { it.isWhitespace() }) {
        throw IllegalArgumentException("远程目录不能包含空白、反斜杠或 ..")
    }

    val folderUrl = "$rootUrl$cleanFolder/"
    val fileUrl = "$folderUrl${WebDavConfig.BACKUP_FILE_NAME}"
    return NormalizedWebDavEndpoints(
        rootUrl = rootUrl,
        folderUrl = folderUrl,
        fileUrl = fileUrl,
        cleanFolder = cleanFolder,
    )
}

private fun isPrivateLanHost(host: String): Boolean {
    if (host == "localhost" || host == "127.0.0.1") return true
    if (host.startsWith("192.168.") || host.startsWith("10.")) return true
    if (host.startsWith("172.")) {
        val second = host.removePrefix("172.").substringBefore('.').toIntOrNull() ?: return false
        return second in 16..31
    }
    return false
}

/**
 * 标准 WebDAV 凭证与同步状态仓库（仅保存在本机 EncryptedSharedPreferences）。
 *
 * 惰性初始化：首次读写在 IO 线程完成，避免在主线程触发 Android Keystore 阻塞掉帧。
 */
class WebDavSyncVault(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        EncryptedPrefs.createOrRecover(
            context = appContext,
            fileName = "webdav_sync_credentials",
        )
    }

    private val _state = MutableStateFlow(WebDavConfig())
    val state: StateFlow<WebDavConfig> = _state.asStateFlow()

    fun load(): WebDavConfig {
        val snap = readSnapshot()
        _state.value = snap
        return snap
    }

    fun save(config: WebDavConfig) {
        val clean = config.copy(
            serverUrl = config.serverUrl.trim().ifBlank { WebDavConfig.DEFAULT_SERVER_URL },
            username = config.username.trim(),
            appPassword = config.appPassword.trim(),
            remoteFolder = config.remoteFolder.trim().trim('/').ifBlank { WebDavConfig.DEFAULT_REMOTE_FOLDER },
        )
        prefs.edit()
            .putString(KEY_SERVER_URL, clean.serverUrl)
            .putString(KEY_USERNAME, clean.username)
            .putString(KEY_APP_PASSWORD, clean.appPassword)
            .putString(KEY_REMOTE_FOLDER, clean.remoteFolder)
            .putBoolean(KEY_AUTO_SYNC, clean.autoSyncEnabled)
            .putLong(KEY_LAST_SYNC_AT, clean.lastSyncAt)
            .putLong(KEY_LAST_PULL_AT, clean.lastPullAt)
            .putBoolean(KEY_PENDING_UPLOAD, clean.pendingUpload)
            .apply()
        _state.value = clean
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SYNC, enabled).apply()
        _state.value = _state.value.copy(autoSyncEnabled = enabled)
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

    fun markPulled(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_PULL_AT, timestampMs).apply()
        _state.value = _state.value.copy(lastPullAt = timestampMs)
    }

    fun markPendingUpload(pending: Boolean) {
        if (_state.value.pendingUpload == pending) return
        prefs.edit().putBoolean(KEY_PENDING_UPLOAD, pending).apply()
        _state.value = _state.value.copy(pendingUpload = pending)
    }

    fun clear() {
        prefs.edit().clear().apply()
        _state.value = WebDavConfig()
    }

    private fun readSnapshot(): WebDavConfig = WebDavConfig(
        serverUrl = prefs.getString(KEY_SERVER_URL, WebDavConfig.DEFAULT_SERVER_URL)
            ?.ifBlank { WebDavConfig.DEFAULT_SERVER_URL }
            ?: WebDavConfig.DEFAULT_SERVER_URL,
        username = prefs.getString(KEY_USERNAME, "").orEmpty(),
        appPassword = prefs.getString(KEY_APP_PASSWORD, "").orEmpty(),
        remoteFolder = prefs.getString(KEY_REMOTE_FOLDER, WebDavConfig.DEFAULT_REMOTE_FOLDER)
            ?.ifBlank { WebDavConfig.DEFAULT_REMOTE_FOLDER }
            ?: WebDavConfig.DEFAULT_REMOTE_FOLDER,
        autoSyncEnabled = prefs.getBoolean(KEY_AUTO_SYNC, true),
        lastSyncAt = prefs.getLong(KEY_LAST_SYNC_AT, 0L),
        lastPullAt = prefs.getLong(KEY_LAST_PULL_AT, 0L),
        pendingUpload = prefs.getBoolean(KEY_PENDING_UPLOAD, false),
    )

    private companion object {
        const val KEY_SERVER_URL = "server_url"
        const val KEY_USERNAME = "username"
        const val KEY_APP_PASSWORD = "app_password"
        const val KEY_REMOTE_FOLDER = "remote_folder"
        const val KEY_AUTO_SYNC = "auto_sync_enabled"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
        const val KEY_LAST_PULL_AT = "last_pull_at"
        const val KEY_PENDING_UPLOAD = "pending_upload"
    }
}
