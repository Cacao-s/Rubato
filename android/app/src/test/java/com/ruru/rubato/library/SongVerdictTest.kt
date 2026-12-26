package com.ruru.rubato.library

import com.ruru.rubato.core.analysis.SongPrint
import org.junit.Assert.assertEquals
import org.junit.Test

class SongVerdictTest {
    private val other = SongMismatch(titleDiffers = true, durationDiffers = false)

    private fun heard(likeness: Double, offsetMs: Long = 400) = SongPrint.Match(likeness, offsetMs)

    @Test
    fun whatIsHeardWinsOverTheNames() {
        assertEquals(SongVerdict.Fits(400), SongVerdict.of(other, heard(0.9)))
        assertEquals(
            SongVerdict.Differs(SongMismatch(titleDiffers = false, durationDiffers = false, soundDiffers = true)),
            SongVerdict.of(null, heard(0.3)),
        )
    }

    @Test
    fun whenItIsHardToTellTheNamesDecide() {
        assertEquals(SongVerdict.Differs(other), SongVerdict.of(other, heard(0.75)))
        assertEquals(SongVerdict.Fits(400), SongVerdict.of(null, heard(0.75)))
        assertEquals(SongVerdict.Fits(0), SongVerdict.of(null, heard(0.6)))
    }

    @Test
    fun withoutAPrintOnlyTheNamesAreCompared() {
        assertEquals(SongVerdict.Fits(0), SongVerdict.of(null, null))
        assertEquals(SongVerdict.Differs(other), SongVerdict.of(other, null))
    }

    @Test
    fun aFewMillisecondsAreNotWorthMoving() {
        assertEquals(SongVerdict.Fits(0), SongVerdict.of(null, heard(0.95, -9)))
        assertEquals(SongVerdict.Fits(-11), SongVerdict.of(null, heard(0.95, -11)))
    }
}
