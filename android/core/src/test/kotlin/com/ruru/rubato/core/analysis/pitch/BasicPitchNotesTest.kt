package com.ruru.rubato.core.analysis.pitch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * 用合成的模型輸出（假的 note、onset 矩陣）測後處理。期望值照官方 `note_creation.py` 的邏輯手算；
 * 最後用一份「每輪掃整張表」的直譯版當對照，確認 heap 版的 melodia trick 結果一模一樣。
 */
class BasicPitchNotesTest {

    private val bins = 88
    private val a4 = 69 - 21

    private class Matrix(val n: Int) {
        val frames = FloatArray(n * 88)
        val onsets = FloatArray(n * 88)
        fun frame(from: Int, to: Int, bin: Int, v: Float) {
            for (t in from until to) frames[t * 88 + bin] = v
        }
        fun onset(t: Int, bin: Int, v: Float) {
            onsets[t * 88 + bin] = v
        }
    }

    private fun events(m: Matrix, params: BasicPitchParams) = BasicPitchNotes.noteEvents(m.frames, m.onsets, m.n, params)

    private val onsetOnly = BasicPitchParams(inferOnsets = false, melodiaTrick = false)

    @Test
    fun onsetStartsNoteThatEndsWhereEnergyDrops() {
        val m = Matrix(60)
        m.frame(10, 40, a4, 0.8f)
        m.onset(10, a4, 0.9f)
        val events = events(m, onsetOnly)
        assertEquals(listOf(NoteEvent(10, 40, 69, 0.8f)), events)

        val notes = BasicPitchNotes.toNotes(NoteActivations(m.n, m.frames, m.onsets), onsetOnly)
        assertEquals(1, notes.size)
        // frame 10 ＝ (25 × 256 − 3,840) ÷ 22,050 秒；frame 40 ＝ (55 × 256 − 3,840) ÷ 22,050 秒
        assertEquals(116, notes[0].startMs)
        assertEquals(464, notes[0].endMs)
        assertEquals(69, notes[0].midi)
        assertEquals(0.8f, notes[0].amplitude, 1e-6f)
    }

    @Test
    fun onsetBelowThresholdOrNotAPeakIsIgnored() {
        val m = Matrix(60)
        m.frame(10, 40, a4, 0.8f)
        m.onset(10, a4, 0.49f)
        assertTrue(events(m, onsetOnly).isEmpty())

        // 平頂（前後一樣高）不是 argrelmax 的峰值
        val flat = Matrix(60)
        flat.frame(10, 40, a4, 0.8f)
        flat.onset(10, a4, 0.9f)
        flat.onset(11, a4, 0.9f)
        assertTrue(events(flat, onsetOnly).isEmpty())
    }

    /** 長度要大於 11 格：11 格丟掉，12 格留下。 */
    @Test
    fun notesMustBeLongerThanMinimum() {
        val short = Matrix(60)
        short.frame(10, 21, a4, 0.8f)
        short.onset(10, a4, 0.9f)
        assertTrue(events(short, onsetOnly).isEmpty())

        val ok = Matrix(60)
        ok.frame(10, 22, a4, 0.8f)
        ok.onset(10, a4, 0.9f)
        assertEquals(listOf(NoteEvent(10, 22, 69, 0.8f)), events(ok, onsetOnly))
    }

    /** 掉到門檻以下不滿 11 格會接回來；滿 11 格就結束。 */
    @Test
    fun energyToleranceBridgesShortDips() {
        val bridged = Matrix(80)
        bridged.frame(10, 30, a4, 0.8f)
        bridged.frame(40, 55, a4, 0.8f) // 30～39 掉了 10 格
        bridged.onset(10, a4, 0.9f)
        val e1 = events(bridged, onsetOnly)
        assertEquals(1, e1.size)
        assertEquals(10, e1[0].startFrame)
        assertEquals(55, e1[0].endFrame)
        assertEquals((20 * 0.8f + 15 * 0.8f) / 45f, e1[0].amplitude, 1e-6f)

        val split = Matrix(80)
        split.frame(10, 30, a4, 0.8f)
        split.frame(41, 55, a4, 0.8f) // 30～40 掉了 11 格
        split.onset(10, a4, 0.9f)
        assertEquals(listOf(NoteEvent(10, 30, 69, 0.8f)), events(split, onsetOnly))
    }

