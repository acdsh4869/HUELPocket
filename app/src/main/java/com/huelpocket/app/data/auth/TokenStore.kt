package com.huelpocket.app.data.auth

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.util.Log
import com.huelpocket.app.core.crypto.EncryptedPrefs
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 令牌存储。
 *
 * ⚠️ **只存令牌，不存密码。** 代价是 userToken（约 1 个月）过期后需要重新登录一次；
 * 收益是设备上不存在可直接复用的账号密码。
 *
 * 文件名 `secure_prefs` 与 `res/xml/backup_rules.xml` / `data_extraction_rules.xml`
 * 里的排除项必须一致 —— 令牌不进任何备份。
 */
class TokenStore(context: Context) {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "TokenStore background coroutine failed", throwable)
    }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    private val prefs: SharedPreferences by lazy {
        EncryptedPrefs.createOrRecover(context, FILE_NAME)
    }

    /** 内存镜像：由 [warmUp] / [refreshSnapshot] 与写入/清空同步维护，读取永不阻塞主线程 */
    @Volatile
    private var cachedSessionId: String? = null

    @Volatile
    private var cachedLastLoginAt: Long = 0L

    @Volatile
    private var sessionCacheReady: Boolean = false

    @Volatile
    private var lastLoginCacheReady: Boolean = false

    /** 写入代次：防止慢速预热回写覆盖更新的 set/clearAll */
    private val writeVersion = AtomicInteger(0)

    private val _loggedIn = MutableStateFlow(false)
    val loggedInState: StateFlow<Boolean> = _loggedIn.asStateFlow()

    private val _account = MutableStateFlow<String?>(null)
    val accountState: StateFlow<String?> = _account.asStateFlow()

    private fun isMainThread(): Boolean = runCatching {
        val looper = Looper.myLooper()
        looper != null && looper == Looper.getMainLooper()
    }.getOrDefault(false)

    /** 在 IO 线程预热加密存储并同步登录态到内存镜像与 StateFlow，避免冷启动首帧阻塞主线程 */
    fun warmUp() {
        ioScope.launch {
            runCatching { refreshSnapshot() }
                .onFailure { Log.w(TAG, "TokenStore warmUp failed", it) }
        }
    }

    /** 在 IO 线程读取当前登录态并同步内存镜像与 StateFlow */
    suspend fun refreshSnapshot(): Boolean = withContext(Dispatchers.IO) {
        val ver = writeVersion.get()
        val sid = prefs.getString(KEY_ZF_SESSION, null)
        val acc = prefs.getString(KEY_ZF_ACCOUNT, null)
        val lastAt = prefs.getLong(KEY_ZF_LAST_LOGIN, 0L)
        if (writeVersion.get() == ver) {
            cachedSessionId = sid
            cachedLastLoginAt = lastAt
            sessionCacheReady = true
            lastLoginCacheReady = true
            val logged = !sid.isNullOrEmpty()
            _loggedIn.value = logged
            _account.value = acc
            logged
        } else {
            !cachedSessionId.isNullOrEmpty()
        }
    }

    var zfSessionId: String?
        get() {
            if (sessionCacheReady || isMainThread()) {
                return cachedSessionId
            }
            val ver = writeVersion.get()
            val sid = prefs.getString(KEY_ZF_SESSION, null)
            if (writeVersion.get() == ver) {
                cachedSessionId = sid
                sessionCacheReady = true
                _loggedIn.value = !sid.isNullOrEmpty()
            }
            return cachedSessionId
        }
        set(value) {
            writeVersion.incrementAndGet()
            cachedSessionId = value
            sessionCacheReady = true
            _loggedIn.value = !value.isNullOrEmpty()
            prefs.edit().putString(KEY_ZF_SESSION, value).apply()
        }

    var zfAccount: String?
        get() = prefs.getString(KEY_ZF_ACCOUNT, null)
        set(value) {
            prefs.edit().putString(KEY_ZF_ACCOUNT, value).apply()
            _account.value = value
        }

    var zfLastLoginAt: Long
        get() {
            if (lastLoginCacheReady || isMainThread()) {
                return cachedLastLoginAt
            }
            val ver = writeVersion.get()
            val lastAt = prefs.getLong(KEY_ZF_LAST_LOGIN, 0L)
            if (writeVersion.get() == ver) {
                cachedLastLoginAt = lastAt
                lastLoginCacheReady = true
            }
            return cachedLastLoginAt
        }
        set(value) {
            writeVersion.incrementAndGet()
            cachedLastLoginAt = value
            lastLoginCacheReady = true
            prefs.edit().putLong(KEY_ZF_LAST_LOGIN, value).apply()
        }

    /**
     * 研究生教务（gmsstu）的**会话 Cookie**（`k=v; k2=v2` 原样字符串）。
     *
     * 那个系统只认网页 CAS 会话 Cookie、没有 JWT 可用；登录在 App 内置 WebView 里完成
     * （用户在学校自己的页面上输密码），我们只保存它落下的会话 Cookie —— 与
     * 「只存令牌、不存密码」的底线一致。
     */
    var gmsCookie: String?
        get() = prefs.getString(KEY_GMS_COOKIE, null)
        set(value) = prefs.edit().putString(KEY_GMS_COOKIE, value).apply()

    /** 上次登录研究生系统的时间（毫秒；0 = 从没登录过）。登录状态卡片展示用 */
    var gmsCookieAt: Long
        get() = prefs.getLong(KEY_GMS_COOKIE_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_GMS_COOKIE_AT, value).apply()

    /** 上次登录成功的时间，用于诊断页展示 */
    var lastLoginAt: Long
        get() = prefs.getLong(KEY_LAST_LOGIN, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_LOGIN, value).apply()

    fun clearAll() {
        writeVersion.incrementAndGet()
        cachedSessionId = null
        cachedLastLoginAt = 0L
        sessionCacheReady = true
        lastLoginCacheReady = true
        _loggedIn.value = false
        _account.value = null
        prefs.edit().clear().apply()
    }

    companion object {
        private const val TAG = "TokenStore"
        private const val FILE_NAME = "secure_prefs"
        private const val KEY_ZF_SESSION = "zf_session_id"
        private const val KEY_ZF_ACCOUNT = "zf_account"
        private const val KEY_ZF_LAST_LOGIN = "zf_last_login_at"
        private const val KEY_GMS_COOKIE = "gms_cookie"
        private const val KEY_GMS_COOKIE_AT = "gms_cookie_at"
        private const val KEY_LAST_LOGIN = "last_login_at"
    }
}
