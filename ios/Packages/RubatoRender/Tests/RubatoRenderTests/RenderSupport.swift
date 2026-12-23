import CoreGraphics
import Foundation
import ImageIO
import RubatoCore
import SwiftUI
import UniformTypeIdentifiers

@testable import RubatoRender

enum Assets {
    static let main = URL(filePath: #filePath)
        .deletingLastPathComponent().appending(path: "../../../../../android/app/src/main").standardizedFileURL

    static func font(_ theme: ThemeColors) -> ThemeFont? {
        ThemeFont(url: main.appending(path: "res/font/\(theme.fontFile)"))
    }

    static func background(_ theme: ThemeColors) -> CGImage? {
        guard let file = theme.backgroundFile,
            let source = CGImageSourceCreateWithURL(main.appending(path: "assets/\(file)") as CFURL, nil)
        else { return nil }
        return CGImageSourceCreateImageAtIndex(source, 0, nil)
    }
}

struct Device {
    let name: String
    let width: Int
    let height: Int
    let scale: CGFloat

    static let phone = Device(name: "phone", width: 874, height: 393, scale: 3)
    static let tablet = Device(name: "tablet", width: 1024, height: 768, scale: 2)
    static let store = Device(name: "store", width: 1920, height: 1080, scale: 1)
    static let editorPhone = Device(name: "phone", width: 420, height: 260, scale: 3)
    static let editorStore = Device(name: "store", width: 867, height: 624, scale: 1)

    var layout: PlayLayout { .fit(surfaceWidth: width, surfaceHeight: height) }
}

struct Pixels {
    let image: CGImage
    private let bytes: [UInt8]

    init(_ image: CGImage) {
        self.image = image
        var bytes = [UInt8](repeating: 0, count: image.width * image.height * 4)
        bytes.withUnsafeMutableBytes {
            CGContext(
                data: $0.baseAddress, width: image.width, height: image.height, bitsPerComponent: 8, bytesPerRow: image.width * 4,
                space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            )?.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
        }
        self.bytes = bytes
    }

    func rgb(_ x: Int, _ y: Int) -> SIMD3<Double> {
        let i = (y * image.width + x) * 4
        return SIMD3(Double(bytes[i]), Double(bytes[i + 1]), Double(bytes[i + 2]))
    }

    func isClose(_ x: Int, _ y: Int, to color: ThemeColor, within limit: Double = 12) -> Bool {
        let wanted = SIMD3(Double((color.argb >> 16) & 0xFF), Double((color.argb >> 8) & 0xFF), Double(color.argb & 0xFF))
        let gap = rgb(x, y) - wanted
        return max(abs(gap.x), abs(gap.y), abs(gap.z)) <= limit
    }

    func luminance(_ x: Int, _ y: Int) -> Double {
        (rgb(x, y) * SIMD3(0.2126, 0.7152, 0.0722)).sum()
    }
}

@MainActor
enum Snapshot {
    static let folder = URL(filePath: "/private/tmp/rubato-render")

    static func render(_ device: Device, save name: String? = nil, _ draw: @escaping (inout GraphicsContext, PlayLayout) -> Void) throws -> Pixels {
        let layout = device.layout
        let canvas = Canvas(opaque: true) { context, _ in draw(&context, layout) }
            .frame(width: CGFloat(device.width), height: CGFloat(device.height))
        let renderer = ImageRenderer(content: canvas)
        renderer.scale = device.scale
        renderer.isOpaque = true
        guard let image = renderer.cgImage else { throw CocoaError(.fileWriteUnknown) }
        if let name { try write(image, name) }
        return Pixels(image)
    }

    static func write(_ image: CGImage, _ name: String) throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let url = folder.appending(path: "\(name).png")
        guard let destination = CGImageDestinationCreateWithURL(url as CFURL, UTType.png.identifier as CFString, 1, nil) else {
            throw CocoaError(.fileWriteUnknown)
        }
        CGImageDestinationAddImage(destination, image, nil)
        guard CGImageDestinationFinalize(destination) else { throw CocoaError(.fileWriteUnknown) }
    }
}
