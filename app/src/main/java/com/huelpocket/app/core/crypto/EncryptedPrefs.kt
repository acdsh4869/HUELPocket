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

/**
 * EncryptedSharedPreferences 安全创建工具。
 *
 * 换机迁移、云恢复或系统 Keystore 异常时，残留密文文件无法用当前设备主密钥解密，
 * 会抛出 [GeneralSecurityException] / [IOException]。此处捕获后删除损坏的 prefs 文件
 * （必要时重置 MasterKey）并重新创建，退回未登录态而非闪退循环。
 */
object EncryptedPrefs {

    private const val TAG = "EncryptedPrefs"

    fun createOrRecover(context: Context, fileName: String): SharedPreferences {
        val appContext = context.applicationContext
        return try {
            createOnce(appContext, fileName)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "EncryptedSharedPreferences($fileName) 解密失败，清理并重建: ${e.javaClass.simpleName}")
            recoverAndRecreate(appContext, fileName)
        } catch (e: IOException) {
            Log.w(TAG, "EncryptedSharedPreferences($fileName) 读取失败，清理并重建: ${e.javaClass.simpleName}")
            recoverAndRecreate(appContext, fileName)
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

    private fun recoverAndRecreate(context: Context, fileName: String): SharedPreferences {
        deletePrefsFile(context, fileName)
        return try {
            createOnce(context, fileName)
        } catch (_: GeneralSecurityException) {
            resetMasterKey()
            deletePrefsFile(context, fileName)
            createOnce(context, fileName)
        } catch (_: IOException) {
            resetMasterKey()
            deletePrefsFile(context, fileName)
            createOnce(context, fileName)
        }
    }

    private fun deletePrefsFile(context: Context, fileName: String) {
        runCatching { context.deleteSharedPreferences(fileName) }
        runCatching {
            val dir = File(context.applicationInfo.dataDir, "shared_prefs")
            File(dir, "$fileName.xml").delete()
            File(dir, "$fileName.xml.bak").delete()
        }
    }

    private fun resetMasterKey() {
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            if (ks.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
                ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
        }
    }
}
