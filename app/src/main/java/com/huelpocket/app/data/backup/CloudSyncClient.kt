package com.huelpocket.app.data.backup

import com.huelpocket.app.core.net.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * Cloudflare D1 端到端加密云同步客户端。
 *
 * 所有学习记录都在本机先 GZIP + AES-256-GCM 加密，服务端只保存密文。
 */
class CloudSyncClient(
    private val client: OkHttpClient = HttpClients.base,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    sealed interface Result<out T> {
        data class Ok<T>(val value: T) : Result<T>
        data class Error(val message: String, val httpCode: Int? = null) : Result<Nothing>
    }

    @Serializable
    data class UploadAck(
        val ok: Boolean = false,
        val serverUpdatedAt: Long = 0L,
        val sizeBytes: Int = 0,
    )

    data class DownloadPayload(
        val plaintextJson: String,
        val serverUpdatedAt: Long,
        val sizeBytes: Int,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun upload(recoveryCode: String, plaintextJson: String): Result<UploadAck> =
        withContext(Dispatchers.IO) {
            val keys = runCatching { CloudSyncCrypto.deriveKeys(recoveryCode) }
                .getOrElse { return@withContext Result.Error(it.message ?: "恢复码格式不正确") }

            val envelope = runCatching {
                CloudSyncCrypto.encryptPayload(plaintextJson, keys.aesKeyBytes)
            }.getOrElse {
                return@withContext Result.Error("本地加密失败：${it.message ?: "未知错误"}")
            }

            val bodyJson = json.encodeToString(CloudSyncCrypto.EncryptedEnvelope.serializer(), envelope)
            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/backup/${keys.syncId}")
                .header("X-Sync-Auth", keys.authToken)
                .put(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            executeRequest(request) { code, body ->
                if (code in 200..299) {
                    val ack = runCatching { json.decodeFromString<UploadAck>(body) }
                        .getOrDefault(UploadAck(ok = true, serverUpdatedAt = System.currentTimeMillis()))
                    Result.Ok(ack)
                } else {
                    Result.Error(friendlyHttpError(code, isUpload = true), code)
                }
            }
        }

    suspend fun download(recoveryCode: String): Result<DownloadPayload> =
        withContext(Dispatchers.IO) {
            val keys = runCatching { CloudSyncCrypto.deriveKeys(recoveryCode) }
                .getOrElse { return@withContext Result.Error(it.message ?: "恢复码格式不正确") }

            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/backup/${keys.syncId}")
                .header("X-Sync-Auth", keys.authToken)
                .get()
                .build()

            executeRequest(request) { code, body ->
                if (code in 200..299) {
                    val envelope = runCatching {
                        json.decodeFromString<CloudSyncCrypto.EncryptedEnvelope>(body)
                    }.getOrElse {
                        return@executeRequest Result.Error("云端备份数据格式异常")
                    }
                    val plaintext = try {
                        CloudSyncCrypto.decryptPayload(envelope, keys.aesKeyBytes)
                    } catch (_: GeneralSecurityException) {
                        return@executeRequest Result.Error("解密失败，请检查恢复码是否输入完整")
                    } catch (e: Exception) {
                        return@executeRequest Result.Error("解密云端数据失败：${e.message ?: "未知错误"}")
                    }
                    Result.Ok(
                        DownloadPayload(
                            plaintextJson = plaintext,
                            serverUpdatedAt = envelope.serverUpdatedAt,
                            sizeBytes = envelope.sizeBytes,
                        ),
                    )
                } else {
                    Result.Error(friendlyHttpError(code, isUpload = false), code)
                }
            }
        }

    private inline fun <T> executeRequest(
        request: Request,
        onResponse: (code: Int, body: String) -> Result<T>,
    ): Result<T> = try {
        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            onResponse(resp.code, body)
        }
    } catch (e: IOException) {
        val detail = e.message?.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
        Result.Error("网络连接失败，请稍后重试$detail")
    } catch (e: Exception) {
        Result.Error("同步异常：${e.message ?: "未知错误"}")
    }

    private fun friendlyHttpError(code: Int, isUpload: Boolean): String = when (code) {
        401, 403 -> "恢复码校验未通过，请核对是否完整"
        404 -> "云端还没有找到这个恢复码的备份记录"
        413 -> "单份备份体积超出上限（512KB）"
        429, 503 -> "云同步服务当前较忙，稍后会自动重试"
        else -> if (isUpload) "云端上传失败（HTTP $code）" else "云端拉取失败（HTTP $code）"
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://huelpocket-sync.pages.dev"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
