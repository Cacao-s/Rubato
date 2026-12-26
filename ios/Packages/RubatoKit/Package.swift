// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "RubatoKit",
    platforms: [.iOS(.v15), .macOS(.v14)],
    products: [.library(name: "RubatoKit", targets: ["RubatoKit"])],
    dependencies: [
        .package(path: "../RubatoCore"),
        .package(path: "../RubatoGenerator"),
        .package(path: "../RubatoEditing"),
        .package(path: "../RubatoModels"),
        .package(path: "../RubatoAudio"),
        .package(path: "../RubatoRender"),
        .package(url: "https://github.com/groue/GRDB.swift", exact: "7.12.1"),
    ],
    targets: [
        .target(
            name: "RubatoKit",
            dependencies: [
                "RubatoCore", "RubatoGenerator", "RubatoEditing", "RubatoModels", "RubatoAudio", "RubatoRender",
                .product(name: "GRDB", package: "GRDB.swift"),
            ],
            resources: [.copy("Resources/strings.json"), .copy("Resources/001_init.sql"), .copy("Resources/002_phase2.sql")]
        ),
        .testTarget(name: "RubatoKitTests", dependencies: ["RubatoKit"]),
    ]
)
