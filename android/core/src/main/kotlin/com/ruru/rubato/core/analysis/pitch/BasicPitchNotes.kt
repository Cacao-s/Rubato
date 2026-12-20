package com.ruru.rubato.core.analysis.pitch

import com.ruru.rubato.core.analysis.pitch.BasicPitchFrames.MIDI_OFFSET
import com.ruru.rubato.core.analysis.pitch.BasicPitchFrames.NOTE_BINS
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Basic Pitch 後處理的參數（D-43）。預設照官方 `inference.py` 的預設值；音域照 D-43 只看人聲 MIDI 40～84。
 *
 * @property minNoteFrames 最短音符（frame）：round(127.7 ms × 22,050 ÷ 256 ÷ 1,000) ＝ 11；長度要大於它才留。
 * @property minMidi 音域下限（含），null 不限。官方用 Hz（`min_freq`）；這裡直接用 MIDI。
 * @property maxMidi 音域上限（含），null 不限。
 */
data class BasicPitchParams(
    val onsetThreshold: Double = 0.5,
    val frameThreshold: Double = 0.3,
    val minNoteFrames: Int = 11,
    val energyTolerance: Int = 11,
    val inferOnsets: Boolean = true,
    val melodiaTrick: Boolean = true,
    val minMidi: Int? = 40,
    val maxMidi: Int? = 84,
) {
    init {
        require(onsetThreshold > 0.0) { "onsetThreshold must be > 0: $onsetThreshold" }
        require(frameThreshold >= 0.0) { "frameThreshold must be >= 0: $frameThreshold" }
        require(minNoteFrames >= 0 && energyTolerance >= 1)
    }
}

/** 一個音符（frame 單位，結束不含）。`amplitude` 是這段 `note` 機率的平均。 */
internal data class NoteEvent(val startFrame: Int, val endFrame: Int, val midi: Int, val amplitude: Float)

/**
 * Basic Pitch 的模型輸出轉成音符（D-43）：照官方 main `fa5997a` 的 `note_creation.py`
 * `output_to_notes_polyphonic`（含 `constrain_frequency`、`get_infered_onsets`、melodia trick）移植。
 *
 * 和官方不同的地方：
 * - melodia trick 每輪「找整張表最大的格」改用 heap（最大值優先、同值取 time-major 索引小的，和 `np.argmax` 一樣），結果相同。
 * - frame 換時間用 [BasicPitchFrames.frameTimeSec]（段號＋段內 frame），不用 `model_frames_to_time`。
 * - `get_infered_onsets` 裡 frame 差的最大值是 0 時，官方會 0 ÷ 0 變 NaN；這裡當成沒有推算的 onset。
 * - 不算音高彎曲（`get_pitch_bends`），[PitchNote] 沒有這個欄位。
 */
object BasicPitchNotes {

    /** 轉成 [PitchNote]，依開始時間、音高排序。時間從分析用 PCM 的第 0 個樣本算起。 */
    fun toNotes(activations: NoteActivations, params: BasicPitchParams = BasicPitchParams()): List<PitchNote> =
        noteEvents(activations.frames, activations.onsets, activations.frameCount, params)
            .map {
                PitchNote(
                    startMs = (BasicPitchFrames.frameTimeSec(it.startFrame) * 1000.0).roundToInt(),
                    endMs = (BasicPitchFrames.frameTimeSec(it.endFrame) * 1000.0).roundToInt(),
                    midi = it.midi,
                    amplitude = it.amplitude,
                )
            }
            .sortedWith(compareBy({ it.startMs }, { it.midi }, { it.endMs }))

