package com.ruru.rubato.core.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class SuperFluxTest {

    private val superFlux = SuperFlux()

    @Test
    fun silenceHasNoOnsets() {
        val result = superFlux.analyze(Synth.silence(5.0))
        assertEquals(1_000, result.frameCount)
        assertTrue(result.onsets.isEmpty())
        for (band in OnsetBand.entries) assertTrue(result.envelope(band).all { it == 0f })
    }

    @Test
    fun emptyInput() {
        val result = superFlux.analyze(FloatArray(0))
        assertEquals(0, result.frameCount)
        assertTrue(result.onsets.isEmpty())
    }

    /** click 的時間和偵測到的起音相差 5 ms 內（研究文件的初值是 ≤ 10 ms）；安靜和有背景噪音都測。 */
    @Test
    fun clickOnsetsWithinFiveMilliseconds() {
        val times = listOf(0.5, 1.13, 1.71, 2.4, 2.65, 3.05, 3.77, 4.2, 4.91, 5.5, 6.02, 6.6)
        for (background in listOf(0f, 0.01f, 0.03f)) {
            val buf = Synth.whiteNoise((7.5 * Synth.SR).toInt(), background, seed = 5)
            for (t in times) Synth.addClick(buf, t)
            val onsets = superFlux.analyze(buf).onsets(OnsetBand.FULL)
            val errors = times.map { t -> onsets.minOf { abs(it.timeSec - t) } * 1000.0 }
            println("background $background: ${onsets.size} onsets, |error| ms ${errors.joinToString { "%.1f".format(it) }}")
            if (background == 0f) assertEquals(times.size, onsets.size)
            for (e in errors) assertTrue("background $background error $e ms", e <= 5.0)
        }
    }

    /** 低、中、高三個頻段的正弦短音：自己的頻段抓到、時間對，而且自己的頻段最強。 */
    @Test
    fun toneBurstsLandInTheirBand() {
        val cases = listOf(
            Triple(60.0, 1.0, OnsetBand.LOW),
            Triple(1_000.0, 2.0, OnsetBand.MID),
            Triple(8_000.0, 3.0, OnsetBand.HIGH),
        )
        val buf = Synth.silence(4.0)
        for ((freq, t, _) in cases) Synth.addToneBurst(buf, freq, t, 0.4, amp = 0.5)
        val result = superFlux.analyze(buf)
        for ((freq, t, band) in cases) {
            val near = result.onsets.filter { abs(it.timeSec - t) < 0.05 && it.band != OnsetBand.FULL }
            println("$freq Hz at $t: ${near.joinToString { "${it.band}@${"%.4f".format(it.timeSec)}(${"%.2f".format(it.strength)})" }}")
            val own = near.filter { it.band == band }
            assertEquals("$freq Hz", 1, own.size)
            assertEquals("$freq Hz time", t, own[0].timeSec, 0.005)
            assertEquals("$freq Hz strongest band", band, near.maxBy { it.strength }.band)
        }
        // 中、高頻的音不會出現在低頻
        assertTrue(result.onsets(OnsetBand.LOW).none { it.timeSec > 1.5 })
    }

    /** 抖音（6 Hz、上下 1 個半音）只算一個起音：SuperFlux 最大值濾波的目的（D-40）。 */
    @Test
    fun vibratoIsOneOnset() {
        val buf = Synth.silence(3.5)
        val start = (0.5 * Synth.SR).toInt()
        val length = (2.5 * Synth.SR).toInt()
        // 收尾要慢：太快的收尾本身會讓頻譜變寬，在空的頻帶冒出起音
        val ramp = 0.15 * Synth.SR
        var phase = 0.0
        for (i in 0 until length) {
            val t = i.toDouble() / Synth.SR
            val freq = 440.0 * 2.0.pow(sin(2.0 * PI * 6.0 * t) / 12.0)
            phase += 2.0 * PI * freq / Synth.SR
            val env = minOf(1.0, i / (0.005 * Synth.SR), (length - i) / ramp)
            buf[start + i] += (0.5 * env * sin(phase)).toFloat()
        }
        val onsets = superFlux.analyze(buf).onsets(OnsetBand.FULL)
        println("vibrato onsets: ${onsets.joinToString { "%.4f".format(it.timeSec) }}")
        assertEquals(1, onsets.size)
        assertEquals(0.5, onsets[0].timeSec, 0.005)

        // 對照：拿掉最大值濾波（一般 spectral flux）會多出假的起音
        val plain = SuperFlux(SuperFluxConfig(maxFilterBands = 1)).analyze(buf).onsets(OnsetBand.FULL)
        println("plain flux onsets: ${plain.joinToString { "%.3f".format(it.timeSec) }}")
        assertTrue(plain.size > 1)
    }

    /**
     * 持續的白噪音：開頭抓到；之後門檻 1.1 擋不掉噪音本身的起伏，會冒出弱起音，
     * 但強度都不到開頭的 1/10，規則層可以用強度篩掉。
     */
    @Test
    fun steadyWhiteNoiseOnlyGivesWeakOnsets() {
        val buf = Synth.silence(11.0)
        val noise = Synth.whiteNoise(10 * Synth.SR, 0.3f, seed = 3)
        System.arraycopy(noise, 0, buf, Synth.SR / 2, noise.size)
        val onsets = superFlux.analyze(buf).onsets(OnsetBand.FULL)
        val first = onsets.first()
        val later = onsets.filter { it.timeSec > 0.6 && it.timeSec < 10.4 }
        println("white noise: first ${first.strength} at ${first.timeSec}, ${later.size} later, max ${later.maxOf { it.strength }}")
        assertEquals(0.5, first.timeSec, 0.005)
        for (o in later) assertTrue("strength ${o.strength} at ${o.timeSec}", o.strength < 0.1f * first.strength)

        // 小聲的噪音幾乎不冒
        val quiet = Synth.silence(11.0)
        System.arraycopy(Synth.whiteNoise(10 * Synth.SR, 0.01f, seed = 3), 0, quiet, Synth.SR / 2, noise.size)
        assertTrue(superFlux.analyze(quiet).onsets(OnsetBand.FULL).count { it.timeSec > 0.6 } <= 1)
    }

    /** hi-hat 一樣的噪音短音每 0.25 秒一下：高頻每一下都抓到。 */
    @Test
    fun hatsAreHighBandOnsets() {
        val buf = Synth.silence(4.0)
        val times = (0 until 12).map { 0.5 + it * 0.25 }
        for (t in times) Synth.addHat(buf, t)
        val high = superFlux.analyze(buf).onsets(OnsetBand.HIGH)
        assertEquals(times.size, high.size)
        for ((t, o) in times.zip(high)) assertEquals(t, o.timeSec, 0.005)
    }

    @Test
    fun frameTimesAreFiveMilliseconds() {
        val result = superFlux.analyze(Synth.silence(1.0))
        assertEquals(200.0, result.frameRate, 0.0)
        assertEquals(200, result.frameCount)
        assertEquals(0.035 + 0.0075, result.frameTimeSec(7), 1e-12)
    }
}
