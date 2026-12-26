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
        .target(
            name: "COpus",
            cSettings: [
                .define("OPUS_BUILD"), .define("VAR_ARRAYS"), .define("HAVE_LRINTF"), .define("HAVE_LRINT"),
                .define("PACKAGE_VERSION", to: "\"1.6.1\""), .headerSearchPath("celt"), .headerSearchPath("silk"), .headerSearchPath("."),
                .unsafeFlags(["-w", "-O2"]),
            ]),
        .target(name: "CVorbis", cSettings: [.headerSearchPath("lib"), .unsafeFlags(["-w", "-O2"])]),
        .target(name: "RubatoAudio", dependencies: ["RubatoCore", "COpus", "CVorbis"]),
        .testTarget(name: "RubatoAudioTests", dependencies: ["RubatoAudio", "RubatoCore"], exclude: ["Fixtures"]),
    ]
)