    /** `output_to_notes_polyphonic`；輸出順序和官方一樣（onset 找到的由後往前，再接 melodia trick 補的）。不改輸入陣列。 */
    internal fun noteEvents(
        noteProbs: FloatArray,
        onsetProbs: FloatArray,
        nFrames: Int,
        params: BasicPitchParams,
    ): List<NoteEvent> {
        require(noteProbs.size == nFrames * NOTE_BINS && onsetProbs.size == noteProbs.size)
        val frames = noteProbs.copyOf()
        val onsetsF = onsetProbs.copyOf()
        constrainFrequency(onsetsF, frames, params.minMidi, params.maxMidi)
        val onsets = if (params.inferOnsets) inferredOnsets(onsetsF, frames, nFrames)
        else DoubleArray(onsetsF.size) { onsetsF[it].toDouble() }

        val thresh = params.frameThreshold
        val tol = params.energyTolerance
        val minLen = params.minNoteFrames
        val remaining = frames.copyOf()
        val events = ArrayList<NoteEvent>()

        // onset 峰值（argrelmax，沿時間軸、兩端不算），由後往前（time 大的先、同 time 音高大的先）
        for (start in nFrames - 2 downTo 1) {
            for (f in NOTE_BINS - 1 downTo 0) {
                val v = onsets[start * NOTE_BINS + f]
                if (v < params.onsetThreshold) continue
                if (!(v > onsets[(start - 1) * NOTE_BINS + f] && v > onsets[(start + 1) * NOTE_BINS + f])) continue

                // 往後追到能量掉到門檻以下連續 tol 格
                var i = start + 1
                var k = 0
                while (i < nFrames - 1 && k < tol) {
                    if (remaining[i * NOTE_BINS + f] < thresh) k++ else k = 0
                    i++
                }
                i -= k
                if (i - start <= minLen) continue

                for (t in start until i) clearCell(remaining, t, f)
                events += NoteEvent(start, i, f + MIDI_OFFSET, mean(frames, start, i, f))
            }
        }

        if (params.melodiaTrick) melodia(frames, remaining, nFrames, params, events)
        return events
    }

    /** `constrain_frequency`：音域外的格歸 0（兩端都含）。 */
    private fun constrainFrequency(onsets: FloatArray, frames: FloatArray, minMidi: Int?, maxMidi: Int?) {
        val lo = minMidi?.let { (it - MIDI_OFFSET).coerceIn(0, NOTE_BINS) } ?: 0
        val hi = maxMidi?.let { (it - MIDI_OFFSET + 1).coerceIn(0, NOTE_BINS) } ?: NOTE_BINS
        if (lo == 0 && hi == NOTE_BINS) return
        val n = frames.size / NOTE_BINS
        for (t in 0 until n) {
            val row = t * NOTE_BINS
            for (f in 0 until NOTE_BINS) {
                if (f < lo || f >= hi) {
                    frames[row + f] = 0f
                    onsets[row + f] = 0f
                }
            }
        }
    }

    /**
     * `get_infered_onsets`（n_diff ＝ 2）：frame 機率比前 1、2 格都變大的量（取兩者較小、負的歸 0、前 2 格歸 0），
     * 縮放到和 onset 一樣的最大值，再和 onset 取大。官方這段是 float64，這裡也用 Double。
     */
    private fun inferredOnsets(onsets: FloatArray, frames: FloatArray, nFrames: Int): DoubleArray {
        val diff = DoubleArray(frames.size)
        var maxDiff = 0.0
        for (t in 2 until nFrames) {
            val row = t * NOTE_BINS
            for (f in 0 until NOTE_BINS) {
                val cur = frames[row + f].toDouble()
                val d1 = cur - frames[row - NOTE_BINS + f]
                val d2 = cur - frames[row - 2 * NOTE_BINS + f]
                val d = max(0.0, min(d1, d2))
                diff[row + f] = d
                if (d > maxDiff) maxDiff = d
            }
        }
        var maxOnset = Float.NEGATIVE_INFINITY
        for (v in onsets) if (v > maxOnset) maxOnset = v
        return DoubleArray(onsets.size) {
            val scaled = if (maxDiff > 0.0) maxOnset * diff[it] / maxDiff else 0.0
            max(onsets[it].toDouble(), scaled)
        }
    }

