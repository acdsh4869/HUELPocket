package com.huelpocket.app.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 检测更新的纯逻辑回归：版本比较 + 红点判定 + 国内高速直链白名单提取。
 * 定义都在 AppUpdate（纯 Kotlin），这里钉的是对外承诺的行为。
 */
class AppUpdateTest {

    // ── compareVersions：语义比较，前缀 v 自动剥，短段补 0 ─────────────────

    @Test
    fun `比较_新版大于当前`() {
        assertEquals(1, AppUpdate.compareVersions("0.33.0", "0.32.5"))
        assertEquals(-1, AppUpdate.compareVersions("0.32.5", "0.33.0"))
        // 本地 versionName 没有v 前缀，tag常见的 v 前缀也能比
        assertEquals(1, AppUpdate.compareVersions("v0.33.0", "0.32.5"))
        assertEquals(1, AppUpdate.compareVersions("V0.33.0", "0.32.5"))
    }

    @Test
    fun `比较_相等与段数不齐`() {
        assertEquals(0, AppUpdate.compareVersions("0.32.5", "0.32.5"))
        // 短段补 0："0.33" 与 "0.33.0" 同义
        assertEquals(0, AppUpdate.compareVersions("0.33", "0.33.0"))
        assertEquals(0, AppUpdate.compareVersions(null, null))
        assertEquals(0, AppUpdate.compareVersions("", ""))
    }

    @Test
    fun `比较_非法段按0处理不抛异常`() {
        // tag 里偶尔会带尾巴（"0.33.0-rc1"）：数字前缀截断拿值，其余当 0
        assertEquals(1, AppUpdate.compareVersions("0.33.0-rc1", "0.32.5"))
        // 段首不是数字 → 该段 0；比大小看更前面的段
        assertEquals(1, AppUpdate.compareVersions("1.0", "0.x.1"))
    }

    @Test
    fun `比较_预发后缀_rc小于正式`() {
        // 核心场景：装了 rc1 的用户，正式 0.33.0 发布后必须能看到红点
        assertEquals(-1, AppUpdate.compareVersions("0.33.0-rc1", "0.33.0"))
        assertEquals(1, AppUpdate.compareVersions("0.33.0", "0.33.0-rc1"))
        assertEquals(0, AppUpdate.compareVersions("0.33.0-rc1", "0.33.0-rc1"))
        // rc 之间比后缀数字
        assertEquals(-1, AppUpdate.compareVersions("0.33.0-rc1", "0.33.0-rc2"))
        // 数字段有差时后缀不参与
        assertEquals(-1, AppUpdate.compareVersions("0.32.9-rc2", "0.33.0-rc1"))
    }

    // ── shouldShowDot：红点状态机 ───────────────────────────────────────

    @Test
    fun `红点_有新版才亮`() {
        assertTrue(AppUpdate.shouldShowDot("0.32.5", "0.33.0", muted = null))
        assertFalse(AppUpdate.shouldShowDot("0.33.0", "0.33.0", muted = null))
        assertFalse(AppUpdate.shouldShowDot("0.33.0", "0.32.5", muted = null))
        // 远端还没查到过（null）：红点不亮 —— 不确定的事不吓唬人
        assertFalse(AppUpdate.shouldShowDot("0.32.5", latest = null, muted = null))
    }

    @Test
    fun `红点_屏蔽只认具体版本`() {
        // 屏蔽 0.33.0 后，再拉到 0.33.0 不亮
        assertFalse(AppUpdate.shouldShowDot("0.32.5", "0.33.0", muted = "0.33.0"))
        // 但出了更新的 0.34.0，照样亮（屏蔽不等于一键关提醒）
        assertTrue(AppUpdate.shouldShowDot("0.32.5", "0.34.0", muted = "0.33.0"))
        // 屏蔽的版本比远端旧（用户从老版本直接来的）：照样亮
        val latest = "0.34.0"
        assertTrue(AppUpdate.shouldShowDot("0.32.5", latest, muted = "0.32.9"))
    }

