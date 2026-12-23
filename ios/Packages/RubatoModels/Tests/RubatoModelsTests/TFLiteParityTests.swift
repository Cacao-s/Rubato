import CoreML
import RubatoGenerator
import Testing

@testable import RubatoModels

@Suite(.serialized)
struct TFLiteParityTests {
    @Test(arguments: ModelAnalyzerTests.units)
    func basicPitchMatchesTFLite(computeUnits: MLComputeUnits) throws {
        let model = try CoreMLModel(
            resource: BasicPitchRunner.asset, input: "input_2", shape: [1, BasicPitchFrames.windowSamples, 1],
            computeUnits: computeUnits)
        try model.run(Fixture.chirp(BasicPitchFrames.windowSamples))
        #expect(largestDifference(try model.output("Identity_1"), try Fixture.floats("chirp-note")) < 1e-4)
        #expect(largestDifference(try model.output("Identity_2"), try Fixture.floats("chirp-onset")) < 1e-4)
    }

    @Test(arguments: ModelAnalyzerTests.units)
    func yamnetMatchesTFLite(computeUnits: MLComputeUnits) throws {
        let model = try CoreMLModel(
            resource: YamnetRunner.asset, input: "waveform", shape: [YamnetVoice.windowSamples], computeUnits: computeUnits)
        try model.run(Fixture.chirp(YamnetVoice.windowSamples))
        let oneLogitStep: Float = 0.09
        #expect(largestDifference(try model.output("scores"), try Fixture.floats("chirp-scores")) < oneLogitStep)
    }
}