    /**
     * melodia trick：還沒用掉的能量從最大的格開始，往前、往後追成音符，直到沒有格大於門檻。
     * 官方每輪掃整張表找最大值；值只會被歸 0、不會變大，所以用 heap 加「拿出來時已經歸 0 就跳過」得到同樣的順序。
     */
    private fun melodia(
        frames: FloatArray,
        remaining: FloatArray,
        nFrames: Int,
        params: BasicPitchParams,
        events: MutableList<NoteEvent>,
    ) {
        val thresh = params.frameThreshold
        val tol = params.energyTolerance
        val minLen = params.minNoteFrames
        val heap = CellHeap(remaining, frames, thresh)
        while (true) {
            val idx = heap.poll()
            if (idx < 0) break
            if (remaining[idx] == 0f) continue
            val iMid = idx / NOTE_BINS
            val f = idx % NOTE_BINS
            remaining[idx] = 0f

            var i = iMid + 1
            var k = 0
            while (i < nFrames - 1 && k < tol) {
                if (remaining[i * NOTE_BINS + f] < thresh) k++ else k = 0
                clearCell(remaining, i, f)
                i++
            }
            val iEnd = i - 1 - k

            i = iMid - 1
            k = 0
            while (i > 0 && k < tol) {
                if (remaining[i * NOTE_BINS + f] < thresh) k++ else k = 0
                clearCell(remaining, i, f)
                i--
            }
            val iStart = i + 1 + k

            if (iEnd - iStart <= minLen) continue
            events += NoteEvent(iStart, iEnd, f + MIDI_OFFSET, mean(frames, iStart, iEnd, f))
        }
    }

    /** 第 t 格的 f 和上下各一個半音歸 0。 */
    private fun clearCell(remaining: FloatArray, t: Int, f: Int) {
        val row = t * NOTE_BINS
        remaining[row + f] = 0f
        if (f < NOTE_BINS - 1) remaining[row + f + 1] = 0f
        if (f > 0) remaining[row + f - 1] = 0f
    }

    private fun mean(frames: FloatArray, from: Int, to: Int, f: Int): Float {
        var sum = 0.0
        for (t in from until to) sum += frames[t * NOTE_BINS + f]
        return (sum / (to - from)).toFloat()
    }

    /**
     * [remaining] 裡大於門檻的格放進二元 heap（只放索引）：值大的先，同值索引小的先。建堆 O(n)，每次取出 O(log n)。
     * 排序用 [keys]（音域限制後的 frame 機率，不會變）：還沒歸 0 的格在 [remaining] 和 [keys] 的值一樣。
     */
    private class CellHeap(remaining: FloatArray, private val keys: FloatArray, thresh: Double) {
        private var size = 0
        private val heap: IntArray

        init {
            var count = 0
            for (v in remaining) if (v > thresh) count++
            heap = IntArray(count)
            for (i in remaining.indices) if (remaining[i] > thresh) heap[size++] = i
            for (i in size / 2 - 1 downTo 0) siftDown(i)
        }

        /** 取出最大的格的索引；空了回 −1。之後被歸 0 的格還在 heap 裡，由呼叫端跳過。 */
        fun poll(): Int {
            if (size == 0) return -1
            val top = heap[0]
            size--
            if (size > 0) {
                heap[0] = heap[size]
                siftDown(0)
            }
            return top
        }

        private fun before(a: Int, b: Int): Boolean {
            val va = keys[a]
            val vb = keys[b]
            return va > vb || (va == vb && a < b)
        }

        private fun siftDown(start: Int) {
            var i = start
            val item = heap[i]
            while (true) {
                val l = 2 * i + 1
                if (l >= size) break
                val r = l + 1
                val c = if (r < size && before(heap[r], heap[l])) r else l
                if (!before(heap[c], item)) break
                heap[i] = heap[c]
                i = c
            }
            heap[i] = item
        }
    }
}
