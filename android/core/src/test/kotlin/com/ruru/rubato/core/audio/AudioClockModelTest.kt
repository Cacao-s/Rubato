package com.ruru.rubato.core.audio

import com.ruru.rubato.core.audio.AudioClockModel.State
import com.ruru.rubato.core.audio.AudioClockModel.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

private const val SR = 48_000
private const val MS = 1_000_000L
private const val SEC = 1_000_000_000L
private const val T0 = 5 * SEC

/**
 * 模擬的音訊輸出：從 [audioStartNanos] 起出聲，播出的 frame 和系統時間成直線。
 * [shiftNanos] 讓實際播出整體晚一點（模擬爆音後的落差）。
 */
private class FakeOutput(
    val audioStartNanos: Long = T0 + 30 * MS,
    val timestampsFromNanos: Long = T0 + 60 * MS,
    val startFrame: Long = 0,
    var shiftNanos: Long = 0,
    val jitterNanos: Long = 0,
    val random: Random = Random(1),
) {
    fun presentedFrames(n: Long): Long {
        val t = n - audioStartNanos - shiftNanos
        return if (t <= 0) 0 else t * SR / SEC
    }

    /** 真正聽到的歌的時間（微秒） */
    fun truthUs(base: Long, n: Long): Long = base + framesToUs(presentedFrames(n), SR)

    fun timestamp(now: Long): Timestamp? {
        if (now < timestampsFromNanos) return null
        val at = now - 2 * MS
        val reported = at + if (jitterNanos == 0L) 0 else random.nextLong(-jitterNanos, jitterNanos + 1)
        return Timestamp((startFrame + presentedFrames(at)) and 0xFFFF_FFFFL, reported)
    }

    /** 播放位置：已經交給系統的 frame（比播出的早一點），歸零後從 0 算 */
    fun head(now: Long): Long = presentedFrames(now + 20 * MS) and 0xFFFF_FFFFL
}

class AudioClockModelTest {
    private val base = 10_000_000L

    private fun runPolls(model: AudioClockModel, output: FakeOutput, untilNanos: Long, withTimestamps: Boolean = true) {
        while (model.nextPollAtNanos <= untilNanos) {
            val now = model.nextPollAtNanos
            model.onPoll(now, if (withTimestamps) output.timestamp(now) else null, output.head(now))
        }
    }

    @Test
    fun staysFrozenUntilTimestampsAdvance() {
        val model = AudioClockModel(SR)
        val output = FakeOutput()
        model.start(base, T0)
        runPolls(model, output, T0 + 50 * MS)
        assertEquals(State.INITIALIZING, model.state)
        assertEquals(base, model.songTimeAt(T0 + 40 * MS))
        assertEquals(base, model.songTimeAt(T0 + 10 * SEC))
    }

    @Test
    fun locksOntoStableTimestampsAndPollsEvery10Seconds() {
        val model = AudioClockModel(SR)
        val output = FakeOutput()
        model.start(base, T0)
        assertEquals(T0, model.nextPollAtNanos)

        runPolls(model, output, T0 + 200 * MS)
        assertEquals(State.ADVANCING, model.state)
        assertTrue(model.snapshot.running)
        val lastPoll = model.nextPollAtNanos - 10 * SEC
        assertTrue("polled every 10 ms until locked", lastPoll in T0 + 60 * MS..T0 + 100 * MS)

        for (n in T0 + 200 * MS..T0 + 30 * SEC step 7 * MS) {
            runPolls(model, output, n)
            assertNear(output.truthUs(base, n), model.songTimeAt(n), 50)
        }
    }

