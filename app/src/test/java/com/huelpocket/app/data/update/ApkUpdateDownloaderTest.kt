package com.huelpocket.app.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 应用内 APK 下载器纯逻辑与安全边界回归测试。
 */
class ApkUpdateDownloaderTest {

    @Test
    fun allowedUrls_acceptsTrustedMirrorXiaofeijiAndGithubHosts() {
        assertTrue(
            "自建 Cloudflare Pages 直链入口必须放行",
            isAllowedApkDownloadUrl("https://huelpocket-dl.pages.dev/s/q4gugKkX"),
        )
        assertTrue(
            "小飞机官方下载子域 feejii.com 必须放行",
            isAllowedApkDownloadUrl("https://dl-e.feejii.com/2026/12/14/app.gz?sign=abc"),
        )
        assertTrue(
            "小飞机官方下载子域 feijix.com 必须放行",
            isAllowedApkDownloadUrl("https://dl1.feijix.com/file/app.apk"),
        )
        assertTrue(
            "GitHub Release 附件地址必须放行",
            isAllowedApkDownloadUrl("https://github.com/acdsh4869/HUELPocket/releases/download/v0.18.1/app-release-0.18.1.apk"),
        )
        assertTrue(
            "GitHub 对象存储重定向地址必须放行",
            isAllowedApkDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/123"),
        )
    }

    @Test
    fun allowedUrls_rejectsHttpThirdPartyUserInfoAndControlHosts() {
        assertFalse(
            "明文 http 必须拦截",
            isAllowedApkDownloadUrl("http://huelpocket-dl.pages.dev/s/q4gugKkX"),
        )
        assertFalse(
            "小飞机网页控制域 www/share/api 不得当作文件下载源",
            isAllowedApkDownloadUrl("https://www.feejii.com/s/q4gugKkX"),
        )
        assertFalse(
            "share.feijipan.com 登录页不得放行",
            isAllowedApkDownloadUrl("https://share.feijipan.com/s/q4gugKkX"),
        )
        assertFalse(
            "api.feijipan.com 接口域不得放行",
            isAllowedApkDownloadUrl("https://api.feijipan.com/ws/file/redirect"),
        )
        assertFalse(
            "未知第三方域名重定向必须拦截",
            isAllowedApkDownloadUrl("https://evil.example.com/fake.apk"),
        )
        assertFalse(
            "userInfo 域名混淆必须拦截",
            isAllowedApkDownloadUrl("https://huelpocket-dl.pages.dev@evil.example.com/s/q4gugKkX"),
        )
        assertFalse(
            "非默认端口必须拦截",
            isAllowedApkDownloadUrl("https://huelpocket-dl.pages.dev:8443/s/q4gugKkX"),
        )
    }

    @Test
    fun candidateSources_prefersDirectMirrorBeforeGithubFallback() {
        val release = AppRelease(
            version = "0.18.2",
            notes = "",
            pageUrl = "https://github.com/acdsh4869/HUELPocket/releases/tag/v0.18.2",
            downloadUrl = "https://github.com/acdsh4869/HUELPocket/releases/download/v0.18.2/app.apk",
            directMirrorUrl = "https://huelpocket-dl.pages.dev/s/q4gugKkX",
        )
        val sources = buildApkCandidateSources(release)
        assertEquals("应包含直链与 GitHub 两个候选源", 2, sources.size)
        assertEquals("国内高速直链应排第一顺位", "国内高速直链", sources[0].label)
        assertEquals("GitHub 源应排第二顺位作自动回退", "GitHub 源", sources[1].label)
    }

    @Test
    fun sanitizeApkFileName_preventsPathTraversal() {
        assertEquals(
            "常规版本号应生成干净文件名",
            "huelpocket-v0.18.2.apk",
            sanitizeApkFileName("v0.18.2"),
        )
        val sanitized = sanitizeApkFileName("../../evil/0.18.2")
        assertFalse("清洗后的文件名不得包含斜杠", sanitized.contains('/'))
        assertFalse("清洗后的文件名不得包含反斜杠", sanitized.contains('\\'))
        assertTrue("应以 huelpocket-v 开头且以 .apk 结尾", sanitized.startsWith("huelpocket-v") && sanitized.endsWith(".apk"))
    }

    @Test
    fun progressAndFormatting_handlesIndeterminateAndClamping() {
        assertNull("总大小未知时应返回 null 以触发不定态动效", computeDownloadProgress(1024L, -1L))
        assertNull("总大小为 0 时应返回 null", computeDownloadProgress(0L, 0L))
        assertEquals("一半进度应为 0.5f", 0.5f, computeDownloadProgress(500L, 1000L)!!, 0.0001f)
        assertEquals("超界进度应钳制在 1.0f", 1f, computeDownloadProgress(1500L, 1000L)!!, 0.0001f)

        assertEquals("MB 级大小应保留一位小数", "11.8 MB", formatByteSize(12_341_816L))
        assertEquals("KB 级大小应取整显示", "512 KB", formatByteSize(512L * 1024L))
        assertEquals("MB/s 速率应保留一位小数", "4.2 MB/s", formatTransferSpeed(4.2 * 1024.0 * 1024.0))
        assertEquals("零速率应返回空串", "", formatTransferSpeed(0.0))
    }

    @Test
    fun zipHeaderAndArchiveMetadata_blocksHtmlSpoofWrongPkgAndDowngrade() {
        assertTrue(
            "标准 ZIP/APK 魔数 PK\\x03\\x04 必须通过",
            isValidZipApkHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14)),
        )
        assertFalse(
            "HTML 错误页头部必须被拦截",
            isValidZipApkHeader("<!DOCTYPE html>".toByteArray()),
        )
        assertFalse(
            "过短字节数组必须被拦截",
            isValidZipApkHeader(byteArrayOf(0x50, 0x4B)),
        )

        assertNull(
            "包名一致且新版本更高应通过校验",
            validateApkArchiveMetadata("com.huelpocket.app", 100L, "com.huelpocket.app", 99L),
        )
        assertNotNull(
            "包名不一致（非本应用）必须拒绝",
            validateApkArchiveMetadata("com.other.app", 100L, "com.huelpocket.app", 99L),
        )
        assertNotNull(
            "版本降级必须拒绝",
            validateApkArchiveMetadata("com.huelpocket.app", 98L, "com.huelpocket.app", 99L),
        )
        assertNotNull(
            "解析为空包名必须拒绝",
            validateApkArchiveMetadata(null, 100L, "com.huelpocket.app", 99L),
        )
    }
}
