package com.ruru.rubato.play

class ScoreRoll {
    private var from = 0L
    private var to = 0L
    private var startMs = 0.0

    fun shown(score: Long, nowMs: Double, running: Boolean): Long {
        if (score != to) {
            from = if (score > to) rolling(nowMs) else score
            to = score
            startMs = nowMs
        }
        return if (running) rolling(nowMs) else to
    }

    private fun rolling(nowMs: Double): Long {
        val p = (nowMs - startMs) / ROLL_MS
        return if (p in 0.0..1.0) from + ((to - from) * p).toLong() else to
    }

    companion object {
        const val ROLL_MS = 150.0
    }
}

class ComboFade {
    var count = 0
        private set
    var alpha = 0f
        private set
    private var combo = 0
    private var lost = 0
    private var lostAtMs = 0.0
    private var lastMs = Double.NEGATIVE_INFINITY

    fun update(next: Int, nowMs: Double) {
        if (nowMs < lastMs) {
            lost = 0
        } else if (next < combo) {
            lost = combo
            lostAtMs = nowMs
        }
        combo = next
        lastMs = nowMs
        val p = (nowMs - lostAtMs) / FADE_MS
        when {
            next >= SHOWN_FROM -> show(next, 1f)
            lost >= SHOWN_FROM && p in 0.0..1.0 -> show(lost, (1.0 - p).toFloat())
            else -> show(0, 0f)
        }
    }

    private fun show(count: Int, alpha: Float) {
        this.count = count
        this.alpha = alpha
    }

    companion object {
        const val SHOWN_FROM = 2
        const val FADE_MS = 200.0
    }
}
