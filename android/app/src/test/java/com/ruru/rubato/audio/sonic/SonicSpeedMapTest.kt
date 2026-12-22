package com.ruru.rubato.audio.sonic

import com.ruru.rubato.core.audio.SpeedMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin

/** 慢速播放（D-35）：Sonic 變速後，對照表要把輸出位置換回原始位置；這裡用「聲音本身帶著位置」的測試訊號量誤差 */
class SonicSpeedMapTest {
    private val rate = 44_100
    private val chunkFrames = rate / 100

    /** 左右聲道相同：440 Hz 正弦乘上「位置」包絡，位置從 0 線性爬到 1，包絡的值可以讀回原始位置 */
    private fun signal(totalFrames: Int): ShortArray {
        val out = ShortArray(totalFrames * 2)
        for (i in 0 until totalFrames) {
            val position = i.toDouble() / totalFrames
            val value = (sin(2 * Math.PI * 440 * i / rate) * (0.2 + 0.8 * position) * 12_000).toInt().toShort()
            out[i * 2] = value
            out[i * 2 + 1] = value
        }
        return out
    }

    private class Result(val output: ShortArray, val map: SpeedMap)

    private fun run(speed: Float, totalFrames: Int): Result {
        val sonic = Sonic(rate, 2, speed, 1f, rate, false)
        val map = SpeedMap(0, speed.toDouble(), rate)
        val input = signal(totalFrames)
        val out = ArrayList<Short>()
        var framesIn = 0L
        var framesOut = 0L
        val buffer = ByteBuffer.allocate(chunkFrames * 4).order(ByteOrder.nativeOrder())
        var start = 0
        while (start + chunkFrames <= totalFrames) {
            buffer.clear()
            buffer.asShortBuffer().put(input, start * 2, chunkFrames * 2)
            sonic.queueInput(buffer)
            framesIn += chunkFrames
            val bytes = sonic.outputSize
            val dest = ByteBuffer.allocate(bytes).order(ByteOrder.nativeOrder())
            sonic.getOutput(dest)
            dest.flip()
            val shorts = ShortArray(bytes / 2)
            dest.asShortBuffer().get(shorts)
            shorts.forEach { out += it }
            val frames = bytes / 4
            if (frames > 0) {
                framesOut += frames
                map.record(framesOut, framesIn - sonic.pendingInputBytes / 4.0)
            }
            start += chunkFrames
        }
        return Result(out.toShortArray(), map)
    }

    /** 輸出 [fromFrame] 開始 [windowFrames] 個 frame 的包絡（絕對值的平均 ÷ 12000，再還原成位置） */
    private fun envelopeAt(output: ShortArray, fromFrame: Int, windowFrames: Int): Double {
        var sum = 0.0
        for (i in fromFrame until fromFrame + windowFrames) sum += abs(output[i * 2].toInt())
        val level = sum / windowFrames / 12_000 / (2 / Math.PI)
        return ((level - 0.2) / 0.8).coerceIn(0.0, 1.0)
    }

    @Test
    fun halfSpeedTakesTwiceAsManyOutputFrames() {
        val total = rate * 6
        val result = run(0.5f, total)
        val ratio = result.output.size / 2.0 / total
        assertEquals(2.0, ratio, 0.1)
    }

    @Test
    fun tableMapsOutputBackToTheOriginalPositionWithinAFewTensOfMilliseconds() {
        for (speed in listOf(0.5f, 0.75f)) {
            val total = rate * 12
            val result = run(speed, total)
            val worstMs = (2..8).maxOf { second ->
                val outFrame = (second * rate / speed).toInt()
                val sourceFromTable = result.map.sourceFrameAt(outFrame.toDouble() + rate / 40.0)
                val measured = envelopeAt(result.output, outFrame, rate / 20) * total
                abs(sourceFromTable - measured) * 1000.0 / rate
            }
            assertTrue("speed $speed worst error $worstMs ms", worstMs < 60.0)
        }
    }

    @Test
    fun tableIsMonotonicAndEndsNearTheFedInput() {
        val total = rate * 4
        val result = run(0.75f, total)
        var last = -1.0
        for (k in 0 until result.output.size / 2 step 441) {
            val s = result.map.sourceFrameAt(k.toDouble())
            assertTrue(s >= last)
            last = s
        }
        assertEquals(total.toDouble(), result.map.sourceFrameAt(result.output.size / 2.0), rate * 0.1)
    }
}
