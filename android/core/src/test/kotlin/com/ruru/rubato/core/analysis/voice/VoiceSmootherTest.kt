package com.ruru.rubato.core.analysis.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceSmootherTest {

    private val hop = 975.0

    private fun scores(vararg v: Float) = v

    private fun labels(segments: List<VoiceSegment>) = segments.map { it.vocal to (it.endMs - it.startMs) }

    @Test
    fun steadyRunsBecomeSegmentsCoveringWholeDuration() {
        val s = scores(0.05f, 0.05f, 0.05f, 0.6f, 0.5f, 0.7f, 0.4f, 0.02f, 0.02f, 0.02f)
        val segments = VoiceSmoother.segments(s, hop, durationMs = 9_500)
        assertEquals(3, segments.size)
        assertEquals(VoiceSegment(0, 2_925, false, 0.95f), segments[0])
        assertEquals(2_925, segments[1].startMs)
        assertEquals(6_825, segments[1].endMs)
        assertTrue(segments[1].vocal)
        assertEquals((0.6f + 0.5f + 0.7f + 0.4f) / 4f, segments[1].confidence, 1e-6f)
        // 最後一段到整段聲音結束為止
        assertEquals(VoiceSegment(6_825, 9_500, false, 0.98f), segments[2])
    }

    /** 只有一段（0.975 秒）的判斷翻成前後的，不會一下有一下沒有。 */
    @Test
    fun singleWindowBlipsAreMerged() {
        val s = scores(0.6f, 0.6f, 0.6f, 0.05f, 0.6f, 0.6f, 0.6f, 0.6f, 0.3f, 0.6f)
        val segments = VoiceSmoother.segments(s, hop, durationMs = 9_750)
        assertEquals(listOf(true to 9_750), labels(segments))

        val gaps = scores(0.0f, 0.0f, 0.0f, 0.9f, 0.0f, 0.0f, 0.0f)
        assertEquals(listOf(false to 6_825), labels(VoiceSmoother.segments(gaps, hop, durationMs = 6_825)))
    }

    /** 兩段以上（≥ 1.9 秒）的段落留著。 */
    @Test
    fun twoWindowRunsSurvive() {
        val s = scores(0.0f, 0.0f, 0.0f, 0.5f, 0.5f, 0.0f, 0.0f, 0.0f)
        val segments = VoiceSmoother.segments(s, hop, durationMs = 7_800)
        assertEquals(listOf(false to 2_925, true to 1_950, false to 2_925), labels(segments))
    }

    /** 從最短的開始翻；一樣短時先翻前面的。 */
    @Test
    fun shortestRunIsFlippedFirst() {
        // 有(3) 沒有(1) 有(2) 沒有(1) 有(3)：兩個 1 段的「沒有」先翻，全部變成有人聲
        val s = scores(0.5f, 0.5f, 0.5f, 0f, 0.5f, 0.5f, 0f, 0.5f, 0.5f, 0.5f)
        assertEquals(listOf(true to 9_750), labels(VoiceSmoother.segments(s, hop, durationMs = 9_750)))

        // 開頭一段「有」接長長的「沒有」：開頭那段併進去
        val lead = scores(0.5f, 0f, 0f, 0f, 0f)
        assertEquals(listOf(false to 4_875), labels(VoiceSmoother.segments(lead, hop, durationMs = 4_875)))
    }

    @Test
    fun customThresholdAndMinimum() {
        val s = scores(0.1f, 0.1f, 0.3f, 0.1f, 0.1f)
        assertEquals(listOf(false to 4_875), labels(VoiceSmoother.segments(s, hop, 4_875)))
        val loose = VoiceSmoothing(threshold = 0.25f, minSegmentMs = 0)
        assertEquals(
            listOf(false to 1_950, true to 975, false to 1_950),
            labels(VoiceSmoother.segments(s, hop, 4_875, loose)),
        )
    }

    @Test
    fun allShortStaysOneSegment() {
        val s = scores(0.9f)
        val segments = VoiceSmoother.segments(s, hop, durationMs = 400)
        assertEquals(listOf(VoiceSegment(0, 400, true, 0.9f)), segments)
        assertTrue(VoiceSmoother.segments(FloatArray(0), hop, 1_000).isEmpty())
        assertTrue(VoiceSmoother.segments(s, hop, 0).isEmpty())
    }

    @Test
    fun yamnetWindowsAndVocalScore() {
        assertEquals(0, YamnetVoice.windowCount(0))
        assertEquals(1, YamnetVoice.windowCount(1))
        assertEquals(1, YamnetVoice.windowCount(15_600))
        assertEquals(2, YamnetVoice.windowCount(15_601))
        // 90 秒、不重疊：⌈1,440,000 ÷ 15,600⌉ ＝ 93 段（最後一段不滿，補 0）
        assertEquals(93, YamnetVoice.windowCount(90 * 16_000))
        assertEquals(975, YamnetVoice.windowStartMs(1))
        assertEquals(480, YamnetVoice.windowStartMs(1, hop = 7_680))

        val audio = FloatArray(20_000) { it.toFloat() }
        val dest = FloatArray(YamnetVoice.WINDOW_SAMPLES)
        YamnetVoice.fillWindow(audio, 1, dest)
        assertEquals(15_600f, dest[0], 0f)
        assertEquals(19_999f, dest[4_399], 0f)
        assertEquals(0f, dest[4_400], 0f)

        val classScores = FloatArray(YamnetVoice.CLASS_COUNT)
        classScores[0] = 0.9f // Speech 不算
        classScores[132] = 0.95f // Music 不算
        assertEquals(0f, YamnetVoice.vocalScore(classScores), 0f)
        classScores[31] = 0.4f // Rapping
        classScores[249] = 0.3f // Vocal music
        assertEquals(0.4f, YamnetVoice.vocalScore(classScores), 0f)
    }

    /** 22,050 Hz → 16 kHz：長度照比例、440 Hz 的過零點數不變。 */
    @Test
    fun resamplesAnalysisAudioTo16k() {
        val sr = 22_050
        val audio = FloatArray(2 * sr) { (0.5 * sin(2 * PI * 440.0 * it / sr)).toFloat() }
        val out = YamnetVoice.resample(audio)
        assertEquals(32_000, out.size)
        var crossings = 0
        for (i in 1_000 until 31_000) if ((out[i - 1] < 0f) != (out[i] < 0f)) crossings++
        // 30,000 個樣本＝1.875 秒，440 Hz 約 1,650 次過零
        assertEquals(1_650.0, crossings.toDouble(), 3.0)
    }
}
