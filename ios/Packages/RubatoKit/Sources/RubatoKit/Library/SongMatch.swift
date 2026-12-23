public struct SongMismatch: Equatable, Sendable {
    public let titleDiffers: Bool
    public let durationDiffers: Bool

    public init(titleDiffers: Bool, durationDiffers: Bool) {
        self.titleDiffers = titleDiffers
        self.durationDiffers = durationDiffers
    }
}

public enum SongMatch {
    public static let durationToleranceMs: Int64 = 2_000

    public static func check(
        oldTitle: String?, oldDurationMs: Int64, newTagTitle: String?, newDurationMs: Int64
    ) -> SongMismatch? {
        var titleDiffers = false
        if let oldTitle, let newTagTitle { titleDiffers = !oldTitle.equalsIgnoringCase(newTagTitle) }
        let durationDiffers = abs(oldDurationMs - newDurationMs) > durationToleranceMs
        return titleDiffers || durationDiffers
            ? SongMismatch(titleDiffers: titleDiffers, durationDiffers: durationDiffers) : nil
    }
}
