// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "RubatoRender",
    platforms: [.iOS(.v15), .macOS(.v14)],
    products: [.library(name: "RubatoRender", targets: ["RubatoRender"])],
    dependencies: [
        .package(path: "../RubatoCore"),
        .package(path: "../RubatoEditing"),
    ],
    targets: [
        .target(name: "RubatoRender", dependencies: ["RubatoCore", "RubatoEditing"]),
        .testTarget(name: "RubatoRenderTests", dependencies: ["RubatoRender"]),
    ]
)
