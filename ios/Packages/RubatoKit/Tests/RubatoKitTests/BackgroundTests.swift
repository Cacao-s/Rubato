import CoreGraphics
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers

@testable import RubatoKit

/// Left half red, right half blue; `orientation` 3 is a photo taken upside down.
private func photo(width: Int, height: Int, orientation: Int = 1, type: UTType = .png) -> Data {
    let context = CGContext(
        data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!,
        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    context.setFillColor(CGColor(srgbRed: 1, green: 0, blue: 0, alpha: 1))
    context.fill(CGRect(x: 0, y: 0, width: width / 2, height: height))
    context.setFillColor(CGColor(srgbRed: 0, green: 0, blue: 1, alpha: 1))
    context.fill(CGRect(x: width / 2, y: 0, width: width - width / 2, height: height))
    let data = NSMutableData()
    let target = CGImageDestinationCreateWithData(data, type.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(target, context.makeImage()!, [kCGImagePropertyOrientation: orientation] as CFDictionary)
    CGImageDestinationFinalize(target)
    return data as Data
}

private func color(_ image: CGImage, _ x: Double, _ y: Double) -> [Int] {
    var pixel = [UInt8](repeating: 0, count: 4)
    let context = CGContext(
        data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpace(name: CGColorSpace.sRGB)!,
        bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
    context.draw(image, in: CGRect(x: -x * Double(image.width), y: -y * Double(image.height), width: Double(image.width), height: Double(image.height)))
    return pixel.prefix(3).map(Int.init)
}

struct PictureCodecTests {
    @Test func aPhotoIsStoredUprightAndNoLargerThanNeeded() throws {
        let jpeg = try #require(PictureCodec.stored(photo(width: 5120, height: 1440, orientation: 3, type: .jpeg)))
        let image = try #require(PictureCodec.image(jpeg, maxEdge: 10_000))
        #expect(image.width == 2560 && image.height == 720)
        let left = color(image, 0.2, 0.5)
        #expect(left[2] > 200 && left[0] < 60)
    }

    @Test func somethingElseIsNotAPicture() {
        #expect(PictureCodec.stored(Data("not a picture".utf8)) == nil)
        #expect(PictureCodec.stored(Data()) == nil)
    }

    @Test func blurSmoothsTheMiddleAndKeepsTheEdges() throws {
        let image = try #require(PictureCodec.image(photo(width: 1600, height: 900), maxEdge: 1600))
        #expect(PictureCodec.blurred(image, percent: 0) === image)
        let blurred = try #require(PictureCodec.blurred(image, percent: 100))
        #expect(abs(Double(blurred.width) / Double(blurred.height) - 16.0 / 9) < 0.05)
        let middle = color(blurred, 0.5, 0.5)
        #expect(abs(middle[0] - middle[2]) < 40 && middle[0] > 80)
        let edge = color(blurred, 0.01, 0.01)
        #expect(edge[0] > 240 && edge[2] < 15)
    }
}

@MainActor
struct BackgroundModelTests {
    @Test func theChosenPictureIsUsedInEveryGameUntilItIsSwitchedOff() async throws {
        let app = try await Harness()
        let model = app.model!
        let game = try await app.createGame("Song")
        await model.background.choose(photo(width: 1600, height: 900))
        #expect(!model.background.failed && model.background.preview != nil)
        #expect(model.settingsState.game.background.on)

        model.settingsState.setBackground { $0.dim = 30 }
        model.openPrepare(game.id)
        try await waitUntil("playing") { model.screen == .play }
        #expect(model.background.picture?.dim == 0.3)

        model.exitPlay()
        model.go(.games)
        #expect(model.background.picture == nil)
        model.settingsState.setBackground { $0.on = false }
        model.openPrepare(game.id)
        try await waitUntil("playing again") { model.screen == .play }
        #expect(model.background.picture == nil)
    }

    @Test func theSettingsSurviveARestartAndTheTrialShowsThePictureToo() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        await app.model.background.choose(photo(width: 800, height: 600))
        try await app.launch()
        app.model.openEditor(game.id)
        try await waitUntil("editor") { app.model.screen == .edit }
        #expect(app.model.background.picture != nil)
    }

    @Test func aBrokenFileKeepsTheOldPicture() async throws {
        let app = try await Harness()
        let background = app.model.background
        await background.choose(photo(width: 800, height: 600))
        await background.choose(Data([1, 2, 3]))
        #expect(background.failed && background.preview != nil)
        await background.choose(nil)
        #expect(background.failed)
        await background.remove()
        #expect(!background.failed && background.preview == nil && !app.model.settingsState.game.background.on)
        await background.loadPreview()
        #expect(background.loaded && background.preview == nil)
    }
}
