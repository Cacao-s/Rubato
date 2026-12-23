import Testing

@testable import RubatoCore

@Suite struct CalibrationTrackTests {
    @Test func beatsStartAtOneSecondAndFollowBpm() {
        #expect(CalibrationTrack.beatTimeUs(0) == 1_000_000)
        #expect(CalibrationTrack.beatTimeUs(1) == 1_000_000 + CalibrationParams.beatIntervalUs)
        #expect(CalibrationTrack.beatTimesMs.count == CalibrationTrack.beatCount)
        #expect(close(CalibrationTrack.beatTimesMs[0], 1000.0, 1e-9))
    }

    @Test func rendersSoundOnBeatsAndSilenceElsewhere() {
        let rate = 48_000
        let pcm = CalibrationTrack.render(sampleRate: rate)
        #expect(pcm.count == Int(CalibrationTrack.lengthUs * Int64(rate) / 1_000_000) * 2)
        for beat in 0..<CalibrationTrack.beatCount {
            let start = Int(CalibrationTrack.beatTimeUs(beat) * Int64(rate) / 1_000_000) * 2
            var peak = 0
            for i in start..<(start + 400) { peak = max(peak, abs(Int(pcm[i]))) }
            #expect(peak > 1000, "beat \(beat) is silent")
        }
        #expect(pcm[0..<Int(Double(rate * 2) * 0.9)].allSatisfy { $0 == 0 })
    }

    @Test func oneCalibrationFinishesInAboutTenSeconds() {
        let tapSeconds = Double(CalibrationParams.tapCount) * Double(CalibrationParams.beatIntervalUs) / 1_000_000.0
        #expect(tapSeconds < 10)
    }
}

@Suite struct LatencyEstimatorTests {
    private func success(_ taps: [Double]) -> Int? {
        let result = estimateOffset(taps)
        guard case .success(let offsetMs, _) = result else {
            Issue.record("expected success but was \(result)")
            return nil
        }
        return offsetMs
    }

    private let warmup = Array(repeating: 0.0, count: 4)

    @Test func firstFourTapsDoNotCountAndTheRestTakeTheMedian() {
        let taps = [900.0, -500.0, 300.0, 700.0] + [170.0, 180.0, 175.0, 190.0, 185.0, 176.0, 182.0, 178.0]
        #expect(success(taps) == 179)
    }

    @Test func outliersAreDropped() {
        #expect(success(warmup + [100.0, 105.0, 95.0, 100.0, 102.0, 98.0, 100.0, 400.0]) == 100)
    }

    @Test func tooScatteredAsksToRetry() {
        let taps = warmup + [90.0, -90.0, 85.0, -85.0, 90.0, -90.0, 80.0, -80.0]
        #expect(estimateOffset(taps) == .tooScattered)
    }

    @Test func notEnoughTaps() {
        #expect(estimateOffset(Array(repeating: 100.0, count: 8)) == .notEnoughTaps)
        #expect(estimateOffset([]) == .notEnoughTaps)
    }

    @Test func resultIsClamped() {
        #expect(success(Array(repeating: 950.0, count: 12)) == 800)
        #expect(clampOffset(-500) == -200)
        #expect(clampOffset(2000) == 800)
    }

    @Test func manualStepIsFiveMsAndStaysInRange() {
        #expect(stepOffset(180, steps: 1) == 185)
        #expect(stepOffset(180, steps: -2) == 170)
        #expect(stepOffset(795, steps: 3) == 800)
        #expect(stepOffset(-195, steps: -3) == -200)
    }

    @Test func tapsMatchNearestBeatAndDoubleTapKeepsTheCloser() {
        let beats = [1000.0, 1545.0, 2090.0]
        let taps = [1020.0, 1530.0, 1540.0, 2300.0, 5000.0]
        #expect(matchTapsToBeats(taps, beats) == [20.0, -5.0, 210.0])
    }

    @Test func noBeatsNoResult() {
        #expect(matchTapsToBeats([1.0], []).isEmpty)
    }
}

@Suite struct CalibrationTableTests {
    private let buds = OutputDevice(kind: .bluetooth, name: "Buds X")
    private let speaker = OutputDevice(kind: .speaker, name: "")

    @Test func uncalibratedUsesTheKindDefault() {
        let table = CalibrationTable()
        #expect(table.offsetFor(buds) == DefaultLatency.forKind(.bluetooth))
        #expect(table.offsetFor(speaker) == DefaultLatency.forKind(.speaker))
        #expect(!table.isCalibrated(buds))
    }

    @Test func oneEntryPerDeviceAndSameDeviceOverwrites() {
        let table = CalibrationTable()
            .put(buds, offsetMs: 182, by: CalibrationEntry.byTap, atMillis: 1)
            .put(speaker, offsetMs: 24, by: CalibrationEntry.byTap, atMillis: 2)
            .put(buds, offsetMs: 176, by: CalibrationEntry.byManual, atMillis: 3)
        #expect(table.entries.count == 2)
        #expect(table.offsetFor(buds) == 176)
        #expect(table.offsetFor(speaker) == 24)
        #expect(table.entryFor(buds)?.by == CalibrationEntry.byManual)
        #expect(
            table.offsetFor(OutputDevice(kind: .bluetooth, name: "Other Buds"))
                == DefaultLatency.forKind(.bluetooth))
    }

    @Test func jsonRoundTrip() {
        let table = CalibrationTable().put(
            buds, offsetMs: 182, by: CalibrationEntry.byTap, atMillis: 1_766_313_000_000)
        #expect(
            table.toJson() == #"[{"type":"bluetooth","name":"Buds X","offsetMs":182,"by":"tap","at":1766313000000}]"#)
        #expect(CalibrationTable.fromJson(table.toJson()).entries == table.entries)
    }

    @Test func unreadableOrOutOfRangeIsIgnored() {
        #expect(CalibrationTable.fromJson("not json").entries.isEmpty)
        #expect(CalibrationTable.fromJson(nil).entries.isEmpty)
        let outOfRange =
            #"[{"type":"bluetooth","name":"A","offsetMs":5000,"by":"tap","at":1},{"type":"bluetooth","name":"B","offsetMs":10,"by":"tap","at":1,"extra":1}]"#
        #expect(CalibrationTable.fromJson(outOfRange).entries.map(\.name) == ["B"])
    }

    @Test func writtenValueIsClamped() {
        let table = CalibrationTable().put(buds, offsetMs: 9999, by: CalibrationEntry.byManual, atMillis: 1)
        #expect(table.offsetFor(buds) == 800)
    }
}
