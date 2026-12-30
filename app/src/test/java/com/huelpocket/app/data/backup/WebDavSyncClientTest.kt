package com.huelpocket.app.data.backup

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WebDavSyncClientTest {

    @Test
    fun normalizeWebDavEndpoints_handlesDefaultCustomLanAndRejectsUnsafe() {
        val defaultEp = normalizeWebDavEndpoints(
            WebDavConfig(serverUrl = "https://dav.jianguoyun.com/dav", remoteFolder = "  /HUELPocket/  "),
        )
        assertEquals("Root URL should have trailing slash", "https://dav.jianguoyun.com/dav/", defaultEp.rootUrl)
        assertEquals("Folder URL should append clean folder", "https://dav.jianguoyun.com/dav/HUELPocket/", defaultEp.folderUrl)
        assertEquals("File URL should target focus-backup.json", "https://dav.jianguoyun.com/dav/HUELPocket/focus-backup.json", defaultEp.fileUrl)

        try {
            normalizeWebDavEndpoints(WebDavConfig(serverUrl = "http://192.168.1.10:5005/dav", remoteFolder = ""))
            fail("Cleartext LAN HTTP WebDAV must be rejected to match network_security_config")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        try {
            normalizeWebDavEndpoints(WebDavConfig(serverUrl = "http://example.com/dav/"))
            fail("Public HTTP WebDAV must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        try {
            normalizeWebDavEndpoints(WebDavConfig(remoteFolder = "../secret"))
            fail("Path traversal in remoteFolder must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun client_testUploadAndDownload_handlesWebDavMethodsAndAuth() = runBlocking {
        var storedPayload: String? = null
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val auth = req.header("Authorization")
                val (code, bodyText) = when {
                    auth.isNullOrBlank() -> 401 to ""
                    req.method == "PROPFIND" -> 207 to ""
                    req.method == "MKCOL" -> 405 to "" // Simulate Jianguoyun existing folder
                    req.method == "PUT" -> {
                        val buf = Buffer()
                        req.body?.writeTo(buf)
                        storedPayload = buf.readUtf8()
                        201 to ""
                    }
                    req.method == "GET" -> {
                        val data = storedPayload
                        if (data == null) 404 to "" else 200 to data
                    }
                    else -> 405 to ""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Mock")
                    .body(bodyText.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()

        val cfg = WebDavConfig(
            serverUrl = "https://dav.jianguoyun.com/dav/",
            username = "student@huel.edu.cn",
            appPassword = "app-password-1234",
            remoteFolder = "HUELPocket",
        )
        val client = WebDavSyncClient(mockClient)

        val testRes = client.testConnection(cfg)
        assertTrue("PROPFIND 207 should pass testConnection", testRes is WebDavSyncClient.Result.Ok)

        val sampleJson = """{"version":1,"tags":[],"sessions":[]}"""
        val upRes = client.uploadBackup(cfg, sampleJson)
        assertTrue("MKCOL 405 + PUT 201 should succeed", upRes is WebDavSyncClient.Result.Ok)

        val dlRes = client.downloadBackup(cfg)
        assertTrue("GET 200 should succeed", dlRes is WebDavSyncClient.Result.Ok)
        assertEquals("Downloaded JSON should match uploaded", sampleJson, (dlRes as WebDavSyncClient.Result.Ok).value)
    }

    @Test
    fun client_etagAndIfMatchConflict_returnsHttp412() = runBlocking {
        var currentEtag = "\"v1\""
        var storedPayload = """{"version":1,"tags":[],"sessions":[]}"""
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val respBuilder = Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .message("Mock")
                when (req.method) {
                    "MKCOL" -> respBuilder.code(405).body("".toResponseBody("text/plain".toMediaType()))
                    "GET" -> respBuilder
                        .code(200)
                        .header("ETag", currentEtag)
                        .body(storedPayload.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    "PUT" -> {
                        val ifMatch = req.header("If-Match")
                        if (ifMatch != null && ifMatch != currentEtag) {
                            respBuilder.code(412).body("".toResponseBody("text/plain".toMediaType()))
                        } else {
                            val buf = Buffer()
                            req.body?.writeTo(buf)
                            storedPayload = buf.readUtf8()
                            currentEtag = "\"v2\""
                            respBuilder.code(204).header("ETag", currentEtag)
                                .body("".toResponseBody("text/plain".toMediaType()))
                        }
                    }
                    else -> respBuilder.code(405).body("".toResponseBody("text/plain".toMediaType()))
                }.build()
            }
            .build()

        val cfg = WebDavConfig(
            serverUrl = "https://dav.jianguoyun.com/dav/",
            username = "student@huel.edu.cn",
            appPassword = "app-password-1234",
            remoteFolder = "HUELPocket",
        )
        val client = WebDavSyncClient(mockClient)

        val meta = client.downloadBackupWithMeta(cfg)
        assertTrue("downloadBackupWithMeta should succeed", meta is WebDavSyncClient.Result.Ok)
        assertEquals("ETag should be captured", "\"v1\"", (meta as WebDavSyncClient.Result.Ok).value.etag)

        val stalePut = client.uploadBackup(cfg, storedPayload, ifMatchEtag = "\"old\"")
        assertTrue("Stale If-Match should fail", stalePut is WebDavSyncClient.Result.Error)
        assertEquals("Stale If-Match should return HTTP 412", 412, (stalePut as WebDavSyncClient.Result.Error).httpCode)

        val freshPut = client.uploadBackup(cfg, storedPayload, ifMatchEtag = "\"v1\"")
        assertTrue("Matching If-Match should succeed", freshPut is WebDavSyncClient.Result.Ok)
    }
}
