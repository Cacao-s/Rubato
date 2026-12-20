package com.ruru.rubato.core.analysis.pitch

import kotlin.math.min

/**
 * Basic Pitch 的分段、拼接、frame 換時間（D-42、D-43）。照官方 main `fa5997a` 的 `inference.py`、`constants.py`：
 * - 一段吃 [WINDOW_SAMPLES] 個樣本（22,050 Hz 單聲道），段和段重疊 [OVERLAP_FRAMES] 個 frame，第一段前面補 [LEAD_PADDING] 個 0。
 * - 每段輸出 [FRAMES_PER_WINDOW] 個 frame，頭尾各丟 [TRIM_FRAMES] 個再接起來。
 * - 總長照 PR #179 修好的算法截（[frameCount]），結尾不會少掉。
 */
object BasicPitchFrames {
    const val SAMPLE_RATE = 22_050
    const val FFT_HOP = 256

    /** `AUDIO_N_SAMPLES` ＝ 22,050 × 2 − 256 */
    const val WINDOW_SAMPLES = SAMPLE_RATE * 2 - FFT_HOP

    /** `ANNOT_N_FRAMES` ＝ (22,050 // 256) × 2 */
    const val FRAMES_PER_WINDOW = (SAMPLE_RATE / FFT_HOP) * 2

    const val OVERLAP_FRAMES = 30
    const val OVERLAP_SAMPLES = OVERLAP_FRAMES * FFT_HOP

    /** 每段往前移幾個樣本：43,844 − 7,680 ＝ 36,164 */
    const val HOP_SAMPLES = WINDOW_SAMPLES - OVERLAP_SAMPLES

    /** 第一段前面補的 0：重疊長度的一半 */
    const val LEAD_PADDING = OVERLAP_SAMPLES / 2

    const val TRIM_FRAMES = OVERLAP_FRAMES / 2

    /** 拼接後每段留下的 frame：172 − 30 ＝ 142 */
    const val KEPT_FRAMES_PER_WINDOW = FRAMES_PER_WINDOW - OVERLAP_FRAMES

    /** `note`、`onset` 每個 frame 的格數（MIDI 21～108） */
    const val NOTE_BINS = 88
    const val MIDI_OFFSET = 21

    /** [audioLength] 個樣本要切幾段（`range(0, 補 0 後的長度, hop)`）；沒有聲音時 0 段。 */
    fun windowCount(audioLength: Int): Int {
        if (audioLength <= 0) return 0
        val padded = audioLength.toLong() + LEAD_PADDING
        return ((padded + HOP_SAMPLES - 1) / HOP_SAMPLES).toInt()
    }

    /** 第 [index] 段的輸入放進 [dest]（長度 [WINDOW_SAMPLES]）：前面補 0 之後從 index × hop 開始，超出範圍補 0。 */
    fun fillWindow(audio: FloatArray, index: Int, dest: FloatArray) {
        require(dest.size == WINDOW_SAMPLES) { "window must be $WINDOW_SAMPLES samples: ${dest.size}" }
        val start = index.toLong() * HOP_SAMPLES - LEAD_PADDING
        dest.fill(0f)
        val from = maxOf(0L, start)
        val to = minOf(audio.size.toLong(), start + WINDOW_SAMPLES)
        if (to > from) System.arraycopy(audio, from.toInt(), dest, (from - start).toInt(), (to - from).toInt())
    }

    /** 拼接後的 frame 數：int(原始長度 ÷ hop × 142)（main 的 `unwrap_output`，PR #179 之後）。 */
    fun frameCount(audioLength: Int): Int {
        if (audioLength <= 0) return 0
        return (audioLength.toDouble() / HOP_SAMPLES * KEPT_FRAMES_PER_WINDOW).toInt()
    }

    /**
     * 拼接後第 [frame] 格的時間（秒，從輸入第 0 個樣本算起），用「段號＋段內 frame」直接算（D-43）：
     * 段 w ＝ frame ÷ 142、段內 j ＝ frame mod 142，t ＝ (w × 36,164 ＋ (j ＋ 15) × 256 − 3,840) ÷ 22,050。
     */
    fun frameTimeSec(frame: Int): Double {
        val w = frame / KEPT_FRAMES_PER_WINDOW
        val j = frame % KEPT_FRAMES_PER_WINDOW
        val sample = w.toLong() * HOP_SAMPLES + (j + TRIM_FRAMES).toLong() * FFT_HOP - LEAD_PADDING
        return sample.toDouble() / SAMPLE_RATE
    }
}

/**
 * 拼接後的模型輸出（time-major：第 t 格第 f 個音在 `t × 88 ＋ f`）。
 * `contour` 不留：後處理只用 `note`（官方叫 frames）和 `onset`，音高彎曲不輸出（[PitchNote] 沒有這個欄位）。
 */
class NoteActivations(
    val frameCount: Int,
    val frames: FloatArray,
    val onsets: FloatArray,
) {
    init {
        require(frames.size == frameCount * BasicPitchFrames.NOTE_BINS) { "frames size ${frames.size} != $frameCount × 88" }
        require(onsets.size == frames.size) { "onsets size ${onsets.size} != ${frames.size}" }
    }
}

/**
 * 一段一段收模型輸出，丟掉頭尾各 15 個 frame 後接起來（`unwrap_output`），截到 [BasicPitchFrames.frameCount]。
 * 每段的 `note`、`onset` 是 172 × 88、time-major。
 */
class BasicPitchStitcher(audioLength: Int) {
    val frameCount = BasicPitchFrames.frameCount(audioLength)
    val windowCount = BasicPitchFrames.windowCount(audioLength)
    private val frames = FloatArray(frameCount * BasicPitchFrames.NOTE_BINS)
    private val onsets = FloatArray(frameCount * BasicPitchFrames.NOTE_BINS)

    fun put(window: Int, note: FloatArray, onset: FloatArray) {
        val size = BasicPitchFrames.FRAMES_PER_WINDOW * BasicPitchFrames.NOTE_BINS
        require(note.size == size && onset.size == size) { "window output must be 172 × 88: ${note.size}, ${onset.size}" }
        val first = window * BasicPitchFrames.KEPT_FRAMES_PER_WINDOW
        val count = min(BasicPitchFrames.KEPT_FRAMES_PER_WINDOW, frameCount - first)
        if (count <= 0) return
        val src = BasicPitchFrames.TRIM_FRAMES * BasicPitchFrames.NOTE_BINS
        val dst = first * BasicPitchFrames.NOTE_BINS
        System.arraycopy(note, src, frames, dst, count * BasicPitchFrames.NOTE_BINS)
        System.arraycopy(onset, src, onsets, dst, count * BasicPitchFrames.NOTE_BINS)
    }

    fun result(): NoteActivations = NoteActivations(frameCount, frames, onsets)
}
