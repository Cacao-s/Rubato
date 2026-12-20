package com.ruru.rubato.play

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
    fun convertsBothWays() {
        val layout = PlayLayout.fit(2400, 1080)
        assertEquals(240f + 960f, layout.screenX(0.5), 0.01f)
        assertEquals(0.5, layout.playX(1200f), 1e-6)
        assertEquals(0.25, layout.playY(270f), 1e-6)
        assertEquals(64.8f, layout.size(0.06), 0.01f)
    }
}
