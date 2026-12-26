import RubatoCore
import RubatoEditing
import RubatoGenerator

public struct SongMismatch: Equatable, Sendable {
    public let titleDiffers: Bool
    public let durationDiffers: Bool
    /// The two files were listened to and are not the same recording.
    public let soundDiffers: Bool

    public init(titleDiffers: Bool, durationDiffers: Bool, soundDiffers: Bool = false) {
        self.titleDiffers = titleDiffers
        self.durationDiffers = durationDiffers
        self.soundDiffers = soundDiffers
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

/// Whether a picked file is the song a level was made for.
public enum SongVerdict: Equatable, Sendable {
    /// Use it, with every note `offsetMs` later.
    case fits(offsetMs: Int64)
    case differs(SongMismatch)

    public var mismatch: SongMismatch? {
        if case .differs(let mismatch) = self { return mismatch }
        return nil
    }

    public var offsetMs: Int64 {
        if case .fits(let offset) = self { return offset }
        return 0
    }

    static let surelySame = 0.85
    static let likelySame = 0.7
    static let surelyDifferent = 0.5
    static let alignedMs: Int64 = 10

    /// `metadata` compares the names and lengths. `heard` is nil when there was no print to compare with.
    static func of(metadata: SongMismatch?, heard: SongPrint.Match?) -> SongVerdict {
        let byName = metadata.map(SongVerdict.differs) ?? .fits(offsetMs: 0)
        guard let heard else { return byName }
        if heard.likeness >= (metadata == nil ? likelySame : surelySame) {
            return .fits(offsetMs: abs(heard.offsetMs) <= alignedMs ? 0 : heard.offsetMs)
        }
        guard heard.likeness < surelyDifferent else { return byName }
        return .differs(
            SongMismatch(
                titleDiffers: metadata?.titleDiffers ?? false, durationDiffers: metadata?.durationDiffers ?? false,
                soundDiffers: true))
    }
}

/// Listens to song files: makes prints, and compares a file with the print of a level.
struct SongListener: Sendable {
    let files: SongFiles
    let decoder: any SongDecoding

    /// The print of a range, from music that covers it.
    static func print(_ pcm: DecodedPcm, startMs: Int64, endMs: Int64) -> SongPrint? {
        let span = SongPrint.span(startMs: startMs, endMs: endMs)
        return print(pcm, span)
    }

    private static func print(_ pcm: DecodedPcm, _ span: TimeSpan) -> SongPrint? {
        let rate = pcm.sampleRate
        let frames = Int64(pcm.frameCount)
        let from = min(max(usToFrames(span.startMs * 1000, rate) - pcm.startFrame, 0), frames)
        let to = min(max(usToFrames(span.endMs * 1000, rate) - pcm.startFrame, from), frames)
        guard to > from else { return nil }
        let mono = pcm.samples.withUnsafeBufferPointer {
            AnalysisAudio.fromPcm16(
                UnsafeBufferPointer(rebasing: $0[Int(from) * DecodedPcm.channels..<Int(to) * DecodedPcm.channels]),
                channels: DecodedPcm.channels, sampleRate: rate)
        }
        return SongPrint.of(mono, startMs: framesToUs(pcm.startFrame + from, rate) / 1000)
    }

    /// Nil when the song is gone or cannot be read.
    func print(_ songUri: String, startMs: Int64, endMs: Int64) async -> SongPrint? {
        await print(songUri, SongPrint.span(startMs: startMs, endMs: endMs))
    }

    private func print(_ songUri: String, _ span: TimeSpan) async -> SongPrint? {
        guard let url = files.url(songUri),
            let pcm = try? await decoder.decode(
                url, startUs: span.startMs * 1000, endUs: span.endMs * 1000, onProgress: { _ in })
        else { return nil }
        return Self.print(pcm, span)
    }

    /// Nil when the file cannot be listened to. No likeness when it ends before the print begins.
    func compare(_ print: SongPrint, with songUri: String, durationMs: Int64) async -> SongPrint.Match? {
        guard let span = print.searchSpan(durationMs: durationMs) else { return SongPrint.Match(likeness: 0, offsetMs: 0) }
        guard let other = await self.print(songUri, span) else { return nil }
        return print.match(other) ?? SongPrint.Match(likeness: 0, offsetMs: 0)
    }
}
