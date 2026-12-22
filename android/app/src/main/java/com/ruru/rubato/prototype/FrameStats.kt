package com.ruru.rubato.prototype

import kotlin.math.roundToLong

/**
 * 每一格的繪製時間與掉格（試玩原型的量測，design〈交給下一階段〉要實機的數字）。
 * 畫面執行緒每格呼叫 [onFrame]；[summary] 從哪條執行緒都可以讀。
 *
 * - 繪製時間：鎖住畫布、畫完、交出去（`lockHardwareCanvas` 到 `unlockCanvasAndPost`）。
 *   [Summary.drawMs] 只算畫的部分；[Summary.totalMs] 含等緩衝區和交出去。
 * - 掉格：相鄰兩格的 vsync 時間差超過 1.5 個週期，多出來的週期數就是掉的格數。
 */
class FrameStats {
    data class Summary(
        val frames: Int,
        val seconds: Double,
        val fps: Double,
        val drawAvgMs: Double,
        val drawP50Ms: Double,
        val drawP95Ms: Double,
        val drawP99Ms: Double,
        val drawMaxMs: Double,
        val totalAvgMs: Double,
        val totalP95Ms: Double,
        val totalMaxMs: Double,
        val dropped: Int,
        val vsyncPeriodMs: Double,
    ) {
        fun describe(): String =
            "frames=$frames fps=${fmt(fps)} draw avg=${fmt(drawAvgMs)} p50=${fmt(drawP50Ms)} p95=${fmt(drawP95Ms)} " +
                "p99=${fmt(drawP99Ms)} max=${fmt(drawMaxMs)}ms total avg=${fmt(totalAvgMs)} p95=${fmt(totalP95Ms)} " +
                "max=${fmt(totalMaxMs)}ms dropped=$dropped vsync=${fmt(vsyncPeriodMs)}ms"
    }

    private val lock = Any()
    private var draw = LongArray(INITIAL)
    private var total = LongArray(INITIAL)
    private var count = 0
    private var dropped = 0
    private var lastFrameNanos = 0L

    /** 相鄰兩格的間隔加總、間隔數（[breakSequence] 前後不相鄰，中間停住的時間不算） */
    private var spanNanos = 0L
    private var intervals = 0
    private var lastPeriodNanos = 0L

    private var windowStartNanos = 0L
    private var windowFrames = 0
    private var windowDrawSum = 0L
    private var windowDrawMax = 0L
    private var windowDropped = 0

    /** 最近半秒的摘要，給遊玩畫面上的統計顯示（每半秒換一次） */
    @Volatile
    var recent: String = ""
        private set

    fun onFrame(frameTimeNanos: Long, periodNanos: Long, drawNanos: Long, totalNanos: Long) {
        synchronized(lock) {
            if (count == draw.size) {
                draw = draw.copyOf(count * 2)
                total = total.copyOf(count * 2)
            }
            draw[count] = drawNanos
            total[count] = totalNanos
            count++
            var missed = 0
            if (lastFrameNanos != 0L) {
                val gap = frameTimeNanos - lastFrameNanos
                spanNanos += gap
                intervals++
                if (periodNanos > 0 && gap > periodNanos * 3 / 2) missed = (gap.toDouble() / periodNanos).roundToLong().toInt() - 1
            } else {
                windowStartNanos = frameTimeNanos
                windowFrames = 0
                windowDrawSum = 0
                windowDrawMax = 0
                windowDropped = 0
            }
            dropped += missed
            lastFrameNanos = frameTimeNanos
            lastPeriodNanos = periodNanos

            windowFrames++
            windowDrawSum += drawNanos
            windowDrawMax = maxOf(windowDrawMax, drawNanos)
            windowDropped += missed
            val windowNanos = frameTimeNanos - windowStartNanos
            if (windowNanos >= WINDOW_NANOS) {
                val fps = (windowFrames - 1).coerceAtLeast(0) * 1e9 / windowNanos
                recent = "FPS ${fmt(fps)} · 畫 ${fmt(windowDrawSum / 1e6 / windowFrames)}ms（最多 ${fmt(windowDrawMax / 1e6)}）" +
                    " · 掉格 $dropped（+$windowDropped）"
                windowStartNanos = frameTimeNanos
                windowFrames = 1
                windowDrawSum = 0
                windowDrawMax = 0
                windowDropped = 0
            }
        }
    }

    /** Surface 重建、畫面停住後再開始畫時呼叫：下一格不和上一格算間隔，中間的時間不算掉格、也不算進 FPS */
    fun breakSequence() {
        synchronized(lock) { lastFrameNanos = 0L }
    }

    fun summary(): Summary = synchronized(lock) {
        if (count == 0) return Summary(0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0, lastPeriodNanos / 1e6)
        val d = draw.copyOf(count).also { it.sort() }
        val t = total.copyOf(count).also { it.sort() }
        val seconds = spanNanos / 1e9
        Summary(
            frames = count,
            seconds = seconds,
            fps = if (seconds > 0) intervals / seconds else 0.0,
            drawAvgMs = d.average() / 1e6,
            drawP50Ms = percentile(d, 0.50),
            drawP95Ms = percentile(d, 0.95),
            drawP99Ms = percentile(d, 0.99),
            drawMaxMs = d.last() / 1e6,
            totalAvgMs = t.average() / 1e6,
            totalP95Ms = percentile(t, 0.95),
            totalMaxMs = t.last() / 1e6,
            dropped = dropped,
            vsyncPeriodMs = lastPeriodNanos / 1e6,
        )
    }

    private fun percentile(sorted: LongArray, p: Double): Double =
        sorted[((sorted.size - 1) * p).roundToLong().toInt()] / 1e6

    companion object {
        private const val INITIAL = 4_096
        private const val WINDOW_NANOS = 500_000_000L

        fun fmt(value: Double): String = String.format(java.util.Locale.US, "%.1f", value)
    }
}
