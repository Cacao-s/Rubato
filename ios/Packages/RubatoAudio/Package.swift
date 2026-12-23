// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "RubatoAudio",
    platforms: [.iOS(.v15), .macOS(.v14)],
    products: [.library(name: "RubatoAudio", targets: ["RubatoAudio"])],
    dependencies: [
        .package(path: "../RubatoCore"),
    ],
    targets: [
        .target(name: "RubatoAudio", dependencies: ["RubatoCore"]),
        .testTarget(name: "RubatoAudioTests", dependencies: ["RubatoAudio", "RubatoCore"], exclude: ["Fixtures"]),
    ]
)