    /** 音符走到最後一格前就停（官方 `i < n_frames - 1`）。 */
    @Test
    fun noteRunningToTheEndStopsBeforeLastFrame() {
        val m = Matrix(40)
        m.frame(10, 40, a4, 0.8f)
        m.onset(10, a4, 0.9f)
        assertEquals(listOf(NoteEvent(10, 39, 69, 0.8f)), events(m, onsetOnly))
    }

    /** 用掉的能量連上下各一個半音一起清掉：相鄰半音不會再被 melodia trick 撿成另一個音。 */
    @Test
    fun usedEnergyClearsNeighbourSemitones() {
        val m = Matrix(80)
        m.frame(10, 40, a4, 0.8f)
        m.frame(10, 40, a4 + 1, 0.6f)
        m.frame(10, 40, a4 - 1, 0.6f)
        m.onset(10, a4, 0.9f)
        val events = events(m, BasicPitchParams(inferOnsets = false, melodiaTrick = true))
        assertEquals(listOf(NoteEvent(10, 40, 69, 0.8f)), events)
    }

    @Test
    fun laterOnsetsAreProcessedFirst() {
        val m = Matrix(100)
        m.frame(10, 70, a4, 0.8f)
        m.onset(10, a4, 0.9f)
        m.onset(40, a4, 0.9f)
        // 先處理 40（往後到 70），再處理 10：30～39 還在，10 這個音在 40 之後碰到已清掉的格才結束
        val events = events(m, onsetOnly)
        assertEquals(listOf(NoteEvent(40, 70, 69, 0.8f), NoteEvent(10, 40, 69, 0.8f)), events)
    }

    @Test
    fun frequencyRangeIsInclusiveOnBothEnds() {
        fun noteAt(midi: Int, params: BasicPitchParams): List<NoteEvent> {
            val m = Matrix(60)
            m.frame(10, 40, midi - 21, 0.8f)
            m.onset(10, midi - 21, 0.9f)
            return events(m, params)
        }
        val voice = onsetOnly.copy(minMidi = 40, maxMidi = 84)
        assertEquals(1, noteAt(40, voice).size)
        assertEquals(1, noteAt(84, voice).size)
        assertTrue(noteAt(39, voice).isEmpty())
        assertTrue(noteAt(85, voice).isEmpty())
        assertEquals(1, noteAt(90, onsetOnly.copy(minMidi = null, maxMidi = null)).size)
        // 預設只看人聲音域
        assertTrue(noteAt(90, BasicPitchParams(inferOnsets = false, melodiaTrick = false)).isEmpty())
    }

    /** note 突然變大、模型沒給 onset 時，推算的 onset 縮放到 onset 的最大值，照樣開出音符。 */
    @Test
    fun inferredOnsetsFromFrameJumps() {
        val m = Matrix(100)
        m.frame(5, 25, a4, 0.8f)
        m.onset(5, a4, 0.9f)
        m.frame(50, 80, a4 + 5, 0.8f) // 沒有 onset
        val withoutInfer = events(m, onsetOnly)
        assertEquals(listOf(NoteEvent(5, 25, 69, 0.8f)), withoutInfer)

        val withInfer = events(m, BasicPitchParams(inferOnsets = true, melodiaTrick = false))
        assertEquals(listOf(NoteEvent(50, 80, 74, 0.8f), NoteEvent(5, 25, 69, 0.8f)), withInfer)
    }

    /** 模型完全沒給 onset 時，推算的 onset 也縮成 0（官方乘上 onset 的最大值）。 */
    @Test
    fun inferredOnsetsScaleToZeroWithoutModelOnsets() {
        val m = Matrix(60)
        m.frame(10, 40, a4, 0.8f)
        assertTrue(events(m, BasicPitchParams(inferOnsets = true, melodiaTrick = false)).isEmpty())
    }

    /**
     * melodia trick：沒有 onset 的能量從最大的格往前後追。往後的結束是「最後一格還在門檻以上」（官方 `i - 1 - k`），
     * 所以比 onset 開出的音符少一格。
     */
    @Test
    fun melodiaTrickRecoversNotesWithoutOnsets() {
        val m = Matrix(100)
        m.frame(20, 50, a4, 0.6f)
        m.frame(30, 31, a4, 0.7f)
        val events = events(m, BasicPitchParams(inferOnsets = false, melodiaTrick = true))
        assertEquals(1, events.size)
        val e = events[0]
        assertEquals(20, e.startFrame)
        assertEquals(49, e.endFrame)
        assertEquals(69, e.midi)
        assertEquals((28 * 0.6f + 0.7f) / 29f, e.amplitude, 1e-6f)
    }

