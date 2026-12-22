package com.ruru.rubato.settings

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** 觸控事件發生的時間（System.nanoTime 的時間軸）：Android 14 起有奈秒，更舊的只有毫秒（D-36） */
fun MotionEvent.eventNanos(): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) eventTimeNanos else eventTime * 1_000_000L

@SuppressLint("ViewConstructor")
private class RawTouchView(context: Context, private val handler: () -> ((MotionEvent) -> Unit)) : View(context) {
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        handler()(event)
        return true
    }
}

/**
 * 直接收 `MotionEvent` 的區塊：延遲校正要精確的事件時間（[eventNanos]），觸控測試要看每一根手指，
 * Compose 的指標事件只有毫秒、也不好數同時幾根。事件的所有手指都送給 [onTouch]。
 */
@Composable
fun TouchSurface(modifier: Modifier, onTouch: (MotionEvent) -> Unit) {
    val current by rememberUpdatedState(onTouch)
    AndroidView(modifier = modifier, factory = { RawTouchView(it) { current } })
}
