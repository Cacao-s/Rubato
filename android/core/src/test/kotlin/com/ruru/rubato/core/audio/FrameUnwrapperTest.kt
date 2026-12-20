package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Test

private const val WRAP = 1L shl 32

class FrameUnwrapperTest {
    @Test
    fun passesThroughBeforeWrap() {
        val u = FrameUnwrapper()
        assertEquals(0, u.unwrap(0))
        assertEquals(1_000, u.unwrap(1_000))
        assertEquals(44_100, u.unwrap(44_100))
    }

    @Test
    fun keepsCountingAfterWrap() {
        val u = FrameUnwrapper(WRAP - 100)
        assertEquals(WRAP - 50, u.unwrap(WRAP - 50))
        assertEquals(WRAP + 30, u.unwrap(30))
        assertEquals(WRAP + 5_000, u.unwrap(5_000))
        assertEquals(WRAP + (1L shl 31), u.unwrap(1L shl 31))
        assertEquals(2 * WRAP - 10, u.unwrap(WRAP - 10))
        assertEquals(2 * WRAP + 7, u.unwrap(7))
    }

    /** `getPlaybackHeadPosition()` 回傳 int，超過 2^31 會是負數；當成無號 32 位處理。 */
    @Test
    fun acceptsSignedIntHeadPosition() {
        val u = FrameUnwrapper(Int.MAX_VALUE.toLong() - 10)
        assertEquals(Int.MAX_VALUE.toLong() + 1, u.unwrap(Int.MIN_VALUE.toLong()))
        assertEquals(WRAP - 1, u.unwrap((-1).toLong()))
        assertEquals(WRAP + 3, u.unwrap(3))
    }

    @Test
    fun smallBackwardJitterIsNotAWrap() {
        val u = FrameUnwrapper()
        assertEquals(10_000, u.unwrap(10_000))
        assertEquals(9_990, u.unwrap(9_990))
        assertEquals(10_020, u.unwrap(10_020))
    }

    @Test
    fun smallBackwardJitterRightAfterWrapGoesBackAcrossIt() {
        val u = FrameUnwrapper(WRAP - 5)
        assertEquals(WRAP + 3, u.unwrap(3))
        assertEquals(WRAP - 2, u.unwrap(WRAP - 2))
        assertEquals(WRAP + 8, u.unwrap(8))
    }
}