    @Test
    fun melodiaTrickTakesLoudestFirstAndSkipsShortOnes() {
        val m = Matrix(120)
        m.frame(10, 40, a4, 0.5f)
        m.frame(60, 100, a4 + 7, 0.9f)
        m.frame(105, 112, a4 - 3, 0.95f) // 太短
        val events = events(m, BasicPitchParams(inferOnsets = false, melodiaTrick = true))
        assertEquals(listOf(NoteEvent(60, 99, 76, 0.9f), NoteEvent(10, 39, 69, 0.5f)), events)
    }

    @Test
    fun emptyAndTinyInputs() {
        assertTrue(BasicPitchNotes.noteEvents(FloatArray(0), FloatArray(0), 0, BasicPitchParams()).isEmpty())
        val m = Matrix(2)
        m.frame(0, 2, a4, 0.9f)
        m.onset(0, a4, 0.9f)
        assertTrue(events(m, BasicPitchParams()).isEmpty())
    }

    @Test
    fun inputArraysAreNotModified() {
        val m = Matrix(80)
        m.frame(10, 40, 10, 0.8f) // 音域外，會被歸 0
        m.frame(10, 40, a4, 0.8f)
        m.onset(10, a4, 0.9f)
        val frames = m.frames.copyOf()
        val onsets = m.onsets.copyOf()
        events(m, BasicPitchParams())
        assertTrue(frames.contentEquals(m.frames))
        assertTrue(onsets.contentEquals(m.onsets))
    }

