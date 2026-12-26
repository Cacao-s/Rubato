import CoreGraphics
import CoreImage
import Foundation
import ImageIO
import RubatoRender
import UniformTypeIdentifiers

/// Turns a photo into the stored background picture, and that into what the play screen draws.
enum PictureCodec {
    static let storedMaxEdge = 2560
    static let previewMaxEdge = 960
    private static let quality = 0.85
    private static let blurredSigma = 4.0
    private static let space = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()

    /// An upright sRGB JPEG, or nil when `photo` is not a picture.
    static func stored(_ photo: Data) -> Data? {
        guard let image = image(photo, maxEdge: storedMaxEdge), let flat = redrawn(image, width: image.width, height: image.height) else { return nil }
        let data = NSMutableData()
        guard let target = CGImageDestinationCreateWithData(data, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(target, flat, [kCGImageDestinationLossyCompressionQuality: quality] as CFDictionary)
        return CGImageDestinationFinalize(target) ? data as Data : nil
    }

    static func image(_ data: Data, maxEdge: Int) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxEdge, kCGImageSourceShouldCacheImmediately: true,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    /// A blurred picture has no fine detail, so it comes back smaller.
    static func blurred(_ image: CGImage, percent: Int) -> CGImage? {
        let visibleWidth = min(Double(image.width), Double(image.height) * 16 / 9)
        let sigma = Double(percent) / 100 * PlayPicture.maxBlur * visibleWidth
        if sigma < 0.5 { return image }
        let shrink = min(1, blurredSigma / sigma)
        let width = max(1, Int(Double(image.width) * shrink))
        let height = max(1, Int(Double(image.height) * shrink))
        guard let small = redrawn(image, width: width, height: height) else { return nil }
        let input = CIImage(cgImage: small)
        let output = input.clampedToExtent().applyingGaussianBlur(sigma: sigma * shrink).cropped(to: input.extent)
        return CIContext(options: [.workingColorSpace: NSNull(), .cacheIntermediates: false])
            .createCGImage(output, from: input.extent, format: .RGBA8, colorSpace: space)
    }

    private static func redrawn(_ image: CGImage, width: Int, height: Int) -> CGImage? {
        guard
            let context = CGContext(
                data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: space,
                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
        else { return nil }
        context.interpolationQuality = .high
        context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        return context.makeImage()
    }
}
