package com.ruru.rubato.play

import android.graphics.Paint
import android.graphics.RenderNode
import android.graphics.Typeface
import android.os.Build
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.prototype.PrototypeSettings
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val TAG = "PlayRendererFrameTest"

/**
 * 遊玩畫面每格不配置 native 物件（修正 I）：用正式的 [PlayRenderer]、主題字型和背景圖，
 * 畫到 [RenderNode]（和 `lockHardwareCanvas` 一樣是錄製用的硬體 Canvas）。
 *
 * 修正 I 之前每格切換 `fontVariationSettings`，每次都建一個新的 Typeface：Pixel 4 上一格十幾毫秒，
 * native heap 每局多幾百 MB。這裡檢查兩件事：
 * - 畫筆的字型畫了幾百格之後還是同一個物件（每格換字型就會失敗）。
 * - 畫幾百格 native heap 不會一直往上加。
 */
@RunWith(AndroidJUnit4::class)
class PlayRendererFrameTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val themeBefore = AppTheme.colors.id

    @After
    fun restoreTheme() = AppTheme.select(themeBefore)

    @Test
    fun starTrailKeepsItsTypefacesAndNativeHeap() = drawFrames("theme_1")

    @Test
    fun firstSnowKeepsItsTypefacesAndNativeHeap() = drawFrames("theme_2")

    private fun drawFrames(themeId: String) {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        AppTheme.select(themeId)
        val renderer = PlayRenderer(AppTheme.loadBackground(context), AppTheme.typeface(context))
        val game = PlayGame(
            chart = DemoChart.build(),
            rangeStartMs = DemoChart.RANGE_START_MS,
            rangeEndMs = DemoChart.RANGE_END_MS,
            judgeConfig = PrototypeSettings().judgeConfig(),
            tPre = PrototypeSettings().tPre,
            compensationMs = 0.0,
        )
        game.start()
        // 沒有聲音：左下多畫「無聲」；量測文字打開：左上多畫幾行系統字型的字
        val scene = PlayScene(game, silent = true).apply {
            difficultyLabel = "難度 41"
            silentLabel = "無聲"
            stats = listOf("FPS 90.0 · 畫 2.0ms", "螢幕 90.0Hz · 時鐘 ADVANCING", "打擊音效 低延遲", "平均偏差 -")
        }
        val layout = PlayLayout.fit(SURFACE_WIDTH, SURFACE_HEIGHT)
        val node = RenderNode("play")
        node.setPosition(0, 0, SURFACE_WIDTH, SURFACE_HEIGHT)
        var timeMs = 1_000.0
        val cues = PlayGame.HitCount()
        fun frame() {
            // 不按：點照時間變 Miss，判定文字、Miss 的淡出也會畫到
            game.advance({ timeMs }, cues)
            game.snapshot(scene.frame, timeMs)
            scene.displayMs = timeMs
            val canvas = node.beginRecording(SURFACE_WIDTH, SURFACE_HEIGHT)
            try {
                renderer.draw(canvas, layout, scene)
            } finally {
                node.endRecording()
            }
            timeMs += FRAME_MS
        }

        repeat(WARM_UP_FRAMES) { frame() }
        val typefaces = typefacesOf(renderer)
        val heapBefore = nativeHeapAfterGc()
        val start = System.nanoTime()
        repeat(FRAMES) { frame() }
        val drawMs = (System.nanoTime() - start) / 1e6 / FRAMES
        val heapAfter = nativeHeapAfterGc()
        val grownKb = (heapAfter - heapBefore) / 1024
        Log.i(TAG, "$themeId: frames=$FRAMES draw avg=${"%.2f".format(drawMs)}ms nativeHeap +${grownKb}KB")

        val after = typefacesOf(renderer)
        for ((name, typeface) in typefaces) assertSame("$themeId: $name 的字型每格換了一個新的", typeface, after[name])
        assertTrue("$themeId: 畫 $FRAMES 格 native heap 多了 ${grownKb}KB", grownKb < MAX_GROWTH_KB)
    }

    /** [PlayRenderer] 和它的 [SnowArt] 所有畫筆目前的字型（欄位名 → 字型） */
    private fun typefacesOf(renderer: PlayRenderer): Map<String, Typeface?> {
        val art = PlayRenderer::class.java.getDeclaredField("art").apply { isAccessible = true }.get(renderer)!!
        return paintsOf(renderer, "PlayRenderer") + paintsOf(art, "SnowArt")
    }

    private fun paintsOf(owner: Any, prefix: String): Map<String, Typeface?> =
        owner.javaClass.declaredFields
            .filter { Paint::class.java.isAssignableFrom(it.type) }
            .associate { field ->
                field.isAccessible = true
                "$prefix.${field.name}" to (field.get(owner) as Paint).typeface
            }

    /** 收完垃圾、跑完 native 的清理之後還佔著的 native heap */
    private fun nativeHeapAfterGc(): Long {
        repeat(3) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            Thread.sleep(100)
        }
        return Debug.getNativeHeapAllocatedSize()
    }

    private companion object {
        const val SURFACE_WIDTH = 2280
        const val SURFACE_HEIGHT = 1080
        const val FRAME_MS = 1000.0 / 90
        const val WARM_UP_FRAMES = 90
        const val FRAMES = 900
        const val MAX_GROWTH_KB = 4 * 1024L
    }
}