    // ── mirrorUrl & extractDirectMirrorUrl：地址不合法就当没配置，绝不影响 GitHub ──

    @Test
    fun `镜像_合法http地址才返回`() {
        assertEquals(
            "合法 https 地址应原样返回",
            "https://huelpocket-dl.pages.dev/s/KUgu1MQC",
            AppUpdate.mirrorUrl("https://huelpocket-dl.pages.dev/s/KUgu1MQC"),
        )
        // 首尾空白不算非法
        assertEquals(
            "首尾空白应自动裁剪后返回",
            "http://example.com/a.apk",
            AppUpdate.mirrorUrl("  http://example.com/a.apk  "),
        )
    }

    @Test
    fun `镜像_空或非法地址一律当未配置`() {
        assertNull("空串应返回 null", AppUpdate.mirrorUrl(""))
        assertNull("纯空白应返回 null", AppUpdate.mirrorUrl("   "))
        assertNull("缺协议头应返回 null", AppUpdate.mirrorUrl("huelpocket-dl.pages.dev/s/KUgu1MQC"))
        assertNull("非 http(s) 协议应返回 null", AppUpdate.mirrorUrl("ftp://huelpocket-dl.pages.dev/s/KUgu1MQC"))
        assertNull("缺 host 应返回 null", AppUpdate.mirrorUrl("https://"))
        assertNull("含空格非法 URL 应返回 null", AppUpdate.mirrorUrl("https://a b/c"))
    }

    @Test
    fun `直链白名单_内置域名常量必须为正式 pages_dev 域名`() {
        assertEquals(
            "内置直链白名单域名应指向已部署的 Cloudflare Pages 域名",
            "huelpocket-dl.pages.dev",
            DIRECT_MIRROR_HOST,
        )
    }

    @Test
    fun `直链提取_支持裸链与带提取码及Markdown格式`() {
        val bodyPlain = """
            ## 本次更新
            - 新功能

            ## 下载
            - 国内高速直链：https://huelpocket-dl.pages.dev/s/KUgu1MQC?code=huel
        """.trimIndent()
        assertEquals(
            "应从 Release 下载段提取完整直链含 code 参数",
            "https://huelpocket-dl.pages.dev/s/KUgu1MQC?code=huel",
            AppUpdate.extractDirectMirrorUrl(bodyPlain),
        )

        val bodyMarkdown = "下载：[国内高速直链](https://huelpocket-dl.pages.dev/s/ZPgtkDzh?pwd=1234&idx=1)。"
        assertEquals(
            "应支持 Markdown 链接并剥离尾部括号和中文句号",
            "https://huelpocket-dl.pages.dev/s/ZPgtkDzh?pwd=1234&idx=1",
            AppUpdate.extractDirectMirrorUrl(bodyMarkdown),
        )

        val bodyShort = "直链 `https://huelpocket-dl.pages.dev/KUgu1MQC#top`."
        assertEquals(
            "应支持短路径 /<shareId> 并剥离 fragment 与尾部标点",
            "https://huelpocket-dl.pages.dev/KUgu1MQC",
            AppUpdate.extractDirectMirrorUrl(bodyShort),
        )
    }

