package com.huelpocket.app.core.crypto

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException

/**
 * EncryptedSharedPreferences 安全创建工具。
 *
 * 换机迁移、云恢复或系统 Keystore 异常时，残留密文文件无法用当前设备主密钥解密，
 * 会抛出 [GeneralSecurityException] / [IOException] / [ProviderException]。此处的策略是
 * **先无损重试，再单文件重建，最后才动共享 MasterKey** —— 冷启动时四个登录相关文件
 * （账号 / 课表 / 图书馆 / 生活）几乎同时创建，共用同一个 MasterKey：
 *  - 早先的"一失败就删文件 + 重置 MasterKey"会让一次瞬时抖动连带清掉其余三个文件的登录态；
 *  - 因此把「重试」「单文件重建」「MasterKey 重置」拆成三个递进阶段，能不动就不动。
 *
 * [createOrRecover] 外层还有一把进程级互斥锁：多协程并发创建时串行化，
 * 从根上消除对共享 MasterKey 的竞态（这是偶发解密失败的常见来源）。
 */
object EncryptedPrefs {

    private const val TAG = "EncryptedPrefs"

    /** 进程级互斥锁：冷启动时多个协程会同时打开 4 个 EncryptedSharedPreferences 文件。 */
    private val lock = Any()

    fun createOrRecover(context: Context, fileName: String): SharedPreferences {
        val appContext = context.applicationContext
        return synchronized(lock) {
            openWithRetryAndRecovery(
                open = { createOnce(appContext, fileName) },
                deleteTargetFile = { deletePrefsFile(appContext, fileName) },
                resetMasterKey = { resetMasterKeyStore() },
                onRetryFailure = { attempt, error ->
                    Log.w(
                        TAG,
                        "EncryptedSharedPreferences($fileName) 第 $attempt 次打开失败" +
                            "（${error.javaClass.simpleName}），准备重试",
                    )
                },
                onFileRecovery = { error ->
                    Log.w(
                        TAG,
                        "EncryptedSharedPreferences($fileName) 重试仍失败" +
                            "（${error.javaClass.simpleName}），仅重建该文件",
                    )
                },
                onMasterKeyReset = { error ->
                    Log.w(
                        TAG,
                        "EncryptedSharedPreferences($fileName) 空文件重建仍失败" +
                            "（${error.javaClass.simpleName}），重置共享 MasterKey",
                    )
                },
            )
        }
    }

    private fun createOnce(context: Context, fileName: String): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            fileName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private fun deletePrefsFile(context: Context, fileName: String) {
        runCatching { context.deleteSharedPreferences(fileName) }
        runCatching {
            val dir = File(context.applicationInfo.dataDir, "shared_prefs")
            File(dir, "$fileName.xml").delete()
            File(dir, "$fileName.xml.bak").delete()
        }
    }

    private fun resetMasterKeyStore() {
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            if (ks.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
                ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
        }
    }
}

/**
 * 「这个异常值不值得重试/恢复」判定（纯 Kotlin，可单测）。
 *
 * 只看这三类：Keystore 解密失败（[GeneralSecurityException]）、文件读写失败（[IOException]）、
 * 加密提供者异常（[ProviderException]）。同时检查 `cause` 链 —— 实践中它们经常被
 * `RuntimeException` / `IllegalStateException` 包一层再抛出来。
 *
 * 其他异常（例如参数写错导致的 [IllegalStateException]）**绝不能**触发删文件：
 * 那不是数据损坏，删了只会白白丢登录态。
 */
internal fun isRecoverableCryptoError(t: Throwable): Boolean {
    var current: Throwable? = t
    // cause 链理论上可能有环（自引用），限深兜底，避免死循环
    var depth = 0
    while (current != null && depth < 8) {
        val error = current
        if (error is GeneralSecurityException ||
            error is IOException ||
            error is ProviderException
        ) {
            return true
        }
        current = error.cause
        depth++
    }
    return false
}

/**
 * 三级递进式打开策略（纯 Kotlin，无 Android 依赖，可单测）。
 *
 * 阶段 1（无损重试）：最多 `1 + maxTransientRetries` 次尝试，失败后按 [retryDelaysMs] 等待；
 *   任一次成功即刻返回，**绝不删文件、绝不碰 MasterKey**。
 * 阶段 2（单文件重建）：仅当阶段 1 全部失败才删目标文件重来（最多 2 次，间隔 120ms）；
 *   成功说明只是该文件损坏，其余登录文件与共享 MasterKey 完好保留。
 * 阶段 3（最终兜底）：阶段 2 的空文件新建仍然报可恢复加密异常 —— 说明共享 MasterKey
 *   本身确实失效，此时才重置 MasterKey 并重建，避免用户卡在闪退循环里。
 *
 * 非可恢复异常（[isRecoverableCryptoError] 为 false）一律原样向上抛。
 */
internal fun <T> openWithRetryAndRecovery(
    open: () -> T,
    deleteTargetFile: () -> Unit,
    resetMasterKey: () -> Unit,
    maxTransientRetries: Int = 2,
    retryDelaysMs: LongArray = longArrayOf(120L, 250L),
    sleep: (Long) -> Unit = { ms -> runCatching { Thread.sleep(ms) } },
    onRetryFailure: (attempt: Int, error: Throwable) -> Unit = { _, _ -> },
    onFileRecovery: (error: Throwable) -> Unit = {},
    onMasterKeyReset: (error: Throwable) -> Unit = {},
): T {
    // ── 阶段 1：无损重试，成功后一切保持原样 ──────────────────────────
    val attempts = 1 + maxTransientRetries.coerceAtLeast(0)
    var lastError: Throwable? = null
    for (index in 0 until attempts) {
        try {
            return open()
        } catch (error: Throwable) {
            if (!isRecoverableCryptoError(error)) throw error
            lastError = error
            onRetryFailure(index + 1, error)
            if (index < attempts - 1) {
                sleep(retryDelaysMs.getOrElse(index) { 250L })
            }
        }
    }

    // ── 阶段 2：只重建这一个文件，共享 MasterKey 不动 ────────────────
    val fileError = lastError ?: IllegalStateException("open() 未返回也未抛异常")
    onFileRecovery(fileError)
    deleteTargetFile()
    var rebuildError: Throwable? = null
    for (index in 0 until 2) {
        try {
            return open()
        } catch (error: Throwable) {
            if (!isRecoverableCryptoError(error)) throw error
            rebuildError = error
            if (index == 0) sleep(120L)
        }
    }

    // ── 阶段 3：空文件新建仍失败 → MasterKey 本身失效，兜底重置 ────────
    val keyError = rebuildError ?: fileError
    onMasterKeyReset(keyError)
    resetMasterKey()
    deleteTargetFile()
    return open()
}
