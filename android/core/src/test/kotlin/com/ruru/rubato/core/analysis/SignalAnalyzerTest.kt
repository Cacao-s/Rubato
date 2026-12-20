package com.ruru.rubato.core.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.abs

class SignalAnalyzerTest {

    /** 從播放用的 44.1 kHz 立體聲 PCM 一路跑完：長度、BPM、拍點、小節頭、起音都對。 */
    @Test
    fun stereo44100DrumLoop() {
        val (drums, beatsTrue, isDownbeat) = Synth.drumLoop(120.0, 20.0, startSec = 0.6, firstBeatInBar = 2, sr = 44_100)
        val pcm = Synth.toPcm16Stereo(drums)
        val result = SignalAnalyzer().analyze(pcm, channels = 2, sampleRate = 44_100)

        assertEquals(20 * 22_050, result.audio.size)
        assertEquals(22_050, result.sampleRate)
        val grid = result.beats
        assertFalse(grid.variable)
        assertEquals(120.0, grid.bpm, 1.2)
        for (b in grid.beatTimesSec) assertTrue("beat $b", beatsTrue.minOf { abs(it - b) } <= 0.01)
        assertTrue(grid.beatTimesSec.size >= beatsTrue.size - 2)
        val downTrue = beatsTrue.filterIndexed { i, _ -> isDownbeat[i] }
        for (i in grid.downbeatIndices) assertTrue(downTrue.minOf { abs(it - grid.beatTimesSec[i]) } <= 0.01)

        // 每一拍都有全頻帶起音；大鼓的拍有低頻起音
        val full = result.onsets.onsets(OnsetBand.FULL)
        for (t in beatsTrue) assertTrue("onset at $t", full.any { abs(it.timeSec - t) <= 0.005 })
        val low = result.onsets.onsets(OnsetBand.LOW)
        for (t in downTrue) assertTrue("low onset at $t", low.any { abs(it.timeSec - t) <= 0.005 })
    }

    /**
     * JVM 上 90 秒要跑多久（只當參考，手機要另外量）。預設略過，要量時：
     * `RUBATO_BENCH=1 ./gradlew :core:test --tests '*SignalAnalyzerTest.benchmark90Seconds'`，結果在測試報告的標準輸出。
     */
    @Test
    fun benchmark90Seconds() {
        assumeTrue(System.getenv("RUBATO_BENCH") == "1")
        val sr = 44_100
        val (drums, _, _) = Synth.drumLoop(124.0, 90.0, sr = sr)
        for (i in 0 until 180) {
            val t = 0.5 + i * 0.48
            Synth.addToneBurst(drums, listOf(220.0, 277.2, 329.6, 440.0)[i % 4], t, 0.4, amp = 0.15, sr = sr)
        }
        val noise = Synth.whiteNoise(drums.size, 0.01f, seed = 9)
        for (i in drums.indices) drums[i] += noise[i]
        val right = FloatArray(drums.size) { drums[it] * 0.8f }
        val pcm = Synth.toPcm16Stereo(drums, right)

        val superFlux = SuperFlux()
        val tracker = BeatTracker()
        val runs = 7
        val resampleMs = DoubleArray(runs)
        val onsetMs = DoubleArray(runs)
        val beatMs = DoubleArray(runs)
        var grid = BeatGrid.EMPTY
        for (r in 0 until runs) {
            val t0 = System.nanoTime()
            val audio = AnalysisAudio.fromPcm16(pcm, 2, sr)
            val t1 = System.nanoTime()
            val onsets = superFlux.analyze(audio)
            val t2 = System.nanoTime()
            grid = tracker.track(onsets)
            val t3 = System.nanoTime()
            resampleMs[r] = (t1 - t0) / 1e6
            onsetMs[r] = (t2 - t1) / 1e6
            beatMs[r] = (t3 - t2) / 1e6
        }
        // 前 2 次當暖機（JIT），取後 5 次的中位數
        fun median(x: DoubleArray) = x.copyOfRange(2, runs).sorted()[2]
        println("90 s stereo 44.1 kHz on JVM (median of 5 after 2 warm-up runs, ${Runtime.getRuntime().availableProcessors()} cores, single thread)")
        println("  resample + downmix : %.0f ms".format(median(resampleMs)))
        println("  SuperFlux          : %.0f ms".format(median(onsetMs)))
        println("  tempo + beats      : %.0f ms".format(median(beatMs)))
        println("  total              : %.0f ms".format(median(resampleMs) + median(onsetMs) + median(beatMs)))
        println("  first run total    : %.0f ms".format(resampleMs[0] + onsetMs[0] + beatMs[0]))
        println("  bpm ${"%.2f".format(grid.bpm)}, ${grid.beatTimesSec.size} beats")
    }
}
