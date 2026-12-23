import Testing

@testable import RubatoCore

private let sr = 48_000
private let ms: Int64 = 1_000_000
private let sec: Int64 = 1_000_000_000
private let t0 = 5 * sec

private final class FakeOutput {
    let audioStartNanos: Int64
    let timestampsFromNanos: Int64
    let startFrame: Int64
    var shiftNanos: Int64
    let jitterNanos: Int64
    var random = SeededRandom(1)

    init(
        audioStartNanos: Int64 = t0 + 30 * ms, timestampsFromNanos: Int64 = t0 + 60 * ms, startFrame: Int64 = 0,
        shiftNanos: Int64 = 0, jitterNanos: Int64 = 0
    ) {
        self.audioStartNanos = audioStartNanos
        self.timestampsFromNanos = timestampsFromNanos
        self.startFrame = startFrame
        self.shiftNanos = shiftNanos
        self.jitterNanos = jitterNanos
    }

    func presentedFrames(_ n: Int64) -> Int64 {
        let t = n - audioStartNanos - shiftNanos
        return t <= 0 ? 0 : t * Int64(sr) / sec
    }

    func truthUs(_ base: Int64, _ n: Int64) -> Int64 { base + framesToUs(presentedFrames(n), sr) }

    func timestamp(_ now: Int64) -> AudioClockModel.Timestamp? {
        if now < timestampsFromNanos { return nil }
        let at = now - 2 * ms
        let reported = at + (jitterNanos == 0 ? 0 : Int64.random(in: -jitterNanos...jitterNanos, using: &random))
        return AudioClockModel.Timestamp(
            framePosition: (startFrame + presentedFrames(at)) & 0xFFFF_FFFF, nanoTime: reported)
    }

    func head(_ now: Int64) -> Int64 { presentedFrames(now + 20 * ms) & 0xFFFF_FFFF }
}

@Suite struct AudioClockModelTests {
    private let base: Int64 = 10_000_000

    private func runPolls(
        _ model: AudioClockModel, _ output: FakeOutput, _ until: Int64, withTimestamps: Bool = true
    ) {
        while model.nextPollAtNanos <= until {
            let now = model.nextPollAtNanos
            model.onPoll(
                nowNanos: now, timestamp: withTimestamps ? output.timestamp(now) : nil, headPosition: output.head(now))
        }
    }

    private func poll(_ model: AudioClockModel, _ output: FakeOutput, _ n: Int64) {
        model.onPoll(nowNanos: n, timestamp: output.timestamp(n), headPosition: output.head(n))
    }

    private func stamp(_ frame: Int64, _ nanos: Int64) -> AudioClockModel.Timestamp {
        AudioClockModel.Timestamp(framePosition: frame, nanoTime: nanos)
    }

