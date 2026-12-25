package com.ruru.rubato.play

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.HardwareRenderer
import android.graphics.Rect
import android.os.Build
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView

/**
 * 遊玩區（D-19、D-51）：SurfaceView，自己的畫面執行緒（[RenderLoop]）每格畫；觸控覆寫 [onTouchEvent]（D-22）。
 * 只能在 `surfaceCreated` 到 `surfaceDestroyed` 之間碰 Surface，銷毀時先停畫面執行緒（D-20）。
 */
@SuppressLint("ViewConstructor")
class PlayView(context: Context, private val controller: PlayController) : SurfaceView(context), SurfaceHolder.Callback {
    @Volatile
    private var layout: PlayLayout? = null
    private var loop: RenderLoop? = null
    private var wake: (() -> Unit)? = null

    init {
        holder.addCallback(this)
        controller.watchSurface(holder)
        keepScreenOn = true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        controller.onSurfaceCreated(this)
        // 還沒拿到大小就先等下一格；暫停、結束時畫完一格就停（修正 I），狀態一變由 controller 叫醒
        val loop = RenderLoop(controller.vsyncPeriodNanos) { frameTime, present ->
            val current = layout ?: return@RenderLoop true
            controller.renderFrame(holder, current, frameTime, present)
        }
        controller.frameApi = loop.api
        val wake: () -> Unit = loop::wake
        controller.onRenderNeeded = wake
        this.wake = wake
        this.loop = loop
        loop.start()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        layout = PlayLayout.fit(width, height)
        // 遊玩中排除左右邊緣的返回手勢，返回改由暫停鍵處理（D-18）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
        loop?.wake()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // 只拿掉自己接上的：這一局留在 ViewModel 裡，Activity 重建後新的遊玩畫面會接上它自己的（修正 I）
        if (controller.onRenderNeeded === wake) controller.onRenderNeeded = null
        wake = null
        loop?.stop()
        loop = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) HardwareRenderer().destroy()
        controller.onSurfaceDestroyed()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        controller.onTouch(event, layout)
        return true
    }
}
