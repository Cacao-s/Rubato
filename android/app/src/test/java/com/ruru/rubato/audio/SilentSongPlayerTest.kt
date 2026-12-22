package com.ruru.rubato.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MS = 1_000_000L

/** 找不到音樂時（WD-05）照系統時鐘推算，起點在開始、繼續、拖時間軸時重記（D-33）。 */
class SilentSongPlayerTest {
    private var now = 100_000 * MS
    private val player = SilentSongPlayer { now }

    @Test
    fun hasNoAudioAndStartsPaused() {
        assertFalse(player.hasAudio)
        assertFalse(player.isPlaying)
        assertEquals(0, player.songTimeAt(now))
    }

    @Test
    fun followsSystemClockFromStartPosition() {
        player.playFrom(-3_000_000)
        assertTrue(player.isPlaying)
        assertTrue(player.isClockLocked)
        assertEquals(-3_000_000, player.songTimeAt(now))
        assertEquals(-2_000_000, player.songTimeAt(now + 1_000 * MS))
        assertEquals(-3_016_000, player.songTimeAt(now - 16 * MS))
    }

    @Test
    fun pauseFreezesAndResumeRewinds() {
        player.playFrom(10_000_000)
        now += 5_000 * MS
        player.pause()
        assertFalse(player.isPlaying)
        assertEquals(15_000_000, player.songTimeAt(now + 60_000 * MS))

        now += 30_000 * MS
        player.playFrom(13_000_000)
        assertEquals(13_000_000, player.songTimeAt(now))
        assertEquals(13_500_000, player.songTimeAt(now + 500 * MS))
    }
}

class SilentSongPlayerSpeedTest {
    private var now = 100_000 * MS
    private val player = SilentSongPlayer { now }

    @Test
    fun slowSpeedWalksSourceTimeSlowerFromTheStartPosition() {
        player.speed = 0.5f
        player.playFrom(10_000_000)
        assertEquals(10_000_000, player.songTimeAt(now))
        assertEquals(10_500_000, player.songTimeAt(now + 1_000 * MS))
        now += 2_000 * MS
        player.pause()
        assertEquals(11_000_000, player.songTimeAt(now + 60_000 * MS))
    }

    @Test
    fun speedOnlyChangesOnTheNextPlayFrom() {
        player.playFrom(0)
        player.speed = 0.5f
        assertEquals(1_000_000, player.songTimeAt(now + 1_000 * MS))
        player.playFrom(0)
        assertEquals(500_000, player.songTimeAt(now + 1_000 * MS))
    }
}
