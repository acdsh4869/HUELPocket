package com.huelpocket.app.data.auth

import com.huelpocket.app.core.AppError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * 认证中枢：统一管理正方教务系统的会话生命周期。
 *
 * ⚠️ **不持久化密码**：JSESSIONID 过期后需要用户重新登录一次。
 * 登录失败 3 次会锁定 3 分钟（HUEL 特有）。
 */
class AuthRepository(
    private val store: TokenStore,
    private val zfClient: ZhengFangClient,
    private val onLogoutCleanup: () -> Unit = {},
) {

    sealed interface LoginStep {
        data class Success(val account: String) : LoginStep
        data class NeedCaptcha(val captchaImage: ByteArray) : LoginStep
        data class Error(val message: String) : LoginStep
    }

    data class TokenStatus(
        val loggedIn: Boolean,
        val lastLoginAt: Long,
        val account: String?,
    )

    // ── 会话管理 ──────────────────────────────────────────────────────

    /** 内存镜像的登录态与账号，供 UI 零阻塞订阅（底层加密存储在 IO 线程预热/刷新） */
    val loggedInFlow: StateFlow<Boolean> get() = store.loggedInState
    val accountFlow: StateFlow<String?> get() = store.accountState

    /** 返回当前是否已登录（建议 UI 侧优先使用 [loggedInFlow] 或 [isLoggedInAsync]） */
    fun isLoggedIn(): Boolean = !store.zfSessionId.isNullOrEmpty()

    /** 在 IO 线程检查当前是否已登录并刷新 [loggedInFlow] */
    suspend fun isLoggedInAsync(): Boolean = store.refreshSnapshot()

    /** 取当前账号 */
    fun currentAccount(): String? = store.zfAccount

    /** 诊断用：只描述会话状态 */
    fun sessionShape(): String {
        val sessionId = store.zfSessionId ?: return "无会话"
        return "JSESSIONID 长度=${sessionId.length}，账号=${store.zfAccount ?: "未知"}"
    }

    // ── 登录编排 ──────────────────────────────────────────────────────

    /**
     * 开始登录流程
     * 1. 获取登录页（csrftoken + 标志位）
     * 2. 如果需要验证码，返回验证码图片
     * 3. 否则直接尝试登录
     */
    /**
     * 验证码流程共用的 csrftoken：与验证码图片、JSESSIONID 同属一个会话。
     *
     * ⚠️ 之前 loginWithCaptcha 每次都重新 fetchLoginPage —— 那会**新开一个 JSESSIONID 会话**，
     * 而用户看到的验证码图片绑定的是 beginLogin 时的旧会话 → 提交的验证码在新会话里必然无效。
     * 必须复用同一会话的 token，只在内存丢失时（进程被杀）才重新拉（那时验证码也要重新看）。
     */
    @Volatile
    private var pendingCsrfToken: String? = null

    /** 串行化所有登录、验证码刷新与会话校验链路，防止多路并发互冲会话/CSRF 触发 3 分钟锁号 */
    private val authMutex = Mutex()

    /** 退出登录代次：若在途登录期间用户执行了 logout，则放弃写回旧登录态 */
    private val authEpoch = AtomicInteger(0)

    suspend fun beginLogin(account: String, password: String): LoginStep = authMutex.withLock {
        withContext(Dispatchers.IO) {
            val startEpoch = authEpoch.get()
            try {
                val pageInfo = zfClient.fetchLoginPage()
                pendingCsrfToken = pageInfo.csrfToken

                if (pageInfo.needCaptcha) {
                    val captchaImage = zfClient.fetchCaptcha()
                    return@withContext LoginStep.NeedCaptcha(captchaImage)
                }

                val result = zfClient.login(account, password, pageInfo.csrfToken)
                handleLoginResult(result, account, startEpoch)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: AppError) {
                LoginStep.Error(e.message ?: "登录失败")
            } catch (e: Exception) {
                LoginStep.Error("网络错误：${e.message}")
            }
        }
    }

    /**
     * 使用验证码登录：复用取验证码图片时的同一会话与 csrftoken（见 pendingCsrfToken 注释）
     */
    suspend fun loginWithCaptcha(
        account: String,
        password: String,
        captcha: String,
    ): LoginStep = authMutex.withLock {
        withContext(Dispatchers.IO) {
            val startEpoch = authEpoch.get()
            try {
                val token = pendingCsrfToken
                    ?: zfClient.fetchLoginPage().also { pendingCsrfToken = it.csrfToken }.csrfToken
                val result = zfClient.login(account, password, token, captcha)
                handleLoginResult(result, account, startEpoch)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: AppError) {
                LoginStep.Error(e.message ?: "登录失败")
            } catch (e: Exception) {
                LoginStep.Error("网络错误：${e.message}")
            }
        }
    }

    private suspend fun handleLoginResult(
        result: ZhengFangClient.LoginResult,
        account: String,
        startEpoch: Int,
    ): LoginStep {
        if (authEpoch.get() != startEpoch) {
            return LoginStep.Error("登录已取消")
        }
        return when {
            result.success -> {
                // 会话复核（实测文档第六节推荐）：HTML 判定通过后再用一个需登录接口确认，
                // 防止把非常规的 200 响应误判成登录成功。这不是放宽，是收紧。
                if (!zfClient.verifySession()) {
                    return LoginStep.Error("登录会话未生效（复核失败），请重试")
                }
                if (authEpoch.get() != startEpoch) {
                    return LoginStep.Error("登录已取消")
                }
                // 会话 Cookie 必须持久化，否则 isLoggedIn() 永远为 false、课表请求也拿不到会话
                store.zfSessionId = zfClient.currentSessionId
                store.zfAccount = account
                store.zfLastLoginAt = System.currentTimeMillis()
                store.lastLoginAt = System.currentTimeMillis()
                LoginStep.Success(account)
            }
            result.needCaptcha -> {
                // 服务端要求验证码（连续失败后 dlsfbxyzm=1）：拉取验证码图片让用户输入，
                // 而不是踢回「请重新登录」—— 否则用户会无限循环在账密失败上。
                val captcha = try {
                    zfClient.fetchCaptcha()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    null
                }
                if (captcha != null) {
                    LoginStep.NeedCaptcha(captcha)
                } else {
                    LoginStep.Error(result.message ?: "需要验证码，但获取失败，请稍后重试")
                }
            }
            else -> {
                LoginStep.Error(result.message ?: "用户名或密码不正确")
            }
        }
    }

    /**
     * 刷新当前会话验证码（不提交账密，不消耗正方 3 次失败锁定计数）。
     * 若当前内存无会话/csrfToken（例如进程重建后），先拉一次登录页建立会话再取验证码图片。
     */
    suspend fun refreshCaptcha(): ByteArray = authMutex.withLock {
        withContext(Dispatchers.IO) {
            if (zfClient.currentSessionId.isNullOrBlank() || pendingCsrfToken.isNullOrBlank()) {
                val pageInfo = zfClient.fetchLoginPage()
                pendingCsrfToken = pageInfo.csrfToken
            }
            zfClient.fetchCaptcha()
        }
    }

    /**
     * 验证当前会话是否有效（兼容冷启动：内存为空时读取 TokenStore.zfSessionId）
     */
    suspend fun verifySession(): Boolean = authMutex.withLock {
        withContext(Dispatchers.IO) {
            val startEpoch = authEpoch.get()
            val sid = zfClient.currentSessionId?.takeIf { it.isNotBlank() }
                ?: store.zfSessionId?.takeIf { it.isNotBlank() }
                ?: return@withContext false
            val valid = zfClient.verifySession(sid)
            if (!valid || authEpoch.get() != startEpoch) {
                return@withContext false
            }
            val rotated = zfClient.currentSessionId
            if (!rotated.isNullOrBlank() && rotated != store.zfSessionId && authEpoch.get() == startEpoch) {
                store.zfSessionId = rotated
            }
            true
        }
    }

    fun logout() {
        authEpoch.incrementAndGet()
        store.clearAll()
        pendingCsrfToken = null
        zfClient.clearSession()
        runCatching { onLogoutCleanup() }
    }

    /** 在 IO 线程清理加密存储与会话，避免 UI 点击退出时阻塞主线程 */
    suspend fun logoutAsync() = withContext(Dispatchers.IO) {
        logout()
    }

    fun status(): TokenStatus = TokenStatus(
        loggedIn = isLoggedIn(),
        lastLoginAt = store.zfLastLoginAt,
        account = store.zfAccount,
    )
}
