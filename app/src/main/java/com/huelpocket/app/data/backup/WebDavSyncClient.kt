package com.huelpocket.app.data.backup

import com.huelpocket.app.core.net.HttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * 标准 WebDAV 协议客户端（默认适配坚果云免费 WebDAV，同时兼容 NAS / Alist / Nextcloud）。
 *
 * 直连用户个人网盘，不经过任何开发者服务器。
 */
class WebDavSyncClient(
    private val client: OkHttpClient = HttpClients.base,
) {
    sealed interface Result<out T> {
        data class Ok<T>(val value: T) : Result<T>
        data class Error(val message: String, val httpCode: Int? = null) : Result<Nothing>
    }

    data class DownloadedBackup(
        val json: String,
        val etag: String? = null,
    )

    suspend fun testConnection(config: WebDavConfig): Result<Unit> = withContext(Dispatchers.IO) {
        val endpoints = runCatching { normalizeWebDavEndpoints(config) }
            .getOrElse { return@withContext Result.Error(it.message ?: "服务器地址或目录配置无效") }

        val auth = Credentials.basic(config.username.trim(), config.appPassword.trim(), Charsets.UTF_8)
        val req = Request.Builder()
            .url(endpoints.rootUrl)
            .header("Authorization", auth)
            .header("Depth", "0")
            .method("PROPFIND", "".toRequestBody(XML_MEDIA_TYPE))
            .build()

        execute(req) { code, _, _ ->
            if (code in 200..299 || code == 207) {
                Result.Ok(Unit)
            } else {
                Result.Error(friendlyHttpError(code, "验证连接"), code)
            }
        }
    }

    suspend fun uploadBackup(
        config: WebDavConfig,
        jsonContent: String,
        ifMatchEtag: String? = null,
    ): Result<Int> =
        withContext(Dispatchers.IO) {
            val endpoints = runCatching { normalizeWebDavEndpoints(config) }
                .getOrElse { return@withContext Result.Error(it.message ?: "服务器地址或目录配置无效") }

            val auth = Credentials.basic(config.username.trim(), config.appPassword.trim(), Charsets.UTF_8)

            // 1. 确保远程目录存在（MKCOL：201 新建，405/301/302 已存在均视为成功）
            val mkcolReq = Request.Builder()
                .url(endpoints.folderUrl)
                .header("Authorization", auth)
                .method("MKCOL", ByteArray(0).toRequestBody(null))
                .build()

            val mkcolRes = execute(mkcolReq) { code, _, _ ->
                if (code in 200..299 || code == 405 || code == 301 || code == 302) {
                    Result.Ok(Unit)
                } else {
                    Result.Error(friendlyHttpError(code, "创建备份目录"), code)
                }
            }
            if (mkcolRes is Result.Error) return@withContext mkcolRes

            // 2. PUT 上传学习记录 JSON（带可选 If-Match 乐观锁防多设备覆盖）
            val bytes = jsonContent.toByteArray(Charsets.UTF_8)
            val cleanEtag = ifMatchEtag?.trim()?.takeIf { it.isNotEmpty() }
            val putReq = Request.Builder()
                .url(endpoints.fileUrl)
                .header("Authorization", auth)
                .apply {
                    if (cleanEtag != null) {
                        header("If-Match", cleanEtag)
                    }
                }
                .put(bytes.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            execute(putReq) { code, _, _ ->
                if (code in 200..299) {
                    Result.Ok(bytes.size)
                } else {
                    Result.Error(friendlyHttpError(code, "上传备份"), code)
                }
            }
        }

    suspend fun downloadBackupWithMeta(config: WebDavConfig): Result<DownloadedBackup> =
        withContext(Dispatchers.IO) {
            val endpoints = runCatching { normalizeWebDavEndpoints(config) }
                .getOrElse { return@withContext Result.Error(it.message ?: "服务器地址或目录配置无效") }

            val auth = Credentials.basic(config.username.trim(), config.appPassword.trim(), Charsets.UTF_8)
            val req = Request.Builder()
                .url(endpoints.fileUrl)
                .header("Authorization", auth)
                .get()
                .build()

            execute(req) { code, body, etag ->
                if (code in 200..299) {
                    if (body.isBlank()) {
                        Result.Error("云端备份文件为空")
                    } else {
                        Result.Ok(DownloadedBackup(json = body, etag = etag))
                    }
                } else {
                    Result.Error(friendlyHttpError(code, "拉取云端备份"), code)
                }
            }
        }

    suspend fun downloadBackup(config: WebDavConfig): Result<String> =
        when (val res = downloadBackupWithMeta(config)) {
            is Result.Ok -> Result.Ok(res.value.json)
            is Result.Error -> res
        }

    private inline fun <T> execute(
        request: Request,
        onResponse: (code: Int, body: String, etag: String?) -> Result<T>,
    ): Result<T> = try {
        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val etag = resp.header("ETag")?.trim()?.takeIf { it.isNotEmpty() }
            onResponse(resp.code, body, etag)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: IOException) {
        val detail = e.message?.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
        Result.Error("网络连接失败，请稍后重试$detail")
    } catch (e: Exception) {
        Result.Error("同步异常：${e.message ?: "未知错误"}")
    }

    private fun friendlyHttpError(code: Int, action: String): String = when (code) {
        401, 403 -> "账号或应用密码不正确（坚果云须填「第三方应用管理」生成的应用密码，勿填登录密码）"
        404 -> "云端还没有找到备份文件（请先在一台设备上完成上传）"
        409 -> "远程目录层级冲突，请检查目录名是否包含多层子路径"
        412 -> "云端备份已被其他设备更新，请稍后重试同步"
        429, 503 -> "网盘访问过于频繁或服务繁忙，稍后会自动重试"
        507 -> "网盘可用空间不足，无法写入备份"
        else -> "${action}失败（HTTP $code）"
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
    }
}
