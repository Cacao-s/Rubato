package com.ruru.rubato.prepare

import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.library.SongMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrepareChecksTest {
    private val buds = OutputDevice(OutputKind.BLUETOOTH, "Buds")

    private fun alerts(
        hasMusic: Boolean = true,
        output: OutputDevice? = buds,
        calibrated: Boolean = true,
        simultaneous: Int = 2,
        touchMax: Int? = null,
        guaranteed: Int = 2,
        warned: Boolean = false,
        answers: PrepareAnswers = PrepareAnswers(),
    ) = PrepareChecks.alerts(hasMusic, output, calibrated, simultaneous, touchMax, guaranteed, warned, answers)

    @Test
    fun nothingToWarnGoesStraightToPlay() {
        assertTrue(alerts().isEmpty())
    }

    @Test
    fun missingMusicWarnsUntilAccepted() {
        assertEquals(listOf(PrepareAlert.MissingMusic), alerts(hasMusic = false))
        assertTrue(alerts(hasMusic = false, answers = PrepareAnswers(missingMusicAccepted = true)).isEmpty())
    }

    @Test
    fun noMusicSkipsCalibrationWarning() {
        assertTrue(PrepareAlert.Uncalibrated(buds) !in alerts(hasMusic = false, calibrated = false))
    }

    @Test
    fun uncalibratedDeviceWarnsUnlessSkipped() {
        assertEquals(listOf(PrepareAlert.Uncalibrated(buds)), alerts(calibrated = false))
        assertTrue(alerts(calibrated = false, answers = PrepareAnswers(calibrationSkipped = true)).isEmpty())
    }

    @Test
    fun touchLimitUsesTestedFingersThenGuaranteed() {
        assertEquals(listOf(PrepareAlert.TouchLimit(7, 5, 2)), alerts(simultaneous = 7, touchMax = 5))
        assertTrue(alerts(simultaneous = 5, touchMax = 5).isEmpty())
        assertEquals(listOf(PrepareAlert.TouchLimit(3, null, 2)), alerts(simultaneous = 3))
        assertTrue(alerts(simultaneous = 3, guaranteed = 5).isEmpty())
    }

    @Test
    fun touchLimitNotRepeatedOnceWarned() {
        assertTrue(alerts(simultaneous = 7, touchMax = 5, warned = true).isEmpty())
        assertTrue(alerts(simultaneous = 7, touchMax = 5, answers = PrepareAnswers(touchAccepted = true)).isEmpty())
    }

    @Test
    fun songMatchComparesTitleOnlyWhenBothHaveTags() {
        assertNull(SongMatch.check(" Song A ", 200_000, "song a", 200_500))
        assertEquals(true, SongMatch.check("Song A", 200_000, "Song A (Live)", 200_000)?.titleDiffers)
        assertNull(SongMatch.check("Song A", 200_000, null, 200_000))
        assertEquals(true, SongMatch.check(null, 200_000, "X", 260_000)?.durationDiffers)
    }
}
