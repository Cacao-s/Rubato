package com.ruru.rubato.core.analysis.pitch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BasicPitchFramesTest {

    @Test
    fun constantsMatchOfficialInference() {
        assertEquals(43_844, BasicPitchFrames.WINDOW_SAMPLES)
        assertEquals(172, BasicPitchFrames.FRAMES_PER_WINDOW)
        assertEquals(7_680, BasicPitchFrames.OVERLAP_SAMPLES)
        assertEquals(36_164, BasicPitchFrames.HOP_SAMPLES)
        assertEquals(3_840, BasicPitchFrames.LEAD_PADDING)
        assertEquals(142, BasicPitchFrames.KEPT_FRAMES_PER_WINDOW)
    }

    /** 研究〈推算〉：90 秒切 55 段、拼完 7,792 格；0.4.0 的舊算法只有 7,740 格（少最後約 0.6 秒）。 */
    @Test
    fun ninetySecondsKeepsTheEnd() {
        val length = 90 * 22_050
        assertEquals(55, BasicPitchFrames.windowCount(length))
        assertEquals(7_792, BasicPitchFrames.frameCount(length))
        val oldReleaseFrames = length * 86 / 22_050
        assertEquals(7_740, oldReleaseFrames)
        // 最後一格的時間接近 90 秒，不是 89.4 秒
        val lastSec = BasicPitchFrames.frameTimeSec(7_791)
        assertTrue("last frame at $lastSec", lastSec > 89.9 && lastSec < 90.0)
    }

    @Test
    fun windowCountCoversPaddedAudio() {
        assertEquals(0, BasicPitchFrames.windowCount(0))
        assertEquals(1, BasicPitchFrames.windowCount(1))
        // 補 0 後剛好一個 hop：一段
        assertEquals(1, BasicPitchFrames.windowCount(36_164 - 3_840))
        assertEquals(2, BasicPitchFrames.windowCount(36_164 - 3_840 + 1))
        // 拼接後的 frame 一定裝得下
        for (length in listOf(1, 22_050, 36_164, 100_000, 22_050 * 300)) {
            val frames = BasicPitchFrames.frameCount(length)
            assertTrue("length $length", BasicPitchFrames.windowCount(length) * 142 >= frames)
        }
    }

    @Test
    fun firstWindowIsPaddedAndLaterWindowsHop() {
        val audio = FloatArray(80_000) { it.toFloat() }
        val window = FloatArray(BasicPitchFrames.WINDOW_SAMPLES)
        BasicPitchFrames.fillWindow(audio, 0, window)
        for (i in 0 until 3_840) assertEquals(0f, window[i], 0f)
        assertEquals(0f, window[3_840], 0f)
        assertEquals(1f, window[3_841], 0f)
        assertEquals((43_844 - 3_840 - 1).toFloat(), window[43_843], 0f)

        BasicPitchFrames.fillWindow(audio, 1, window)
        assertEquals((36_164 - 3_840).toFloat(), window[0], 0f)

        // 最後一段超出的部分補 0
        BasicPitchFrames.fillWindow(audio, 2, window)
        val start = 2 * 36_164 - 3_840
        assertEquals(start.toFloat(), window[0], 0f)
        assertEquals(79_999f, window[79_999 - start], 0f)
        assertEquals(0f, window[80_000 - start], 0f)
    }

    /** 段號＋段內 frame 直接算：段內每格 256 個樣本，換段時接到下一段第 15 格。 */
    @Test
    fun frameTimeUsesWindowAndOffset() {
        assertEquals(0.0, BasicPitchFrames.frameTimeSec(0), 1e-12)
        assertEquals(256.0 / 22_050, BasicPitchFrames.frameTimeSec(1), 1e-12)
        assertEquals((156 * 256 - 3_840) / 22_050.0, BasicPitchFrames.frameTimeSec(141), 1e-12)
        assertEquals(36_164 / 22_050.0, BasicPitchFrames.frameTimeSec(142), 1e-12)
        assertEquals((3 * 36_164 + 10 * 256) / 22_050.0, BasicPitchFrames.frameTimeSec(3 * 142 + 10), 1e-12)
    }

    @Test
    fun stitcherDropsOverlapAndTrimsToFrameCount() {
        val length = 50_000
        val stitcher = BasicPitchStitcher(length)
        assertEquals(2, stitcher.windowCount)
        assertEquals((50_000.0 / 36_164 * 142).toInt(), stitcher.frameCount)
        val size = 172 * 88
        for (w in 0 until stitcher.windowCount) {
            // 每格的值＝段號 × 1000 ＋ 段內 frame，第 0 個音
            val note = FloatArray(size)
            val onset = FloatArray(size)
            for (t in 0 until 172) {
                note[t * 88] = (w * 1000 + t).toFloat()
                onset[t * 88 + 1] = (w * 1000 + t).toFloat()
            }
            stitcher.put(w, note, onset)
        }
        val out = stitcher.result()
        for (n in 0 until out.frameCount) {
            val expected = (n / 142 * 1000 + n % 142 + 15).toFloat()
            assertEquals("frame $n", expected, out.frames[n * 88], 0f)
            assertEquals("onset $n", expected, out.onsets[n * 88 + 1], 0f)
        }
    }
}
