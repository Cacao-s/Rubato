// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "RubatoGenerator",
    platforms: [.iOS(.v15), .macOS(.v14)],
    products: [.library(name: "RubatoGenerator", targets: ["RubatoGenerator"])],
    dependencies: [
        .package(path: "../RubatoCore"),
    ],
    targets: [
        .target(name: "RubatoGenerator", dependencies: ["RubatoCore"]),
        .testTarget(name: "RubatoGeneratorTests", dependencies: ["RubatoGenerator"]),
    ]
)
