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
    public static let readMaxMs: Int64 = 600_000
    public static let previewEndMs: Int64 = 5_000

    @Published public private(set) var waveform: [Float]?
    /// 0…1 while the song is being read; nil otherwise.
    @Published public private(set) var progress: Float?
    @Published public private(set) var tooLong = false
    @Published public private(set) var previewing: RangePreview?
    @Published public private(set) var canPreview = false
    /// Why a listen button did not play. Gone at the next press.
    @Published public private(set) var notice: UiText?

    private let files: SongFiles
    private let decoder: any SongDecoding
    private let audio: any AudioSystem
    private var pcm: DecodedPcm?
    private var job: Task<Void, Never>?
    private var player: (any SongPlayer)?
    private var stopMs: Int64 = 0
    private var watcher: Task<Void, Never>?

    init(files: SongFiles, decoder: any SongDecoding, audio: any AudioSystem) {
        self.files = files
        self.decoder = decoder
        self.audio = audio
    }

    func read(_ songUri: String, durationMs: Int64) {
        release()
        tooLong = durationMs > Self.readMaxMs
        if tooLong { return }
        progress = 0
        job = Task { [weak self, files, decoder] in
            let result: (DecodedPcm, [Float])?
            do {
                guard let url = files.url(songUri) else { throw SongUnavailableException("no file for \(songUri)") }
                let decoded = try await decoder.decode(url, startUs: 0, endUs: durationMs * 1000) { [weak self] value in
                    Task { @MainActor [weak self] in
                        if self?.progress != nil { self?.progress = value }
                    }
                }
                result = (decoded, await Self.peaks(decoded, 0, durationMs, Self.waveformBuckets))
            } catch {
                result = nil
            }
            guard let self, !Task.isCancelled else { return }
            self.progress = nil
            if let (decoded, peaks) = result {
                self.pcm = decoded
                self.waveform = peaks
                self.canPreview = true
            } else {
                self.tooLong = true
            }
        }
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
        guard let pcm else { return }
        stop()
        let from = which == .start ? startMs : max(startMs, endMs - Self.previewEndMs)
        stopMs = endMs
        let next = audio.player(pcm)
        guard next.playFrom(from * 1000) else {
            next.release()
            notice = UiText(.s5_call_notice)
            return
        }
        player = next
        previewing = which
        watcher = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 50_000_000)
                guard let self, let player = self.player else { return }
                if player.songTimeAt(HostClock.now()) / 1000 >= self.stopMs {
                    self.stop()
                    return
                }
            }
        }
    }

    public func stop() {
        watcher?.cancel()
        watcher = nil
        player?.release()
        player = nil
        previewing = nil
        notice = nil
    }

    func release() {
        stop()
        job?.cancel()
        job = nil
        progress = nil
        pcm = nil
        waveform = nil
        canPreview = false
    }
}
