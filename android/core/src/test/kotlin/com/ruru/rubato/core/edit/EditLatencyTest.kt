package com.ruru.rubato.core.edit

import com.ruru.rubato.core.audio.ClockSnapshot
import com.ruru.rubato.core.audio.SongClock
import com.ruru.rubato.core.audio.SpeedMap
import org.junit.Assert.assertEquals
import org.junit.Test

class EditLatencyTest {
    private val rate = 44_100

    private fun normalClock(startSongUs: Long): SongClock {
        val snapshot = ClockSnapshot.running(anchorNanos = 0, anchorSongUs = startSongUs)
        return SongClock { snapshot.songTimeAt(it) }
    }

    private fun slowClock(startSongUs: Long, speed: Double): SongClock {
        val map = SpeedMap(startSourceFrame = startSongUs * rate / 1_000_000, speed = speed, sampleRate = rate)
        val snapshot = ClockSnapshot.running(anchorNanos = 0, anchorSongUs = 0)
        return SongClock { map.sourceUsAt(snapshot.songTimeAt(it)) }
    }

    @Test
    fun `normal speed takes the whole correction off the song time`() {
        val clock = normalClock(startSongUs = 10_000_000)
        val pressNanos = 2_000_000_000L
        assertEquals(12_000_000L, clock.songTimeAt(pressNanos))
        assertEquals(11_970_000L, EditLatency.songUsAt(clock, pressNanos, 30))
        assertEquals(11_640_000L, EditLatency.songUsAt(clock, pressNanos, 360))
    }

    @Test
    fun `half speed takes off only half of the correction in song time`() {
        val clock = slowClock(startSongUs = 10_000_000, speed = 0.5)
        val pressNanos = 2_000_000_000L
        assertEquals(11_000_000L, clock.songTimeAt(pressNanos))
        assertEquals(10_820_000L, EditLatency.songUsAt(clock, pressNanos, 360))
    }

    @Test
    fun `three quarter speed scales the correction by the speed`() {
        val clock = slowClock(startSongUs = 0, speed = 0.75)
        val pressNanos = 4_000_000_000L
        assertEquals(3_000_000L, clock.songTimeAt(pressNanos))
        assertEquals(3_000_000L - 270_000L, EditLatency.songUsAt(clock, pressNanos, 360))
    }

    @Test
    fun `a frozen clock stays where it is`() {
        val snapshot = ClockSnapshot.frozen(5_000_000)
        assertEquals(5_000_000L, EditLatency.songUsAt({ snapshot.songTimeAt(it) }, 1_000_000_000L, 360))
    }
}
