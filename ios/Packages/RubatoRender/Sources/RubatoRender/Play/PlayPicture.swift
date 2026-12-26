import CoreGraphics
import Foundation

/// The player's own picture behind the notes. It fills the whole screen; `dim` (0 to 1) is how much of the theme's background covers it.
///
/// ```swift
/// PlayRenderer(theme: theme, background: nil, picture: PlayPicture(image: blurred, dim: 0.55), font: font)
/// ```
public struct PlayPicture: Sendable {
    /// Blur at 100 %, as a share of the width of the part of the picture that is on screen.
    public static let maxBlur = 0.03

    public let image: CGImage
    public var dim: Double
    let id = UUID()

    public init(image: CGImage, dim: Double) {
        self.image = image
        self.dim = dim
    }
}
