package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MS = 1_000_000L
private const val SEC = 1_000_000_000L

class ClockSnapshotTest {
    @Test
    fun frozenAlwaysReturnsSameTime() {
        val clock = ClockSnapshot.frozen(1_234_567)
        assertFalse(clock.running)
        assertEquals(1_234_567, clock.songTimeAt(0))
        assertEquals(1_234_567, clock.songTimeAt(99 * SEC))
    }

    /** 找不到音樂時（WD-05）就是這條：照系統時鐘走，也能往回問。 */
    @Test
    fun runningFollowsSystemClock() {
        val clock = ClockSnapshot.running(anchorNanos = 10 * SEC, anchorSongUs = -2_000_000)
        assertTrue(clock.running)
        assertEquals(-2_000_000, clock.songTimeAt(10 * SEC))
        assertEquals(-1_000_000, clock.songTimeAt(11 * SEC))
        assertEquals(500, clock.songTimeAt(12 * SEC + 500_000))
        assertEquals(-2_005_000, clock.songTimeAt(10 * SEC - 5 * MS))
    }

    @Test
    fun correctionShrinksAtSlewRateThenStops() {
        val line = ClockSnapshot.running(0, 0)
        val corrected = line.withCorrection(correctionUs = 15_000, startNanos = SEC, slewUsPerSecond = 10_000)
        assertEquals(15_000, corrected.correctionAt(0))
        assertEquals(15_000, corrected.correctionAt(SEC))
        assertEquals(10_000, corrected.correctionAt(SEC + 500 * MS))
        assertEquals(5_000, corrected.correctionAt(2 * SEC))
        assertEquals(0, corrected.correctionAt(2 * SEC + 500 * MS))
        assertEquals(0, corrected.correctionAt(60 * SEC))
        assertEquals(2_000_000 + 5_000, corrected.songTimeAt(2 * SEC))
    }

    @Test
    fun negativeCorrectionShrinksTowardZeroToo() {
        val corrected = ClockSnapshot.running(0, 0).withCorrection(-8_000, 0, 10_000)
        assertEquals(-8_000, corrected.correctionAt(0))
        assertEquals(-3_000, corrected.correctionAt(500 * MS))
        assertEquals(0, corrected.correctionAt(800 * MS))
        assertEquals(0, corrected.correctionAt(SEC))
    }
}