    @Test
    fun jitteryTimestampsStaySmoothAndClose() {
        val model = AudioClockModel(SR)
        val output = FakeOutput(jitterNanos = 2 * MS)
        model.start(base, T0)
        runPolls(model, output, T0 + 300 * MS)
        assertEquals(State.ADVANCING, model.state)

        var previous = model.songTimeAt(T0 + 300 * MS)
        var nextExtraPoll = T0 + 300 * MS
        for (n in T0 + 301 * MS..T0 + 20 * SEC step MS) {
            if (n >= nextExtraPoll) {
                // 比正式輪詢頻繁得多，讓抖動充分影響模型
                model.onPoll(n, output.timestamp(n), output.head(n))
                nextExtraPoll = n + 100 * MS
            }
            val now = model.songTimeAt(n)
            assertNear(output.truthUs(base, n), now, 2_100)
            val step = now - previous
            assertTrue("never goes backwards: step=$step at $n", step >= 0)
            assertTrue("no visible jump: step=$step at $n", step <= 1_000 + 20)
            previous = now
        }
    }

    @Test
    fun unwrapsFramePositionAcross32Bits() {
        val startFrame = (1L shl 32) - SR / 2
        val model = AudioClockModel(SR)
        val output = FakeOutput(startFrame = startFrame)
        model.start(base, T0, startFrame)
        for (n in T0 + 200 * MS..T0 + 3 * SEC step 10 * MS) {
            model.onPoll(n, output.timestamp(n), output.head(n))
            assertTrue(model.state == State.ADVANCING || n < T0 + 300 * MS)
        }
        val n = T0 + 3 * SEC
        assertNear(output.truthUs(base, n), model.songTimeAt(n), 50)
    }

    @Test
    fun smallErrorIsCorrectedAt10MsPerSecond() {
        val model = AudioClockModel(SR)
        val output = FakeOutput()
        model.start(base, T0)
        runPolls(model, output, T0 + 2 * SEC)
        assertEquals(State.ADVANCING, model.state)

        val t = T0 + 2 * SEC
        val before = model.songTimeAt(t)
        output.shiftNanos = 20 * MS
        model.onPoll(t, output.timestamp(t), output.head(t))

        assertNear(before, model.songTimeAt(t), 30)
        assertNear(20_000, model.songTimeAt(t) - output.truthUs(base, t), 30)
        assertNear(10_000, model.songTimeAt(t + SEC) - output.truthUs(base, t + SEC), 30)
        assertNear(5_000, model.songTimeAt(t + 1_500 * MS) - output.truthUs(base, t + 1_500 * MS), 30)
        assertNear(0, model.songTimeAt(t + 2 * SEC) - output.truthUs(base, t + 2 * SEC), 30)
        assertNear(0, model.songTimeAt(t + 5 * SEC) - output.truthUs(base, t + 5 * SEC), 30)
    }

    @Test
    fun errorOf30MsOrMoreSnapsImmediately() {
        val model = AudioClockModel(SR)
        val output = FakeOutput()
        model.start(base, T0)
        runPolls(model, output, T0 + 2 * SEC)

        val t = T0 + 2 * SEC
        output.shiftNanos = 30 * MS
        model.onPoll(t, output.timestamp(t), output.head(t))
        assertNear(output.truthUs(base, t), model.songTimeAt(t), 30)
        assertNear(output.truthUs(base, t + 10 * MS), model.songTimeAt(t + 10 * MS), 30)
    }

    @Test
    fun fallsBackToHeadPositionWithoutTimestamps() {
        val model = AudioClockModel(SR)
        val output = FakeOutput()
        model.start(base, T0)

        runPolls(model, output, T0 + 400 * MS, withTimestamps = false)
        assertEquals(State.INITIALIZING, model.state)
        assertEquals(base, model.songTimeAt(T0 + 400 * MS))

        runPolls(model, output, T0 + 600 * MS, withTimestamps = false)
        assertEquals(State.NO_TIMESTAMP, model.state)
        assertTrue(model.snapshot.running)
        assertEquals(10 * SEC, model.nextPollAtNanos - (T0 + 510 * MS))
        // 播放位置不含輸出延遲（這裡模擬 20 ms），之後靠延遲校正補（D-33 方案 2）
        val n = T0 + 5 * SEC
        assertNear(output.truthUs(base, n) + 20_000, model.songTimeAt(n), 300)
    }

