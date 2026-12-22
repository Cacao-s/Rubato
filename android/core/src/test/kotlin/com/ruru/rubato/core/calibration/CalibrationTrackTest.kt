package com.ruru.rubato.core.calibration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationTrackTest {
    @Test
    fun `節拍從 1 秒開始，每拍 60 除以 BPM 秒`() {
        assertEquals(1_000_000L, CalibrationTrack.beatTimeUs(0))
        assertEquals(1_000_000L + CalibrationParams.BEAT_INTERVAL_US, CalibrationTrack.beatTimeUs(1))
        assertEquals(CalibrationTrack.BEAT_COUNT, CalibrationTrack.beatTimesMs.size)
        assertEquals(1000.0, CalibrationTrack.beatTimesMs.first(), 1e-9)
    }

    @Test
    fun `畫出來的聲音在拍點有聲、其餘靜音`() {
        val rate = 48_000
        val pcm = CalibrationTrack.render(rate)
        assertEquals((CalibrationTrack.lengthUs * rate / 1_000_000L).toInt() * 2, pcm.size)
        for (beat in 0 until CalibrationTrack.BEAT_COUNT) {
            val start = (CalibrationTrack.beatTimeUs(beat) * rate / 1_000_000L).toInt() * 2
            var peak = 0
            for (i in start until start + 400) peak = maxOf(peak, kotlin.math.abs(pcm[i].toInt()))
            assertTrue("beat $beat is silent", peak > 1000)
        }
        // 第一拍之前整段靜音
        for (i in 0 until (rate * 2 * 0.9).toInt()) assertEquals(0, pcm[i].toInt())
    }

    @Test
    fun `一次校正約十秒內完成`() {
        val tapSeconds = CalibrationParams.TAP_COUNT * CalibrationParams.BEAT_INTERVAL_US / 1_000_000.0
        assertTrue(tapSeconds < 10)
    }
}
