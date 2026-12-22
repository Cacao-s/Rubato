package com.ruru.rubato.play

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayLayoutTest {
    @Test
    fun widePhoneKeepsSixteenByNineAndCentersHorizontally() {
        val layout = PlayLayout.fit(2400, 1080)
        assertEquals(1920f, layout.width, 0.01f)
        assertEquals(1080f, layout.height, 0.01f)
        assertEquals(240f, layout.left, 0.01f)
        assertEquals(0f, layout.top, 0.01f)
    }

    @Test
    fun tabletKeepsSixteenByNineAndCentersVertically() {
        val layout = PlayLayout.fit(2560, 1600)
        assertEquals(2560f, layout.width, 0.01f)
        assertEquals(1440f, layout.height, 0.01f)
        assertEquals(80f, layout.top, 0.01f)
    }

    @Test
    fun backgroundImageCoversTheScreenAndCropsTheMiddle() {
        // Pixel 4（19:9）：上下各裁約 7.9%
        assertArrayEquals(intArrayOf(0, 114, 2560, 1326), PlayLayout.fit(2280, 1080).backgroundCrop(2560, 1440))
        // 20:9 手機：上下各裁 10%
        assertArrayEquals(intArrayOf(0, 144, 2560, 1296), PlayLayout.fit(2400, 1080).backgroundCrop(2560, 1440))
        // 16:10 平板：左右各裁 5%
        assertArrayEquals(intArrayOf(128, 0, 2432, 1440), PlayLayout.fit(2560, 1600).backgroundCrop(2560, 1440))
        // 剛好 16:9：整張
        assertArrayEquals(intArrayOf(0, 0, 2560, 1440), PlayLayout.fit(1920, 1080).backgroundCrop(2560, 1440))
    }

    @Test
    fun convertsBothWays() {
        val layout = PlayLayout.fit(2400, 1080)
        assertEquals(240f + 960f, layout.screenX(0.5), 0.01f)
        assertEquals(0.5, layout.playX(1200f), 1e-6)
        assertEquals(0.25, layout.playY(270f), 1e-6)
        assertEquals(64.8f, layout.size(0.06), 0.01f)
    }
}
