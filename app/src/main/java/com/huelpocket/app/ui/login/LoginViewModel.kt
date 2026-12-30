package com.huelpocket.app.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.core.LoginInput
import com.huelpocket.app.core.toUserMessage
import com.huelpocket.app.data.auth.AuthRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LoginPhase { Credentials, NeedCaptcha, Done }

data class LoginUiState(
    val account: String = "",
    val password: String = "",
    val captcha: String = "",
    val captchaImage: ByteArray? = null,
    val phase: LoginPhase = LoginPhase.Credentials,
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    /** 密码的输入体检结果：非 null 时禁止提交，并把原因显示在密码框下面 */
    val inputIssue: LoginInput.Issue? = null,
)

class LoginViewModel : ViewModel() {

    private val auth: AuthRepository = AppGraph.authRepository

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    /** 登录过程中需要复用账密，只存在内存里，不落盘 */
    private var pendingAccount: String = ""
    private var pendingPassword: String = ""

    fun onAccountChange(v: String) = _state.update { it.copy(account = v.trim(), error = null) }

    fun onPasswordChange(v: String) = _state.update {
        it.copy(password = v, error = null, inputIssue = LoginInput.inspect(v))
    }

    fun onCaptchaChange(v: String) = _state.update { it.copy(captcha = v, error = null) }

    /**
     * 用户确认后把全角字符转成半角。
     */
    fun fixFullWidth() {
        val fixed = LoginInput.toHalfWidth(_state.value.password)
        _state.update { it.copy(password = fixed, error = null, inputIssue = LoginInput.inspect(fixed)) }
    }

    /**
     * 提交账密登录
     */
    fun submitCredentials() {
        val s = _state.value
        if (s.account.isEmpty() || s.password.isEmpty()) {
            _state.update { it.copy(error = "请填写学号和密码") }
            return
        }
        // 输入体检
        LoginInput.inspect(s.password)?.let { issue ->
            _state.update { it.copy(inputIssue = issue, error = issue.message) }
            return
        }
        LoginInput.inspect(s.account)?.let { issue ->
            _state.update { it.copy(error = "学号里有异常字符：${issue.message}") }
            return
        }

        pendingAccount = s.account
        pendingPassword = s.password
        _state.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            try {
                when (val step = auth.beginLogin(pendingAccount, pendingPassword)) {
                    is AuthRepository.LoginStep.NeedCaptcha -> {
                        _state.update {
                            it.copy(
                                busy = false,
                                phase = LoginPhase.NeedCaptcha,
                                captchaImage = step.captchaImage,
                                notice = "请输入验证码",
                            )
                        }
                    }
                    is AuthRepository.LoginStep.Success -> {
                        withContext(Dispatchers.IO) {
                            AppGraph.refreshCredentialVault.save(pendingAccount, pendingPassword)
                        }
                        finishLogin()
                    }
                    is AuthRepository.LoginStep.Error -> {
                        _state.update { it.copy(busy = false, error = step.message) }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, error = e.toUserMessage()) }
            }
        }
    }

    /**
     * 提交验证码登录
     */
    fun submitCaptcha() {
        val s = _state.value
        if (s.captcha.isEmpty()) {
            _state.update { it.copy(error = "请输入验证码") }
            return
        }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                when (val step = auth.loginWithCaptcha(pendingAccount, pendingPassword, s.captcha)) {
                    is AuthRepository.LoginStep.Success -> {
                        withContext(Dispatchers.IO) {
                            AppGraph.refreshCredentialVault.save(pendingAccount, pendingPassword)
                        }
                        finishLogin()
                    }
                    is AuthRepository.LoginStep.NeedCaptcha -> {
                        // 验证码错误或过期，刷新验证码
                        _state.update {
                            it.copy(
                                busy = false,
                                captchaImage = step.captchaImage,
                                captcha = "",
                                error = "验证码错误，请重新输入",
                            )
                        }
                    }
                    is AuthRepository.LoginStep.Error -> {
                        _state.update {
                            it.copy(
                                busy = false,
                                captcha = "",
                                error = step.message,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, error = e.toUserMessage(), captcha = "") }
            }
        }
    }

    /**
     * 从验证码页返回账密输入态，允许用户修改学号或密码
     */
    fun backToCredentials() {
        _state.update {
            it.copy(
                phase = LoginPhase.Credentials,
                captcha = "",
                captchaImage = null,
                busy = false,
                error = null,
                notice = null,
            )
        }
    }

    /**
     * 刷新当前会话验证码（仅拉新图片，不重调 beginLogin 提交账密，避免消耗 3 次失败锁定计数）
     */
    fun refreshCaptcha() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val image = auth.refreshCaptcha()
                _state.update {
                    it.copy(
                        busy = false,
                        captchaImage = image,
                        captcha = "",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, error = e.toUserMessage()) }
            }
        }
    }

    private suspend fun finishLogin() {
        if (auth.isLoggedInAsync()) {
            _state.update { it.copy(busy = false, phase = LoginPhase.Done) }
        } else {
            _state.update {
                it.copy(
                    busy = false,
                    phase = LoginPhase.Credentials,
                    error = "登录失败，请重试",
                )
            }
        }
    }
}
