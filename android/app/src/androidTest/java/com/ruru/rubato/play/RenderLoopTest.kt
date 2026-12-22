package com.ruru.rubato.play

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 畫面停住時不空轉（修正 I）：[RenderLoop] 的回呼回 false 就不再要 vsync，[RenderLoop.wake] 才再畫。
 * 修正 I 之前暫停時遊玩畫面照樣每格重畫。
 */
@RunWith(AndroidJUnit4::class)
class RenderLoopTest {
    @Test
    fun drawsOnceAndWaitsUntilWoken() {
        val frames = AtomicInteger()
        val keepGoing = AtomicBoolean(false)
        val loop = RenderLoop({ 16_666_667L }) { _, _ ->
            frames.incrementAndGet()
            keepGoing.get()
        }
        loop.start()
        try {
            Thread.sleep(SETTLE_MS)
            assertEquals("開始後畫一格就停", 1, frames.get())

            loop.wake()
            Thread.sleep(SETTLE_MS)
            assertEquals("叫醒一次再畫一格", 2, frames.get())

            keepGoing.set(true)
            loop.wake()
            Thread.sleep(SETTLE_MS)
            assertTrue("回 true 就一直畫：${frames.get()} 格", frames.get() >= 2 + MIN_RUNNING_FRAMES)

            keepGoing.set(false)
            Thread.sleep(SETTLE_MS)
            val stopped = frames.get()
            Thread.sleep(SETTLE_MS)
            assertEquals("回 false 之後不再畫", stopped, frames.get())

            loop.wake()
            loop.wake()
            Thread.sleep(SETTLE_MS)
            assertEquals("停住時連叫兩次也只畫一格", stopped + 1, frames.get())
        } finally {
            loop.stop()
        }
    }

    private companion object {
        const val SETTLE_MS = 400L

        /** 400 毫秒至少畫這麼多格（60 Hz 是 24 格，留很多餘裕） */
        const val MIN_RUNNING_FRAMES = 8
    }
}
