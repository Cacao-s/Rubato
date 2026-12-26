package com.ruru.rubato.play

import org.junit.Assert.assertEquals
import org.junit.Test

class HitVibrationTest {
    private val softs = mutableListOf<Boolean>()
    private val vibration = object : HitVibration {
        override fun hit(soft: Boolean) {
            softs += soft
        }
    }

    private fun cues(normal: Int, soft: Int) = PlayGame.HitCount().apply {
        this.normal = normal
        this.soft = soft
    }

    @Test
    fun pressesVibrateHarderThanTheFollowingPointsOfALine() {
        cues(normal = 1, soft = 0).vibrate(vibration)
        cues(normal = 0, soft = 1).vibrate(vibration)
        assertEquals(listOf(false, true), softs)
    }

    @Test
    fun aChordIsOneVibration() {
        cues(normal = 3, soft = 2).vibrate(vibration)
        assertEquals(listOf(false), softs)
    }

    @Test
    fun nothingHitMeansNoVibration() {
        cues(normal = 0, soft = 0).vibrate(vibration)
        assertEquals(emptyList<Boolean>(), softs)
    }
}
