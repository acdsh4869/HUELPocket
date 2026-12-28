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

        val lanEp = normalizeWebDavEndpoints(
            WebDavConfig(serverUrl = "http://192.168.1.10:5005/dav", remoteFolder = ""),
        )
        assertEquals("Private LAN HTTP should be allowed", "http://192.168.1.10:5005/dav/HUELPocket/", lanEp.folderUrl)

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
}
