package com.huelpocket.app.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 检测更新的纯逻辑回归：版本比较 + 红点判定 + 蓝奏云镜像地址校验。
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

    // ── mirrorUrl：蓝奏云只是下载入口，地址不合法就当没配置，绝不影响 GitHub ──

    @Test
    fun `镜像_合法http地址才返回`() {
        assertEquals(
            "https://a.lanzoue.com/b123456",
            AppUpdate.mirrorUrl("https://a.lanzoue.com/b123456"),
        )
        // 首尾空白不算非法
        assertEquals(
            "http://a.lanzoue.com/b123456",
            AppUpdate.mirrorUrl("  http://a.lanzoue.com/b123456  "),
        )
    }

    @Test
    fun `镜像_空或非法地址一律当未配置`() {
        assertNull(AppUpdate.mirrorUrl(""))
        assertNull(AppUpdate.mirrorUrl("   "))
        assertNull(AppUpdate.mirrorUrl("lanzoue.com/b123456"))
        assertNull(AppUpdate.mirrorUrl("ftp://a.lanzoue.com/b123456"))
        assertNull(AppUpdate.mirrorUrl("https://"))
        assertNull(AppUpdate.mirrorUrl("https://a b/c"))
    }

    @Test
    fun `镜像_内置常量要么没配要么是完整地址`() {
        // 半截地址比空着更糟：空着只是少一个按钮，写坏了会误导用户
        assertTrue(LANZOU_MIRROR_URL.isBlank() || AppUpdate.mirrorUrl() != null)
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
        assertNull(release?.downloadUrl)
    }
}
