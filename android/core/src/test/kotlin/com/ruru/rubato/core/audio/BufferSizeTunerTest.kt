package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BufferSizeTunerTest {
    /** 音樂那條（D-32）：100 ms 起，有爆音就加，不會往下降。 */
    @Test
    fun musicGrowsOnUnderrunOnly() {
        val tuner = BufferSizeTuner(initialFrames = 4_410, minFrames = 4_410, maxFrames = 17_640, stepFrames = 2_205, allowDecrease = false)
        assertNull(tuner.onCheck(0))
        repeat(20) { assertNull(tuner.onCheck(0)) }
        assertEquals(6_615, tuner.onCheck(1))
        assertNull(tuner.onCheck(1))
        assertEquals(8_820, tuner.onCheck(3))
        assertEquals(11_025, tuner.onCheck(4))
        assertEquals(13_230, tuner.onCheck(5))
        assertEquals(15_435, tuner.onCheck(6))
        assertEquals(17_640, tuner.onCheck(7))
        assertNull("capped at max", tuner.onCheck(8))
        assertEquals(17_640, tuner.sizeFrames)
    }

    /** 打擊音效那條（D-34）：沒爆音就一級一級往下試，爆音就退回一級並停住。 */
    @Test
    fun lowLatencyShrinksUntilUnderrunThenSettles() {
        val tuner = BufferSizeTuner(initialFrames = 960, minFrames = 480, maxFrames = 1_920, stepFrames = 240, allowDecrease = true, quietChecksBeforeDecrease = 3)
        assertNull(tuner.onCheck(2))
        assertNull(tuner.onCheck(2))
        assertNull(tuner.onCheck(2))
        assertEquals(720, tuner.onCheck(2))
        repeat(2) { assertNull(tuner.onCheck(2)) }
        assertEquals(480, tuner.onCheck(2))
        repeat(10) { assertNull("stays at min", tuner.onCheck(2)) }
        assertEquals(720, tuner.onCheck(3))
        repeat(10) { assertNull("settled after an underrun", tuner.onCheck(3)) }
        assertEquals(720, tuner.sizeFrames)
    }

    @Test
    fun initialSizeIsClampedToBounds() {
        assertEquals(100, BufferSizeTuner(10, 100, 200, 10, false).sizeFrames)
        assertEquals(200, BufferSizeTuner(500, 100, 200, 10, false).sizeFrames)
    }
}