    @Test
    fun timestampsFromBeforeRestartAreIgnored() {
        val model = AudioClockModel(SR)
        model.start(base, T0)
        model.onPoll(T0 + 10 * MS, Timestamp(48_000, T0 - 50 * MS), 0)
        assertEquals(State.INITIALIZING, model.state)
        model.onPoll(T0 + 20 * MS, Timestamp(480, T0 + 15 * MS), 960)
        assertEquals(State.TIMESTAMP, model.state)
    }

    @Test
    fun timestampFarFromHeadPositionIsRejected() {
        val model = AudioClockModel(SR)
        model.start(base, T0)
        model.onPoll(T0 + 10 * MS, Timestamp(10L * SR, T0 + 8 * MS), 480)
        assertEquals(State.ERROR, model.state)
        assertEquals(500 * MS, model.nextPollAtNanos - (T0 + 10 * MS))
        // 不信時間戳，改用播放位置（480 frames ＝ 10 ms）
        assertEquals(base + 10_000, model.songTimeAt(T0 + 10 * MS))

        // 之後時間戳正常了：重新等它前進，再換成時間戳
        model.onPoll(T0 + 510 * MS, Timestamp(23_040, T0 + 508 * MS), 24_000)
        assertEquals(State.INITIALIZING, model.state)
        model.onPoll(T0 + 520 * MS, Timestamp(23_520, T0 + 518 * MS), 24_480)
        assertEquals(State.TIMESTAMP, model.state)
        model.onPoll(T0 + 530 * MS, Timestamp(24_000, T0 + 528 * MS), 24_960)
        assertEquals(State.ADVANCING, model.state)
        assertEquals(base + 500_000 + 2_000, model.songTimeAt(T0 + 530 * MS) - model.snapshot.correctionAt(T0 + 530 * MS))
    }

    /** `flush()` 之後還回報舊位置（AOSP 稱 startup glitch）：比開始後經過的時間還多，不信。 */
    @Test
    fun timestampAheadOfElapsedTimeIsRejected() {
        val model = AudioClockModel(SR)
        model.start(base, T0)
        // 開始 300 ms 後，時間戳說已經播了 2 秒（上一段的位置）；播放位置照文件在 flush() 後歸零了
        model.onPoll(T0 + 300 * MS, Timestamp(2L * SR, T0 + 298 * MS), 15_360)
        assertEquals(State.ERROR, model.state)
        assertEquals(base + 320_000, model.songTimeAt(T0 + 300 * MS))
    }

    @Test
    fun pauseFreezesAtCurrentPositionAndStopsPolling() {
        val model = AudioClockModel(SR)
        val output = FakeOutput()
        model.start(base, T0)
        runPolls(model, output, T0 + SEC)
        val t = T0 + SEC + 3 * MS
        val heard = model.songTimeAt(t)
        model.pause(t)
        assertEquals(State.IDLE, model.state)
        assertEquals(Long.MAX_VALUE, model.nextPollAtNanos)
        assertEquals(heard, model.songTimeAt(t + 10 * SEC))
    }

    @Test
    fun restartFromNewPositionFreezesThereUntilLocked() {
        val model = AudioClockModel(SR)
        val output = FakeOutput()
        model.start(base, T0)
        runPolls(model, output, T0 + SEC)

        val resumeAt = T0 + 2 * SEC
        val rewound = 3_000_000L
        model.start(rewound, resumeAt)
        assertEquals(State.INITIALIZING, model.state)
        assertEquals(rewound, model.songTimeAt(resumeAt + 5 * MS))

        val second = FakeOutput(audioStartNanos = resumeAt + 30 * MS, timestampsFromNanos = resumeAt + 60 * MS)
        runPolls(model, second, resumeAt + 500 * MS)
        assertEquals(State.ADVANCING, model.state)
        assertNear(second.truthUs(rewound, resumeAt + 600 * MS), model.songTimeAt(resumeAt + 600 * MS), 50)
    }

    private fun assertNear(expected: Long, actual: Long, toleranceUs: Long) {
        assertTrue("expected $expected ± $toleranceUs but was $actual", abs(expected - actual) <= toleranceUs)
    }
}