    private func assertNear(
        _ expected: Int64, _ actual: Int64, _ tolerance: Int64, sourceLocation: SourceLocation = #_sourceLocation
    ) {
        #expect(
            abs(expected - actual) <= tolerance, "expected \(expected) ± \(tolerance) but was \(actual)",
            sourceLocation: sourceLocation)
    }

    @Test func staysFrozenUntilTimestampsAdvance() {
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput()
        model.start(baseSongUs: base, nowNanos: t0)
        runPolls(model, output, t0 + 50 * ms)
        #expect(model.state == .initializing)
        #expect(model.songTimeAt(t0 + 40 * ms) == base)
        #expect(model.songTimeAt(t0 + 10 * sec) == base)
    }

    @Test func locksOntoStableTimestampsAndPollsEvery10Seconds() {
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput()
        model.start(baseSongUs: base, nowNanos: t0)
        #expect(model.nextPollAtNanos == t0)

        runPolls(model, output, t0 + 200 * ms)
        #expect(model.state == .advancing)
        #expect(model.snapshot.running)
        let lastPoll = model.nextPollAtNanos - 10 * sec
        #expect((t0 + 60 * ms...t0 + 100 * ms).contains(lastPoll), "polled every 10 ms until locked")

        for n in stride(from: t0 + 200 * ms, through: t0 + 30 * sec, by: Int(7 * ms)) {
            runPolls(model, output, n)
            assertNear(output.truthUs(base, n), model.songTimeAt(n), 50)
        }
    }

    @Test func jitteryTimestampsStaySmoothAndClose() {
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput(jitterNanos: 2 * ms)
        model.start(baseSongUs: base, nowNanos: t0)
        runPolls(model, output, t0 + 300 * ms)
        #expect(model.state == .advancing)

        var previous = model.songTimeAt(t0 + 300 * ms)
        var nextExtraPoll = t0 + 300 * ms
        var worstStep: Int64 = 0
        var bestStep = Int64.max
        var worstError: Int64 = 0
        for n in stride(from: t0 + 301 * ms, through: t0 + 20 * sec, by: Int(ms)) {
            if n >= nextExtraPoll {
                poll(model, output, n)
                nextExtraPoll = n + 100 * ms
            }
            let now = model.songTimeAt(n)
            worstError = max(worstError, abs(output.truthUs(base, n) - now))
            worstStep = max(worstStep, now - previous)
            bestStep = min(bestStep, now - previous)
            previous = now
        }
        #expect(worstError <= 2_100)
        #expect(bestStep >= 0, "never goes backwards")
        #expect(worstStep <= 1_000 + 20, "no visible jump")
    }

    @Test func unwrapsFramePositionAcross32Bits() {
        let startFrame = (Int64(1) << 32) - Int64(sr / 2)
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput(startFrame: startFrame)
        model.start(baseSongUs: base, nowNanos: t0, startFrame: startFrame)
        for n in stride(from: t0 + 200 * ms, through: t0 + 3 * sec, by: Int(10 * ms)) {
            poll(model, output, n)
            #expect(model.state == .advancing || n < t0 + 300 * ms)
        }
        let n = t0 + 3 * sec
        assertNear(output.truthUs(base, n), model.songTimeAt(n), 50)
    }

    @Test func smallErrorIsCorrectedAt10MsPerSecond() {
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput()
        model.start(baseSongUs: base, nowNanos: t0)
        runPolls(model, output, t0 + 2 * sec)
        #expect(model.state == .advancing)

        let t = t0 + 2 * sec
        let before = model.songTimeAt(t)
        output.shiftNanos = 20 * ms
        poll(model, output, t)

        assertNear(before, model.songTimeAt(t), 30)
        assertNear(20_000, model.songTimeAt(t) - output.truthUs(base, t), 30)
        assertNear(10_000, model.songTimeAt(t + sec) - output.truthUs(base, t + sec), 30)
        assertNear(5_000, model.songTimeAt(t + 1_500 * ms) - output.truthUs(base, t + 1_500 * ms), 30)
        assertNear(0, model.songTimeAt(t + 2 * sec) - output.truthUs(base, t + 2 * sec), 30)
        assertNear(0, model.songTimeAt(t + 5 * sec) - output.truthUs(base, t + 5 * sec), 30)
    }

    @Test func errorOf30MsOrMoreSnapsImmediately() {
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput()
        model.start(baseSongUs: base, nowNanos: t0)
        runPolls(model, output, t0 + 2 * sec)

        let t = t0 + 2 * sec
        output.shiftNanos = 30 * ms
        poll(model, output, t)
        assertNear(output.truthUs(base, t), model.songTimeAt(t), 30)
        assertNear(output.truthUs(base, t + 10 * ms), model.songTimeAt(t + 10 * ms), 30)
    }

    @Test func fallsBackToHeadPositionWithoutTimestamps() {
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput()
        model.start(baseSongUs: base, nowNanos: t0)

        runPolls(model, output, t0 + 400 * ms, withTimestamps: false)
        #expect(model.state == .initializing)
        #expect(model.songTimeAt(t0 + 400 * ms) == base)

        runPolls(model, output, t0 + 600 * ms, withTimestamps: false)
        #expect(model.state == .noTimestamp)
        #expect(model.snapshot.running)
        #expect(model.nextPollAtNanos - (t0 + 510 * ms) == 10 * sec)
        let n = t0 + 5 * sec
        assertNear(output.truthUs(base, n) + 20_000, model.songTimeAt(n), 300)
    }

    @Test func timestampsFromBeforeRestartAreIgnored() {
        let model = AudioClockModel(sampleRate: sr)
        model.start(baseSongUs: base, nowNanos: t0)
        model.onPoll(nowNanos: t0 + 10 * ms, timestamp: stamp(48_000, t0 - 50 * ms), headPosition: 0)
        #expect(model.state == .initializing)
        model.onPoll(nowNanos: t0 + 20 * ms, timestamp: stamp(480, t0 + 15 * ms), headPosition: 960)
        #expect(model.state == .timestamp)
    }

    @Test func timestampFarFromHeadPositionIsRejected() {
        let model = AudioClockModel(sampleRate: sr)
        model.start(baseSongUs: base, nowNanos: t0)
        model.onPoll(nowNanos: t0 + 10 * ms, timestamp: stamp(10 * Int64(sr), t0 + 8 * ms), headPosition: 480)
        #expect(model.state == .error)
        #expect(model.nextPollAtNanos - (t0 + 10 * ms) == 500 * ms)
        #expect(model.songTimeAt(t0 + 10 * ms) == base + 10_000)

        model.onPoll(nowNanos: t0 + 510 * ms, timestamp: stamp(23_040, t0 + 508 * ms), headPosition: 24_000)
        #expect(model.state == .initializing)
        model.onPoll(nowNanos: t0 + 520 * ms, timestamp: stamp(23_520, t0 + 518 * ms), headPosition: 24_480)
        #expect(model.state == .timestamp)
        model.onPoll(nowNanos: t0 + 530 * ms, timestamp: stamp(24_000, t0 + 528 * ms), headPosition: 24_960)
        #expect(model.state == .advancing)
        #expect(
            model.songTimeAt(t0 + 530 * ms) - model.snapshot.correctionAt(t0 + 530 * ms) == base + 500_000 + 2_000)
    }

    @Test func timestampAheadOfElapsedTimeIsRejected() {
        let model = AudioClockModel(sampleRate: sr)
        model.start(baseSongUs: base, nowNanos: t0)
        model.onPoll(nowNanos: t0 + 300 * ms, timestamp: stamp(2 * Int64(sr), t0 + 298 * ms), headPosition: 15_360)
        #expect(model.state == .error)
        #expect(model.songTimeAt(t0 + 300 * ms) == base + 320_000)
    }

    @Test func pauseFreezesAtCurrentPositionAndStopsPolling() {
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput()
        model.start(baseSongUs: base, nowNanos: t0)
        runPolls(model, output, t0 + sec)
        let t = t0 + sec + 3 * ms
        let heard = model.songTimeAt(t)
        model.pause(nowNanos: t)
        #expect(model.state == .idle)
        #expect(model.nextPollAtNanos == Int64.max)
        #expect(model.songTimeAt(t + 10 * sec) == heard)
    }

    @Test func restartFromNewPositionFreezesThereUntilLocked() {
        let model = AudioClockModel(sampleRate: sr)
        let output = FakeOutput()
        model.start(baseSongUs: base, nowNanos: t0)
        runPolls(model, output, t0 + sec)

        let resumeAt = t0 + 2 * sec
        let rewound: Int64 = 3_000_000
        model.start(baseSongUs: rewound, nowNanos: resumeAt)
        #expect(model.state == .initializing)
        #expect(model.songTimeAt(resumeAt + 5 * ms) == rewound)

        let second = FakeOutput(audioStartNanos: resumeAt + 30 * ms, timestampsFromNanos: resumeAt + 60 * ms)
        runPolls(model, second, resumeAt + 500 * ms)
        #expect(model.state == .advancing)
        assertNear(second.truthUs(rewound, resumeAt + 600 * ms), model.songTimeAt(resumeAt + 600 * ms), 50)
    }
}
