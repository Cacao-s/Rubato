package com.ruru.rubato.core.audio

/**
 * 依 `AudioTrack.getUnderrunCount()` 調緩衝大小（`setBufferSizeInFrames()`）。
 * - 有爆音（次數增加）：加一級，並且不再往下降，避免來回試。
 * - 允許往下降時（打擊音效那條，D-34）：連續 [quietChecksBeforeDecrease] 次沒爆音就降一級，
 *   照 AudioTrack 文件的做法找最小、不爆音的緩衝。
 * - 音樂那條（D-32）從 100 ms 起、只往上加：音樂靠時間戳對拍，緩衝大一點沒關係。
 */
class BufferSizeTuner(
    initialFrames: Int,
    private val minFrames: Int,
    private val maxFrames: Int,
    private val stepFrames: Int,
    private val allowDecrease: Boolean,
    private val quietChecksBeforeDecrease: Int = 5,
) {
    init {
        require(minFrames in 1..maxFrames) { "bad bounds $minFrames..$maxFrames" }
        require(stepFrames > 0) { "step must be positive" }
    }

    var sizeFrames: Int = initialFrames.coerceIn(minFrames, maxFrames)
        private set

    private var lastUnderruns = -1
    private var quietChecks = 0
    private var settled = false

    /** 每隔一段時間呼叫一次；大小有變就回傳新的值，沒變回 null。 */
    fun onCheck(underrunCount: Int): Int? {
        val previous = lastUnderruns
        lastUnderruns = underrunCount
        if (previous < 0) return null
        val old = sizeFrames
        if (underrunCount > previous) {
            settled = true
            quietChecks = 0
            sizeFrames = (sizeFrames + stepFrames).coerceAtMost(maxFrames)
        } else if (allowDecrease && !settled) {
            quietChecks++
            if (quietChecks >= quietChecksBeforeDecrease) {
                quietChecks = 0
                sizeFrames = (sizeFrames - stepFrames).coerceAtLeast(minFrames)
            }
        }
        return if (sizeFrames != old) sizeFrames else null
    }
}
