import CoreML
import RubatoGenerator

struct BasicPitchRunner {
    static let asset = "BasicPitch"

    private let model: CoreMLModel

    init(asset: String = asset, computeUnits: MLComputeUnits) throws {
        model = try CoreMLModel(
            resource: asset, input: "input_2", shape: [1, BasicPitchFrames.windowSamples, 1], computeUnits: computeUnits)
    }

    func run(_ audio: [Float], onWindow: (_ done: Int, _ total: Int) throws -> Void) throws -> NoteActivations {
        var stitcher = BasicPitchStitcher(audioLength: audio.count)
        var window = [Float](repeating: 0, count: BasicPitchFrames.windowSamples)
        for w in 0..<stitcher.windowCount {
            try autoreleasepool {
                BasicPitchFrames.fillWindow(audio, index: w, dest: &window)
                try model.run(window)
                stitcher.put(window: w, note: try model.output("Identity_1"), onset: try model.output("Identity_2"))
            }
            try onWindow(w + 1, stitcher.windowCount)
        }
        return stitcher.result()
    }
}

struct YamnetRunner {
    static let asset = "YAMNet"

    private let model: CoreMLModel

    init(asset: String = asset, computeUnits: MLComputeUnits) throws {
        model = try CoreMLModel(
            resource: asset, input: "waveform", shape: [YamnetVoice.windowSamples], computeUnits: computeUnits)
    }

    func run(_ audio16k: [Float], onWindow: (_ done: Int, _ total: Int) throws -> Void) throws -> [Float] {
        let count = YamnetVoice.windowCount(audio16k.count)
        var scores = [Float](repeating: 0, count: count)
        var window = [Float](repeating: 0, count: YamnetVoice.windowSamples)
        for w in 0..<count {
            try autoreleasepool {
                YamnetVoice.fillWindow(audio16k, index: w, dest: &window)
                try model.run(window)
                scores[w] = YamnetVoice.vocalScore(try model.output("scores"))
            }
            try onWindow(w + 1, count)
        }
        return scores
    }
}
