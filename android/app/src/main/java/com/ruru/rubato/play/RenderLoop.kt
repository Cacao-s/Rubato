package com.ruru.rubato.play

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import androidx.annotation.RequiresApi

/**
 * 畫面執行緒（D-20）：專用的 `HandlerThread`，在那條執行緒用 Choreographer，每個 vsync 畫一格。
 * 每格給「這一格預計顯示的時間」（D-21）：
 * - API 33 起用 `postVsyncCallback` 的 `expectedPresentationTimeNanos`。
 * - 以下用 `postFrameCallback` 的 `frameTimeNanos` ＋ 2 × vsync 週期（估計，誤差約 0～1 格）。
 *
 * [start]、[stop] 在主執行緒呼叫；[stop] 會等執行緒結束，Surface 銷毀前一定要先停（D-20 風險）。
 *
 * 畫面停住時不空轉（修正 I）：[onFrame] 回 false 就不再要下一個 vsync，等 [wake] 再開始。
 * [wake] 和 vsync 的回呼在同一條執行緒排隊，回呼正在跑時叫的 [wake] 會等它回完才看要不要重新開始，不會漏掉。
 */
class RenderLoop(
    /** 目前的 vsync 週期（奈秒）；API 33 以下估計顯示時間用 */
    private val vsyncPeriodNanos: () -> Long,
    /** 畫一格；回 true 要下一格，回 false 停在這一格 */
    private val onFrame: (frameTimeNanos: Long, presentNanos: Long) -> Boolean,
) {
    /** 用哪一條路拿顯示時間（量測顯示用） */
    val api: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) "vsyncCallback(API33+)" else "frameCallback+2vsync"

    private val thread = HandlerThread("rubato-render", Process.THREAD_PRIORITY_DISPLAY)

    @Volatile
    private var handler: Handler? = null

    /** 只在畫面執行緒讀寫 */
    private var running = false
    private var idle = false
    private var choreographer: Choreographer? = null
    private var vsync: VsyncPath? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            idle = !onFrame(frameTimeNanos, frameTimeNanos + 2 * vsyncPeriodNanos())
            if (!idle) choreographer?.postFrameCallback(this)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private inner class VsyncPath : Choreographer.VsyncCallback {
        override fun onVsync(data: Choreographer.FrameData) {
            if (!running) return
            idle = !onFrame(data.frameTimeNanos, data.preferredFrameTimeline.expectedPresentationTimeNanos)
            if (!idle) choreographer?.postVsyncCallback(this)
        }
    }

    fun start() {
        thread.start()
        val h = Handler(thread.looper)
        handler = h
        h.post {
            choreographer = Choreographer.getInstance()
            running = true
            requestFrame()
        }
    }

    /** 停住的話再開始畫（任何執行緒都可以叫）；正在畫就不用做什麼 */
    fun wake() {
        handler?.post {
            if (running && idle) {
                idle = false
                requestFrame()
            }
        }
    }

    private fun requestFrame() {
        val c = choreographer ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val callback = vsync ?: VsyncPath().also { vsync = it }
            c.postVsyncCallback(callback)
        } else {
            c.postFrameCallback(frameCallback)
        }
    }

    fun stop() {
        handler?.post {
            running = false
            val c = choreographer
            if (c != null) {
                c.removeFrameCallback(frameCallback)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    vsync?.let { c.removeVsyncCallback(it) }
                }
            }
        }
        thread.quitSafely()
        thread.join(STOP_TIMEOUT_MS)
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 1_000L
    }
}
