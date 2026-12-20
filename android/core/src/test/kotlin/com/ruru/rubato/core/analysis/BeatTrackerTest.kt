package com.ruru.rubato.core.analysis

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log2

class BeatTrackerTest {

    private val superFlux = SuperFlux()
    private val tracker = BeatTracker()

    /** 固定 BPM 的 click：BPM 誤差 ≤ 1%（研究文件的初值），每一拍都落在 click 上（≤ 10 ms），沒有漏拍。 */
    @Test
    fun steadyClickTracks() {
        for (bpm in listOf(90.0, 120.0, 128.0, 150.0, 174.0)) {
            val (audio, clicks) = Synth.clickTrack(bpm, 30.0)
            val grid = tracker.track(superFlux.analyze(audio))
            val beats = grid.beatTimesSec
            val worst = beats.maxOf { b -> clicks.minOf { abs(it - b) } } * 1000.0
            println("bpm $bpm: grid ${"%.2f".format(grid.bpm)} estimate ${"%.2f".format(grid.tempoEstimate)} beats ${beats.size}/${clicks.size} worst ${"%.1f".format(worst)} ms")
            assertFalse("bpm $bpm variable", grid.variable)
            assertEquals("bpm $bpm", bpm, grid.bpm, bpm * 0.01)
            assertTrue("bpm $bpm worst $worst ms", worst <= 10.0)
            assertTrue("bpm $bpm beats ${beats.size} of ${clicks.size}", beats.size >= clicks.size - 2)
            assertArrayEquals(beats.sortedArray(), beats, 0.0)
        }
    }

    /** 鼓組（第 1 拍大鼓、2、4 拍小鼓、半拍 hi-hat），從小節的第 2 拍開始：拍點、BPM、小節頭都對。 */
    @Test
    fun drumLoopBeatsAndDownbeats() {
        for (bpm in listOf(100.0, 128.0)) {
            val (audio, beatsTrue, isDownbeat) = Synth.drumLoop(bpm, 30.0, firstBeatInBar = 1)
            val grid = tracker.track(superFlux.analyze(audio))
            val beats = grid.beatTimesSec
            println("drums $bpm: grid ${"%.2f".format(grid.bpm)} beats ${beats.size}/${beatsTrue.size}")
            assertEquals(bpm, grid.bpm, bpm * 0.01)
            for (b in beats) assertTrue("beat $b", beatsTrue.minOf { abs(it - b) } <= 0.01)
            assertTrue(beats.size >= beatsTrue.size - 2)

            val downTrue = beatsTrue.filterIndexed { i, _ -> isDownbeat[i] }
            val downFound = grid.downbeatIndices.map { beats[it] }
            assertTrue(downFound.isNotEmpty())
            for (d in downFound) assertTrue("downbeat $d", downTrue.minOf { abs(it - d) } <= 0.01)
        }
    }

    @Test
    fun silenceGivesEmptyGrid() {
        assertSame(BeatGrid.EMPTY, tracker.track(superFlux.analyze(Synth.silence(10.0))))
    }

    /** 從 100 BPM 慢慢加速到 130 BPM：判定成速度會變，拍點跟著 click 走（D-41、D-57）。 */
    @Test
    fun acceleratingTempoIsVariable() {
        val sec = 60.0
        val clicks = ArrayList<Double>()
        var t = 0.5
        while (t < sec - 0.5) {
            clicks += t
            val bpm = 100.0 + 30.0 * t / sec
            t += 60.0 / bpm
        }
        val audio = Synth.silence(sec)
        for (c in clicks) Synth.addClick(audio, c)
        val grid = tracker.track(superFlux.analyze(audio))
        val beats = grid.beatTimesSec
        val hit = clicks.count { c -> beats.any { abs(it - c) <= 0.01 } }
        val onClick = beats.count { b -> clicks.any { abs(it - b) <= 0.01 } }
        println("ramp: variable ${grid.variable} bpm ${"%.2f".format(grid.bpm)} beats ${beats.size} clicks ${clicks.size} hit $hit onClick $onClick")
        assertTrue(grid.variable)
        assertTrue("hit $hit of ${clicks.size}", hit >= clicks.size * 0.95)
        assertTrue("onClick $onClick of ${beats.size}", onClick >= beats.size * 0.95)
    }

