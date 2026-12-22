package com.ruru.rubato.prototype

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameStatsTest {
    private val period = 16_666_667L

    @Test
    fun countsMissedVsyncsAsDroppedFrames() {
        val stats = FrameStats()
        var t = 1_000_000_000L
        repeat(10) {
            stats.onFrame(t, period, 2_000_000, 3_000_000)
            t += period
        }
        // 跳過兩個 vsync
        t += 2 * period
        stats.onFrame(t, period, 2_000_000, 3_000_000)
        val summary = stats.summary()
        assertEquals(11, summary.frames)
        assertEquals(2, summary.dropped)
    }

    @Test
    fun aBreakInTheSequenceIsNotCountedAsDropped() {
        val stats = FrameStats()
        stats.onFrame(1_000_000_000L, period, 1_000_000, 1_000_000)
        stats.breakSequence()
        stats.onFrame(9_000_000_000L, period, 1_000_000, 1_000_000)
        assertEquals(0, stats.summary().dropped)
    }

    @Test
    fun timeWhileStoppedIsNotCountedInFps() {
        // 暫停時畫面停住不畫（修正 I），回來後的 FPS 只算有在畫的那幾段
        val stats = FrameStats()
        var t = 1_000_000_000L
        repeat(10) {
            stats.onFrame(t, period, 1_000_000, 1_000_000)
            t += period
        }
        stats.breakSequence()
        t += 30_000_000_000L
        repeat(10) {
            stats.onFrame(t, period, 1_000_000, 1_000_000)
            t += period
        }
        val summary = stats.summary()
        assertEquals(20, summary.frames)
        assertEquals(0, summary.dropped)
        assertEquals(60.0, summary.fps, 0.1)
        assertEquals(18 * period / 1e9, summary.seconds, 1e-9)
    }

    @Test
    fun percentilesComeFromTheDrawTimes() {
        val stats = FrameStats()
        var t = 0L
        for (ms in 1..100) {
            t += period
            stats.onFrame(t, period, ms * 1_000_000L, ms * 2_000_000L)
        }
        val summary = stats.summary()
        assertEquals(50.5, summary.drawAvgMs, 1e-9)
        assertEquals(100.0, summary.drawMaxMs, 1e-9)
        assertEquals(95.0, summary.drawP95Ms, 1.0)
        assertEquals(200.0, summary.totalMaxMs, 1e-9)
        assertEquals(60.0, summary.fps, 0.1)
    }
}
