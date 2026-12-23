// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "RubatoModels",
    platforms: [.iOS(.v15), .macOS(.v14)],
    products: [.library(name: "RubatoModels", targets: ["RubatoModels"])],
    dependencies: [
        .package(path: "../RubatoCore"),
        .package(path: "../RubatoGenerator"),
    ],
    targets: [
        .target(
            name: "RubatoModels",
            dependencies: ["RubatoCore", "RubatoGenerator"],
            resources: [.copy("Resources/BasicPitch.mlmodelc"), .copy("Resources/YAMNet.mlmodelc")]
        ),
        .testTarget(
            name: "RubatoModelsTests",
            dependencies: ["RubatoModels"],
            resources: [.copy("Fixtures")]
        ),
    ]
)
