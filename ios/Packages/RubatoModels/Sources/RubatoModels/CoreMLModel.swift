import CoreML
import Foundation
import os

enum CoreMLModelError: Error, CustomStringConvertible {
    case missingResource(String)
    case missingOutput(String)

    var description: String {
        switch self {
        case .missingResource(let name): "no compiled model named \(name)"
        case .missingOutput(let name): "no output named \(name)"
        }
    }
}

final class CoreMLModel {
    private static let logger = Logger(subsystem: "com.zeyanlin.rubato", category: "CoreMLModel")

    private let url: URL
    private let inputName: String
    private let shape: [Int]
    private var computeUnits: MLComputeUnits
    private var model: MLModel
    private var outputs: (any MLFeatureProvider)?

    init(resource: String, input name: String, shape: [Int], computeUnits: MLComputeUnits) throws {
        guard let url = Bundle.module.url(forResource: resource, withExtension: "mlmodelc") else {
            throw CoreMLModelError.missingResource(resource)
        }
        self.url = url
        inputName = name
        self.shape = shape
        do {
            model = try Self.load(url, computeUnits)
            self.computeUnits = computeUnits
        } catch where computeUnits != .cpuOnly {
            Self.logger.warning("\(resource, privacy: .public) falls back to the CPU: \(error, privacy: .public)")
            model = try Self.load(url, .cpuOnly)
            self.computeUnits = .cpuOnly
        }
    }

    func run(_ values: [Float]) throws {
        let input = MLMultiArray(MLShapedArray<Float>(scalars: values, shape: shape))
        let features = try MLDictionaryFeatureProvider(dictionary: [inputName: input])
        do {
            outputs = try model.prediction(from: features)
        } catch where computeUnits != .cpuOnly {
            Self.logger.warning("prediction falls back to the CPU: \(error, privacy: .public)")
            model = try Self.load(url, .cpuOnly)
            computeUnits = .cpuOnly
            outputs = try model.prediction(from: features)
        }
    }

    func output(_ name: String) throws -> [Float] {
        guard let array = outputs?.featureValue(for: name)?.multiArrayValue else {
            throw CoreMLModelError.missingOutput(name)
        }
        return MLShapedArray<Float>(array).scalars
    }

    private static func load(_ url: URL, _ computeUnits: MLComputeUnits) throws -> MLModel {
        let configuration = MLModelConfiguration()
        configuration.computeUnits = computeUnits
        return try MLModel(contentsOf: url, configuration: configuration)
    }
}
