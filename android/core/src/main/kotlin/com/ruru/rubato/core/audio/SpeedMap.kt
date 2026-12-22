package com.ruru.rubato.core.audio

/**
 * 慢速播放的對照表（D-35）：一段播放（開始、拖時間軸之後重新開始）裡，「寫進 `AudioTrack` 的輸出 frame」對到「歌的原始 frame」。
 * - 寫入執行緒每處理一批就 [record] 一筆：到輸出第 N 個 frame 為止，聽到的是原始第 M 個 frame（Sonic 內部還沒處理完的輸入不算）。
 * - 時間模型（[AudioClockModel]）算的是輸出時間，用 [sourceUsAt] 查表換回歌的原始位置；畫面和判定照原始位置。
 * - 表的兩端：第一筆之前從 [startSourceFrame] 起算、斜率 [speed]；最後一筆之後照 [speed] 往外推。
 *
 * 寫入執行緒只 [record]，其他執行緒讀；不用鎖。
 */
class SpeedMap(val startSourceFrame: Long, val speed: Double, val sampleRate: Int) {
    init {
        require(speed > 0) { "speed must be > 0: $speed" }
        require(sampleRate > 0) { "sampleRate must be > 0: $sampleRate" }
    }

    @Volatile
    private var outputFrames = LongArray(INITIAL_CAPACITY)

    @Volatile
    private var sourceFrames = DoubleArray(INITIAL_CAPACITY)

    @Volatile
    private var count = 0

    /** 到輸出第 [outputFrame] 個 frame（含）為止，聽到原始的第 [sourceFrame] 個 frame（從這一段的起點算起，不含 [startSourceFrame]）。只給寫入執行緒呼叫 */
    fun record(outputFrame: Long, sourceFrame: Double) {
        val n = count
        if (n > 0 && outputFrame <= outputFrames[n - 1]) return
        if (n == outputFrames.size) {
            outputFrames = outputFrames.copyOf(n * 2)
            sourceFrames = sourceFrames.copyOf(n * 2)
        }
        outputFrames[n] = outputFrame
        sourceFrames[n] = sourceFrame
        count = n + 1
    }

    /** 輸出第 [outputFrame] 個 frame 對到歌的哪一個原始 frame（可以是小數、可以是負的） */
    fun sourceFrameAt(outputFrame: Double): Double = startSourceFrame + offsetAt(outputFrame)

    /** 輸出時間（微秒，從這一段開始算）換成歌的原始時間（微秒） */
    fun sourceUsAt(outputUs: Long): Long {
        val frame = sourceFrameAt(outputUs * sampleRate / 1_000_000.0)
        return Math.floor(frame * 1_000_000.0 / sampleRate).toLong()
    }

    private fun offsetAt(outputFrame: Double): Double {
        val n = count
        val out = outputFrames
        val src = sourceFrames
        if (n == 0) return outputFrame * speed
        if (outputFrame <= 0.0) return outputFrame * speed
        if (outputFrame >= out[n - 1]) return src[n - 1] + (outputFrame - out[n - 1]) * speed
        var low = 0
        var high = n - 1
        while (high - low > 1) {
            val mid = (low + high) ushr 1
            if (out[mid] <= outputFrame) low = mid else high = mid
        }
        if (outputFrame < out[0]) return src[0] * outputFrame / out[0]
        val span = (out[high] - out[low]).toDouble()
        return src[low] + (src[high] - src[low]) * (outputFrame - out[low]) / span
    }

    private companion object {
        const val INITIAL_CAPACITY = 256
    }
}
