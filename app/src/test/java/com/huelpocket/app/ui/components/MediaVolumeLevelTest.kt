package com.huelpocket.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 音量提醒分级的回归。
 *
 * ## 为什么阈值必须钉死
 *
 * 阈值定高了会直接害用户：提示音要听清就得调高媒体音量，
 * 调高之后切去看网课/视频就炸耳。所以「什么时候不该提醒」比「什么时候提醒」更重要。
 */
class MediaVolumeLevelTest {

    @Test
    fun `0 是静音`() {
        assertEquals(MediaVolumeLevel.MUTED, MediaVolumeLevel.of(0))
    }

    @Test
    fun `1 到 15 是偏低`() {
        for (p in 1..15) {
            assertEquals("percent=$p", MediaVolumeLevel.LOW, MediaVolumeLevel.of(p))
        }
    }

    @Test
    fun `16 起不再提醒`() {
        // 这条是「不诱导用户拉高音量」的守门断言：从 16% 开始必须闭嘴
        assertEquals(MediaVolumeLevel.OK, MediaVolumeLevel.of(16))
        assertEquals(MediaVolumeLevel.OK, MediaVolumeLevel.of(20))
        assertEquals(MediaVolumeLevel.OK, MediaVolumeLevel.of(60))
        assertEquals(MediaVolumeLevel.OK, MediaVolumeLevel.of(100))
    }

    @Test
    fun `边界 15 与 16 分属两档`() {
        assertEquals(MediaVolumeLevel.LOW, MediaVolumeLevel.of(15))
        assertEquals(MediaVolumeLevel.OK, MediaVolumeLevel.of(16))
    }

    @Test
    fun `异常输入不越界`() {
        // 音量读取失败时上层会传 100；负数不该被当成静音警告刷屏
        assertEquals(MediaVolumeLevel.MUTED, MediaVolumeLevel.of(-1))
        assertEquals(MediaVolumeLevel.OK, MediaVolumeLevel.of(101))
    }
}