    /** 小節頭的時間換成整數毫秒。 */
    @Test
    fun beatTimesInMilliseconds() {
        val grid = BeatGrid(120.0, 120.0, false, intArrayOf(0, 100), doubleArrayOf(0.0075, 0.5124), intArrayOf(0))
        assertArrayEquals(intArrayOf(8, 512), grid.beatTimesMs)
    }

    /**
     * 直接測移植的 librosa：每 50 格一個脈衝（每秒 100 格 → 120 BPM），速度估成 120、拍點剛好在脈衝上。
     * 第一個脈衝照 librosa 的寫法會掉：第 25 格被迫接到半拍前的第 0 格、累積分數被扣很多，
     * 動態規劃改接第 24 格，修頭時它又比一般拍弱而被修掉。
     */
    @Test
    fun librosaPortOnImpulseTrain() {
        val fps = 100.0
        val env = FloatArray(3_000)
        val pulses = (25 until env.size step 50).toList()
        for (p in pulses) env[p] = 1f

        val tg = LibrosaBeat.tempogram(env, 800, 1)
        val bpms = LibrosaBeat.tempoFrequencies(800, fps)
        val prior = LibrosaBeat.logPrior(bpms, 120.0, 1.0, 320.0)
        val mean = DoubleArray(800) { l -> tg.columns.sumOf { it[l] } / tg.columns.size }
        assertEquals(120.0, LibrosaBeat.bestTempo(mean, bpms, prior), 1e-9)

        val static = LibrosaBeat.beatTrack(env, fps, doubleArrayOf(120.0), 100.0, trim = true)
        assertEquals(pulses.drop(1), static.toList())

        // 每格各自一個速度、但全部一樣時，結果要和固定速度相同
        val varying = LibrosaBeat.beatTrack(env, fps, DoubleArray(env.size) { 120.0 }, 100.0, trim = true)
        assertEquals(static.toList(), varying.toList())

        // 不修頭尾時，第 24 格（離第一個脈衝 1 格）會留下來
        val untrimmed = LibrosaBeat.beatTrack(env, fps, doubleArrayOf(120.0), 100.0, trim = false)
        assertEquals(listOf(24) + pulses.drop(1), untrimmed.toList())
    }

    /** 先驗：320 BPM 以上是 −∞、120 BPM 是 0；每 25 格一個脈衝（240 BPM）時偏向 120（librosa 的行為）。 */
    @Test
    fun tempoPrior() {
        val bpms = LibrosaBeat.tempoFrequencies(800, 100.0)
        assertEquals(Double.POSITIVE_INFINITY, bpms[0], 0.0)
        assertEquals(6_000.0, bpms[1], 1e-9)
        val prior = LibrosaBeat.logPrior(bpms, 120.0, 1.0, 320.0)
        assertEquals(Double.NEGATIVE_INFINITY, prior[18], 0.0) // 333 BPM
        val z = log2(6_000.0 / 19 / 120.0)
        assertEquals(-0.5 * z * z, prior[19], 1e-12) // 315.8 BPM
        assertEquals(0.0, prior[50], 1e-12) // 120 BPM

        val env = FloatArray(3_000)
        for (p in 10 until env.size step 25) env[p] = 1f
        val tg = LibrosaBeat.tempogram(env, 800, 10)
        val mean = DoubleArray(800) { l -> tg.columns.sumOf { it[l] } / tg.columns.size }
        assertEquals(120.0, LibrosaBeat.bestTempo(mean, bpms, prior), 1e-9)
    }
}
