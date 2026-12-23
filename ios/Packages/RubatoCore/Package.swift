// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "RubatoCore",
    platforms: [.iOS(.v15), .macOS(.v14)],
    products: [.library(name: "RubatoCore", targets: ["RubatoCore"])],
    targets: [
        .target(name: "RubatoCore", dependencies: []),
        .testTarget(name: "RubatoCoreTests", dependencies: ["RubatoCore"]),
    ]
)