    @Test
    fun `直链提取_拒绝非白名单域名与非法路径参数`() {
        assertNull(
            "不得匹配第三方域名",
            AppUpdate.extractDirectMirrorUrl("https://evil.example.com/s/KUgu1MQC"),
        )
        assertNull(
            "不得被伪装后缀子域名绕过",
            AppUpdate.extractDirectMirrorUrl("https://huelpocket-dl.pages.dev.evil.com/s/KUgu1MQC"),
        )
        assertNull(
            "不得被伪装前缀域名绕过",
            AppUpdate.extractDirectMirrorUrl("https://fake-huelpocket-dl.pages.dev/s/KUgu1MQC"),
        )
        assertNull(
            "不得放行明文 http 链接",
            AppUpdate.extractDirectMirrorUrl("http://huelpocket-dl.pages.dev/s/KUgu1MQC"),
        )
        assertNull(
            "不得放行 userInfo 混淆链接",
            AppUpdate.extractDirectMirrorUrl("https://huelpocket-dl.pages.dev@evil.com/s/KUgu1MQC"),
        )
        assertNull(
            "根路径无 shareId 不得采纳",
            AppUpdate.extractDirectMirrorUrl("https://huelpocket-dl.pages.dev/"),
        )
        assertNull(
            "robots.txt 非分享路径不得采纳",
            AppUpdate.extractDirectMirrorUrl("https://huelpocket-dl.pages.dev/robots.txt"),
        )
        assertNull(
            "含非白名单查询参数 url= 不得采纳",
            AppUpdate.extractDirectMirrorUrl("https://huelpocket-dl.pages.dev/s/KUgu1MQC?url=https://evil.com"),
        )
        assertNull(
            "idx 越界不得采纳",
            AppUpdate.extractDirectMirrorUrl("https://huelpocket-dl.pages.dev/s/KUgu1MQC?idx=999"),
        )
    }

    // ── summarizeNotes：弹窗只放“对我有什么用”，不放地址/密码/测试数字 ──

    private val realBody = """
        ## 更新内容

        ### 修复：点「开始」后启动音不响（重要）
        - 根因：启动音被误判成静音条目
        - 现在用显式条目类型区分

        ### 质量
        - 单元测试 333 条通过
        - Lint 0 error

        ## 下载

        - 本页附件 `app-release-0.15.22.apk`（覆盖安装，数据不丢）
        - 国内镜像：https://huelpocket.lanzoue.com/b01i5ze71i （访问密码：hn09）
    """.trimIndent()

    @Test
    fun `摘要_去掉密码与下载段`() {
        val s = AppUpdate.summarizeNotes(realBody)
        assertFalse("密码绝不能出现在弹窗", s.contains("hn09"))
        assertFalse(s.contains("密码"))
        assertFalse("下载段之后整段不要", s.contains("app-release"))
        assertFalse("裸链接不占地方", s.contains("https://"))
    }

    @Test
    fun `摘要_去掉质量段`() {
        val s = AppUpdate.summarizeNotes(realBody)
        assertFalse("测试条数是给开发者看的", s.contains("333"))
        assertFalse(s.contains("Lint"))
    }

    @Test
    fun `摘要_保留标题与条目并去掉 markdown 记号`() {
        val s = AppUpdate.summarizeNotes(realBody)
        assertTrue(s.contains("更新内容"))
        assertTrue(s.contains("启动音不响"))
        assertTrue("列表项要变成圆点", s.contains("• "))
        assertFalse("不该残留井号", s.contains("#"))
        assertFalse("不该残留星号", s.contains("**"))
    }

    @Test
    fun `摘要_限制行数`() {
        val long = (1..40).joinToString("\n") { "- 第 $it 条" }
        val s = AppUpdate.summarizeNotes(long, maxLines = 5)
        assertEquals(5, s.lines().size)
    }

    @Test
    fun `摘要_空正文返回空串`() {
        assertEquals("", AppUpdate.summarizeNotes(""))
        assertEquals("", AppUpdate.summarizeNotes("   \n  "))
    }

    @Test
    fun `摘要_只有下载段时返回空串`() {
        // 弹窗会用「（这次 release 没写更新说明）」兜底，不能把附件名当说明显示
        val s = AppUpdate.summarizeNotes("## 下载\n- app-release.apk\n- 访问密码：x")
        assertEquals("", s)
    }

    @Test
    fun `摘要_卸载重装提示不能被当成下载段截掉`() {
        // 回归：「## 重要：本次需要卸载重装一次」含「安装」二字，
        // 早期用「下载|安装」做截断关键词，把整篇说明都截没了
        val body = """
            ## ⚠️ 重要：本次需要卸载重装一次
            - 旧版用户需先卸载

            ## 本次更新
            - 修复启动音不响

            ## 下载
            - 附件 `app-release.apk`
        """.trimIndent()
        val s = AppUpdate.summarizeNotes(body)
        assertTrue("升级提示必须保留", s.contains("卸载重装"))
        assertTrue(s.contains("修复启动音不响"))
        assertFalse("下载段仍要截掉", s.contains("app-release"))
    }

