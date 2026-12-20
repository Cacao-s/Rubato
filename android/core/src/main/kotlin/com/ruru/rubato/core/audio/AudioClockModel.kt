package com.ruru.rubato.core.audio

import kotlin.math.abs

/**
 * 音訊時鐘的時間模型（D-33）：用 `AudioTrack.getTimestamp()` 的「第幾個 frame 在什麼時間播出」建一條直線。
 *
 * - 一段播放（開始、繼續、拖時間軸、試玩）從 [start] 開始：frame [startFrame] 對到歌的 [baseSongUs]。
 * - 輪詢狀態照 Media3 `AudioTimestampPoller`：開始後每 10 ms 問，時間戳確定在前進後改成每 10 秒；
 *   500 ms 都拿不到就當成這條路由沒有時間戳，改用 `getPlaybackHeadPosition()` 頂著。
 * - 時鐘鎖定前（還沒有可信的位置）停在起點，節奏點不動。
 * - 修正：落差 30 ms 以上直接對齊，小落差每秒修 10 ms（D-33）。
 *
 * 只給一個執行緒（音樂的寫入執行緒）呼叫；別的執行緒讀 [snapshot]。
 */
class AudioClockModel(
    val sampleRate: Int,
    private val config: Config = Config(),
) : SongClock {

    data class Config(
        val initialPollNanos: Long = 10_000_000L,
        val stablePollNanos: Long = 10_000_000_000L,
        val errorPollNanos: Long = 500_000_000L,
        val initializingTimeoutNanos: Long = 500_000_000L,
        val snapThresholdUs: Long = 30_000L,
        val slewUsPerSecond: Long = 10_000L,
        /** 時間戳和系統時間、播放位置差超過這麼多就不信（Media3 用 5 秒） */
        val maxTimestampOffsetUs: Long = 5_000_000L,
        /**
         * 時間戳說播出的量比開始後經過的時間還多這麼多，就是 `flush()` 前的舊位置，不信
         * （AOSP `AudioTrack::getTimestamp` 也用 100 ms 擋同樣的情況）。
         */
        val startupGlitchToleranceUs: Long = 100_000L,
        /** 沒有時間戳、改用播放位置時，估計的輸出延遲；先用 0，由延遲校正補（D-33 方案 2） */
        val headPositionLatencyUs: Long = 0L,
    )

    enum class State {
        /** 沒在播 */
        IDLE,

        /** 剛開始，等第一個時間戳 */
        INITIALIZING,

        /** 拿到時間戳，等它確定在前進 */
        TIMESTAMP,

        /** 時間戳穩定前進，用它當時鐘 */
        ADVANCING,

        /** 這條路由拿不到時間戳，用播放位置 */
        NO_TIMESTAMP,

        /** 時間戳和播放位置對不上，暫時不信 */
        ERROR,
    }

    /** 一次 `getTimestamp()` 的結果；[framePosition] 原樣傳進來（低 32 位有效）。 */
    data class Timestamp(val framePosition: Long, val nanoTime: Long)

    var state: State = State.IDLE
        private set

    var snapshot: ClockSnapshot = ClockSnapshot.frozen(0)
        private set

    var nextPollAtNanos: Long = Long.MAX_VALUE
        private set

    private var baseSongUs = 0L
    private var startFrame = 0L
    private var startNanos = 0L
    private val timestampFrames = FrameUnwrapper()
    private val headFrames = FrameUnwrapper()
    private var pollingResetAtNanos = 0L
    private var initialTimestampFrame = 0L
    private var hasTimestampLine = false

    override fun songTimeAt(nanoTime: Long): Long = snapshot.songTimeAt(nanoTime)

    /** 從某個位置開始播（`flush()` 之後）：寫進去的第一個 frame 是歌的 [baseSongUs]。 */
    fun start(baseSongUs: Long, nowNanos: Long, startFrame: Long = 0) {
        this.baseSongUs = baseSongUs
        this.startFrame = startFrame
        startNanos = nowNanos
        timestampFrames.reset(startFrame)
        headFrames.reset(0)
        hasTimestampLine = false
        snapshot = ClockSnapshot.frozen(baseSongUs)
        restartPolling(nowNanos)
        nextPollAtNanos = nowNanos
    }

    /** 暫停：停在這一刻聽到的位置。 */
    fun pause(nowNanos: Long) {
        snapshot = ClockSnapshot.frozen(snapshot.songTimeAt(nowNanos))
        state = State.IDLE
        nextPollAtNanos = Long.MAX_VALUE
    }

    /**
     * 輪詢一次：[timestamp] 是 `getTimestamp()` 的結果（回 false 就傳 null），
     * [headPosition] 是 `getPlaybackHeadPosition()`（當成無號 32 位傳進來）。
     */
    fun onPoll(nowNanos: Long, timestamp: Timestamp?, headPosition: Long) {
        if (state == State.IDLE) return
        val head = headFrames.unwrap(headPosition)

        var accepted = false
        var rejected = false
        var frame = 0L
        if (timestamp != null && timestamp.nanoTime >= pollingResetAtNanos) {
            val previous = timestampFrames.value
            frame = timestampFrames.unwrap(timestamp.framePosition) - startFrame
            val offTimeUs = abs(timestamp.nanoTime - nowNanos) / 1_000
            val offHeadUs = abs(framesToUs(frame - head, sampleRate))
            val aheadOfElapsedUs = framesToUs(frame, sampleRate) - (timestamp.nanoTime - startNanos) / 1_000
            if (offTimeUs > config.maxTimestampOffsetUs ||
                offHeadUs > config.maxTimestampOffsetUs ||
                aheadOfElapsedUs > config.startupGlitchToleranceUs
            ) {
                rejected = true
                timestampFrames.reset(previous)
            } else {
                accepted = true
            }
        }

        when (state) {
            State.INITIALIZING ->
                if (accepted) {
                    initialTimestampFrame = frame
                    state = State.TIMESTAMP
                } else if (nowNanos - pollingResetAtNanos > config.initializingTimeoutNanos) {
                    state = State.NO_TIMESTAMP
                }
            State.TIMESTAMP ->
                if (accepted) {
                    if (frame > initialTimestampFrame) state = State.ADVANCING
                } else {
                    restartPolling(nowNanos)
                }
            State.ADVANCING -> if (!accepted) restartPolling(nowNanos)
            State.NO_TIMESTAMP, State.ERROR -> if (accepted) restartPolling(nowNanos)
            State.IDLE -> Unit
        }
        if (rejected) state = State.ERROR

        if (state == State.ADVANCING && accepted) {
            observe(timestamp!!.nanoTime, baseSongUs + framesToUs(frame, sampleRate), nowNanos)
            hasTimestampLine = true
        } else if (!hasTimestampLine && (state == State.NO_TIMESTAMP || state == State.ERROR) && head > 0) {
            observe(nowNanos, baseSongUs + framesToUs(head, sampleRate) - config.headPositionLatencyUs, nowNanos)
        }

        nextPollAtNanos = nowNanos + when (state) {
            State.INITIALIZING, State.TIMESTAMP -> config.initialPollNanos
            State.ADVANCING, State.NO_TIMESTAMP -> config.stablePollNanos
            State.ERROR -> config.errorPollNanos
            State.IDLE -> Long.MAX_VALUE - nowNanos
        }
    }

    private fun restartPolling(nowNanos: Long) {
        state = State.INITIALIZING
        pollingResetAtNanos = nowNanos
    }

    /** 新的觀察值：系統時間 [obsNanos] 時聽到 [obsSongUs]。 */
    private fun observe(obsNanos: Long, obsSongUs: Long, nowNanos: Long) {
        val target = ClockSnapshot.running(obsNanos, obsSongUs)
        if (!snapshot.running) {
            snapshot = target
            return
        }
        val error = snapshot.songTimeAt(nowNanos) - target.songTimeAt(nowNanos)
        snapshot = if (abs(error) >= config.snapThresholdUs) {
            target
        } else {
            target.withCorrection(error, nowNanos, config.slewUsPerSecond)
        }
    }
}
