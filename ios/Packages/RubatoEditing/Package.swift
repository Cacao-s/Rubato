// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "RubatoEditing",
    platforms: [.iOS(.v15), .macOS(.v14)],
    products: [.library(name: "RubatoEditing", targets: ["RubatoEditing"])],
    dependencies: [
        .package(path: "../RubatoCore"),
        .package(path: "../RubatoGenerator"),
    ],
    targets: [
        .target(name: "RubatoEditing", dependencies: ["RubatoCore", "RubatoGenerator"]),
        .testTarget(name: "RubatoEditingTests", dependencies: ["RubatoEditing"]),
    ]
)