    // ── parseReleaseJson：容忍 JsonNull / 非数组 / 非法下载链接 ───────────

    @Test
    fun `解析_body与assets与downloadUrl为JsonNull时不输出字面量null`() {
        val raw = """
            {
              "tag_name": "v0.16.1",
              "body": null,
              "html_url": null,
              "assets": null
            }
        """.trimIndent()
        val release = AppReleaseClient.parseReleaseJson(raw)
        assertEquals("0.16.1", release?.version)
        assertEquals("", release?.notes)
        assertEquals("https://github.com/acdsh4869/HUELPocket/releases/latest", release?.pageUrl)
        assertNull(release?.downloadUrl)
    }

    @Test
    fun `解析_asset下载链接为null或非法地址时回退为null`() {
        val raw = """
            {
              "tag_name": "v0.16.1",
              "body": "- 修复问题",
              "html_url": "https://github.com/acdsh4869/HUELPocket/releases/tag/v0.16.1",
              "assets": [
                {"name": "app-release-0.16.1.apk", "browser_download_url": null}
              ]
            }
        """.trimIndent()
        val release = AppReleaseClient.parseReleaseJson(raw)
        assertEquals("0.16.1", release?.version)
        assertEquals("- 修复问题", release?.notes)
        assertNull("非法 downloadUrl 应回退 null", release?.downloadUrl)
        assertNull("正文无直链时 directMirrorUrl 应为 null", release?.directMirrorUrl)
    }

    @Test
    fun `解析_从Release正文自动提取白名单直链且摘要仍过滤下载段`() {
        val raw = """
            {
              "tag_name": "v0.18.0",
              "body": "## 本次更新\n- 滚轮选择器\n\n## 下载\n- 国内高速直链：https://huelpocket-dl.pages.dev/s/KUgu1MQC?code=huel\n",
              "html_url": "https://github.com/acdsh4869/HUELPocket/releases/tag/v0.18.0",
              "assets": [
                {"name": "app-release-0.18.0.apk", "browser_download_url": "https://github.com/acdsh4869/HUELPocket/releases/download/v0.18.0/app-release-0.18.0.apk"}
              ]
            }
        """.trimIndent()
        val release = AppReleaseClient.parseReleaseJson(raw)
        assertEquals(
            "应解析出白名单国内高速直链",
            "https://huelpocket-dl.pages.dev/s/KUgu1MQC?code=huel",
            release?.directMirrorUrl,
        )
        val summary = AppUpdate.summarizeNotes(release?.notes.orEmpty())
        assertTrue("摘要应保留更新内容", summary.contains("滚轮选择器"))
        assertFalse("摘要不应暴露直链地址", summary.contains("huelpocket-dl.pages.dev"))
    }

    @Test
    fun `解析_releases_latest_302重定向回退能提取版本号并拒绝非tag地址`() {
        val ok = AppReleaseClient.parseReleaseFromRedirectLocation(
            "https://github.com/acdsh4869/HUELPocket/releases/tag/v0.18.2",
        )
        assertEquals("302 Location 应正确提取版本号", "0.18.2", ok?.version)
        assertEquals(
            "回退源应拼出对应版本 APK 下载链接",
            "https://github.com/acdsh4869/HUELPocket/releases/download/v0.18.2/app-release-0.18.2.apk",
            ok?.downloadUrl,
        )
        assertNull(
            "非 tag 重定向路径应返回 null",
            AppReleaseClient.parseReleaseFromRedirectLocation("https://github.com/acdsh4869/HUELPocket/releases"),
        )
        assertNull(
            "空白 Location 应返回 null",
            AppReleaseClient.parseReleaseFromRedirectLocation("   "),
        )
    }
}
