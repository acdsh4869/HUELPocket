package com.huelpocket.app.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiPrefsDefaultsTest {

    @Test
    fun `Bento 外观偏好四项构造默认值`() {
        val prefs = UiPrefs()

        assertEquals(240f, prefs.accentHue, 0f)
        assertTrue("环境壁纸默认开", prefs.ambientWallpaperEnabled)
        assertFalse("动态取色默认关", prefs.useDynamicColor)
        assertTrue("宋体标题默认开", prefs.serifTitles)
    }
}