    @Test
    fun toNotesSortsByStartThenPitch() {
        val m = Matrix(100)
        m.frame(50, 80, a4, 0.8f)
        m.onset(50, a4, 0.9f)
        m.frame(10, 40, a4 + 4, 0.8f)
        m.onset(10, a4 + 4, 0.9f)
        m.frame(10, 40, a4 - 4, 0.8f)
        m.onset(10, a4 - 4, 0.9f)
        val notes = BasicPitchNotes.toNotes(NoteActivations(m.n, m.frames, m.onsets), onsetOnly)
        assertEquals(listOf(65, 73, 69), notes.map { it.midi })
        assertTrue(notes.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
    }

    /** heap 版和「每輪掃整張表」的直譯版，在隨機的輸出（含很多同值）上結果完全一樣。 */
    @Test
    fun heapMatchesFullScanReference() {
        val configs = listOf(
            BasicPitchParams(),
            BasicPitchParams(minMidi = null, maxMidi = null),
            BasicPitchParams(inferOnsets = false),
            BasicPitchParams(onsetThreshold = 0.3, frameThreshold = 0.2, minNoteFrames = 3, energyTolerance = 4),
        )
        var total = 0
        for (seed in 1..30) {
            val n = 50 + seed * 13
            val (frames, onsets) = randomOutput(n, Random(seed))
            for (params in configs) {
                val expected = Reference.noteEvents(frames, onsets, n, params)
                val actual = BasicPitchNotes.noteEvents(frames, onsets, n, params)
                assertEquals("seed $seed $params", expected, actual)
                total += actual.size
            }
        }
        assertTrue("too few notes to be a useful comparison: $total", total > 500)
    }

    /** 隨機的音符片段加雜訊；值量化到 0.05，故意製造很多同值。 */
    private fun randomOutput(n: Int, r: Random): Pair<FloatArray, FloatArray> {
        val frames = FloatArray(n * bins)
        val onsets = FloatArray(n * bins)
        repeat(n * 2) {
            val f = r.nextInt(bins)
            val start = r.nextInt(n)
            val len = 1 + r.nextInt(40)
            val level = 0.2f + r.nextFloat() * 0.8f
            for (t in start until min(n, start + len)) {
                val v = level * (0.7f + 0.3f * r.nextFloat())
                frames[t * bins + f] = max(frames[t * bins + f], v)
            }
            if (r.nextFloat() < 0.6f) onsets[start * bins + f] = max(onsets[start * bins + f], level)
        }
        for (i in frames.indices) {
            if (r.nextFloat() < 0.05f) frames[i] = max(frames[i], r.nextFloat() * 0.5f)
            if (r.nextFloat() < 0.02f) onsets[i] = max(onsets[i], r.nextFloat() * 0.7f)
            frames[i] = (Math.round(frames[i] * 20f) / 20f)
            onsets[i] = (Math.round(onsets[i] * 20f) / 20f)
        }
        return frames to onsets
    }

    /** `note_creation.py` 逐行直譯（melodia trick 每輪掃整張表找最大值），只給測試對照。 */
    private object Reference {
        fun noteEvents(noteProbs: FloatArray, onsetProbs: FloatArray, n: Int, p: BasicPitchParams): List<NoteEvent> {
            val b = 88
            val frames = DoubleArray(noteProbs.size) { noteProbs[it].toDouble() }
            var onsets = DoubleArray(onsetProbs.size) { onsetProbs[it].toDouble() }
            val lo = p.minMidi?.let { it - 21 } ?: 0
            val hi = p.maxMidi?.let { it - 21 + 1 } ?: b
            for (t in 0 until n) for (f in 0 until b) if (f < lo || f >= hi) {
                frames[t * b + f] = 0.0
                onsets[t * b + f] = 0.0
            }
            if (p.inferOnsets) {
                val diff = DoubleArray(frames.size)
                for (t in 0 until n) for (f in 0 until b) {
                    val prev1 = if (t >= 1) frames[(t - 1) * b + f] else 0.0
                    val prev2 = if (t >= 2) frames[(t - 2) * b + f] else 0.0
                    val cur = frames[t * b + f]
                    var d = min(cur - prev1, cur - prev2)
                    if (d < 0) d = 0.0
                    if (t < 2) d = 0.0
                    diff[t * b + f] = d
                }
                val maxOnset = onsets.maxOrNull() ?: 0.0
                val maxDiff = diff.maxOrNull() ?: 0.0
                onsets = DoubleArray(onsets.size) {
                    max(onsets[it], if (maxDiff > 0) maxOnset * diff[it] / maxDiff else 0.0)
                }
            }
            val peaks = ArrayList<Pair<Int, Int>>()
            for (t in 1 until n - 1) for (f in 0 until b) {
                val v = onsets[t * b + f]
                if (v > onsets[(t - 1) * b + f] && v > onsets[(t + 1) * b + f] && v >= p.onsetThreshold) peaks += t to f
            }
            peaks.reverse()
            val remaining = frames.copyOf()
            val out = ArrayList<NoteEvent>()
            fun clear(t: Int, f: Int) {
                remaining[t * b + f] = 0.0
                if (f < 87) remaining[t * b + f + 1] = 0.0
                if (f > 0) remaining[t * b + f - 1] = 0.0
            }
            fun mean(from: Int, to: Int, f: Int): Float {
                var s = 0.0
                for (t in from until to) s += noteProbs[t * b + f]
                return (s / (to - from)).toFloat()
            }
            for ((start, f) in peaks) {
                if (start >= n - 1) continue
                var i = start + 1
                var k = 0
                while (i < n - 1 && k < p.energyTolerance) {
                    if (remaining[i * b + f] < p.frameThreshold) k++ else k = 0
                    i++
                }
                i -= k
                if (i - start <= p.minNoteFrames) continue
                for (t in start until i) clear(t, f)
                out += NoteEvent(start, i, f + 21, mean(start, i, f))
            }
            if (p.melodiaTrick) {
                while (true) {
                    var best = -1
                    for (idx in remaining.indices) if (best < 0 || remaining[idx] > remaining[best]) best = idx
                    if (best < 0 || remaining[best] <= p.frameThreshold) break
                    val iMid = best / b
                    val f = best % b
                    remaining[best] = 0.0
                    var i = iMid + 1
                    var k = 0
                    while (i < n - 1 && k < p.energyTolerance) {
                        if (remaining[i * b + f] < p.frameThreshold) k++ else k = 0
                        clear(i, f)
                        i++
                    }
                    val iEnd = i - 1 - k
                    i = iMid - 1
                    k = 0
                    while (i > 0 && k < p.energyTolerance) {
                        if (remaining[i * b + f] < p.frameThreshold) k++ else k = 0
                        clear(i, f)
                        i--
                    }
                    val iStart = i + 1 + k
                    if (iEnd - iStart <= p.minNoteFrames) continue
                    out += NoteEvent(iStart, iEnd, f + 21, mean(iStart, iEnd, f))
                }
            }
            return out
        }
    }
}
