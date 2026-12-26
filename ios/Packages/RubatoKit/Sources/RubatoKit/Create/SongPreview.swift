import Combine
import RubatoCore

public enum RangePreview: Sendable {
    case start
    case end
}

/// The whole song of a range control: its waveform and the two listen buttons. S3 and S31 share it.
@MainActor
public final class SongPreview: ObservableObject {
    public static let waveformBuckets = 1000
    public static let previewEndMs: Int64 = 5_000

    /// Fills up from the left while the song is being read.
    @Published public private(set) var waveform: [Float]?
    /// 0…1 while the song is being read; nil otherwise.
    @Published public private(set) var progress: Float?
    @Published public private(set) var unreadable = false
    /// Set from the press of a listen button on, a moment before anything is heard.
    @Published public private(set) var previewing: RangePreview?
    /// Why a listen button did not play. Gone at the next press.
    @Published public private(set) var notice: UiText?

    private let files: SongFiles
    private let decoder: any SongDecoding
    private let audio: any AudioSystem
    private var songUri: String?
    private var job: Task<Void, Never>?
    private var player: (any SongPlayer)?
    private var listening: Task<Void, Never>?
    /// The piece heard last, for listening to it again.
    private var piece: DecodedPcm?

    init(files: SongFiles, decoder: any SongDecoding, audio: any AudioSystem) {
        self.files = files
        self.decoder = decoder
        self.audio = audio
    }

    public var canPreview: Bool { songUri != nil }

    func read(_ songUri: String, durationMs: Int64) {
        release()
        self.songUri = songUri
        unreadable = false
        progress = 0
        job = Task { [weak self, files, decoder] in
            do {
                guard let url = files.url(songUri) else { throw SongUnavailableException("no file for \(songUri)") }
                try await decoder.waveform(url, durationMs: durationMs, buckets: Self.waveformBuckets) { [weak self] peaks, progress in
                    Task { @MainActor [weak self] in self?.show(peaks, progress, of: songUri) }
                }
            } catch {
                guard let self, !Task.isCancelled else { return }
                self.unreadable = self.waveform == nil
            }
            guard let self, !Task.isCancelled else { return }
            self.progress = nil
        }
    }

    private func show(_ peaks: [Float], _ progress: Float, of songUri: String) {
        guard self.songUri == songUri else { return }
        waveform = peaks
        if self.progress != nil { self.progress = progress }
    }

    nonisolated static func peaks(_ pcm: DecodedPcm, _ fromMs: Int64, _ toMs: Int64, _ buckets: Int) async -> [Float] {
        Waveform.peaks(pcm, fromMs: fromMs, toMs: toMs, buckets: buckets)
    }

    /// Plays the start of the range, or its last five seconds; the same button stops it.
    public func toggle(_ which: RangePreview, startMs: Int64, endMs: Int64) {
        if previewing == which {
            stop()
            return
        }
        guard let songUri else { return }
        stop()
        previewing = which
        let fromMs = which == .start ? startMs : max(startMs, endMs - Self.previewEndMs)
        listening = Task { [weak self] in
            guard let pcm = await self?.piece(of: songUri, fromMs, endMs), !Task.isCancelled else { return }
            guard let self, self.play(pcm, fromMs) else { return }
            while !Task.isCancelled, let player = self.player, player.songTimeAt(HostClock.now()) / 1000 < endMs {
                try? await Task.sleep(nanoseconds: 50_000_000)
            }
            if !Task.isCancelled { self.stop() }
        }
    }

    private func piece(of songUri: String, _ fromMs: Int64, _ toMs: Int64) async -> DecodedPcm? {
        if let piece, piece.startUs <= fromMs * 1000, piece.endUs >= toMs * 1000 { return piece }
        piece = nil
        var made: DecodedPcm?
        if let url = files.url(songUri) {
            made = try? await decoder.excerpt(url, startUs: fromMs * 1000, endUs: toMs * 1000)
        }
        if Task.isCancelled { return nil }
        guard let made else {
            stop()
            notice = UiText(.s1_msg_unreadable)
            return nil
        }
        piece = made
        return made
    }

    private func play(_ pcm: DecodedPcm, _ fromMs: Int64) -> Bool {
        let next = audio.player(pcm)
        guard next.playFrom(fromMs * 1000) else {
            next.release()
            stop()
            notice = UiText(.s5_call_notice)
            return false
        }
        player = next
        return true
    }

    public func stop() {
        listening?.cancel()
        listening = nil
        player?.release()
        player = nil
        previewing = nil
        notice = nil
    }

    func release() {
        stop()
        job?.cancel()
        job = nil
        songUri = nil
        progress = nil
        waveform = nil
        piece = nil
    }
}
