package com.huelpocket.app.data.auth

import android.content.Context
import android.content.SharedPreferences
import com.huelpocket.app.core.crypto.EncryptedPrefs

/**
 * 本机加密的统一校园凭证配置（仅供 WebView 登录页「一键填入」使用）。
 *
 * 安全底线：
 *  - 底层走 [EncryptedPrefs]（AES256-SIV/GCM + Android Keystore 主密钥）；
 *  - 文件名 `campus_credentials` 已在 `backup_rules.xml` 与 `data_extraction_rules.xml` 中排除，
 *    绝不进云备份或换机迁移，绝不打日志，绝不上传任何第三方；
 *  - 默认 `casSameAsEas = true`：教务已登录保存过凭证时，图书馆 CAS / 校园缴费自动复用，
 *    用户不必重复录两遍；若统一认证密码与教务不同，可关闭开关单独保存。
 */
data class CampusCredentials(
    val casAccount: String = "",
    val casPassword: String = "",
    val casSameAsEas: Boolean = true,
)

/**
 * 推导统一认证（图书馆 CAS / 校园缴费）实际可用的一键填入凭证（纯函数，可单测）。
 *
 * - `casSameAsEas == true`：优先复用教务凭证，教务未保存时退回到单独保存的 CAS 凭证；
 * - `casSameAsEas == false`：严格只用单独保存的 CAS 凭证，不擅自回退到教务密码。
 */
internal fun resolveEffectiveCasCredentials(
    campus: CampusCredentials,
    easCredentials: Pair<String, String>?,
): Pair<String, String>? {
    val own = if (campus.casAccount.isNotBlank() && campus.casPassword.isNotBlank()) {
        campus.casAccount.trim() to campus.casPassword
    } else {
        null
    }
    return if (campus.casSameAsEas) {
        easCredentials ?: own
    } else {
        own
    }
}

class CampusCredentialVault(context: Context) {

    private val prefs: SharedPreferences by lazy {
        EncryptedPrefs.createOrRecover(context, FILE_NAME)
    }

    fun read(): CampusCredentials = CampusCredentials(
        casAccount = prefs.getString(KEY_CAS_ACCOUNT, "").orEmpty(),
        casPassword = prefs.getString(KEY_CAS_PASSWORD, "").orEmpty(),
        casSameAsEas = prefs.getBoolean(KEY_CAS_SAME_AS_EAS, true),
    )

    fun saveCas(account: String, password: String, sameAsEas: Boolean = false) {
        prefs.edit()
            .putString(KEY_CAS_ACCOUNT, account.trim())
            .putString(KEY_CAS_PASSWORD, password)
            .putBoolean(KEY_CAS_SAME_AS_EAS, sameAsEas)
            .apply()
    }

    fun setCasSameAsEas(sameAsEas: Boolean) {
        prefs.edit().putBoolean(KEY_CAS_SAME_AS_EAS, sameAsEas).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        internal const val FILE_NAME = "campus_credentials"
        private const val KEY_CAS_ACCOUNT = "cas_account"
        private const val KEY_CAS_PASSWORD = "cas_password"
        private const val KEY_CAS_SAME_AS_EAS = "cas_same_as_eas"
    }
}
