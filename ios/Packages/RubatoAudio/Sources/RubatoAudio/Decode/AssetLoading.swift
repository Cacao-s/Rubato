import AVFoundation

func openAsset(_ source: AudioSource) async throws -> (asset: AVURLAsset, track: AVAssetTrack) {
    let url = try source.resolve()
    let asset = AVURLAsset(url: url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
    do {
        if try await asset.load(.hasProtectedContent) {
            throw AudioDecodeException("protected content: \(url.lastPathComponent)")
        }
        guard let track = try await asset.loadTracks(withMediaType: .audio).first else {
            throw AudioDecodeException("no audio track: \(url.lastPathComponent)")
        }
        return (asset, track)
    } catch let error as AudioDecodeException {
        throw error
    } catch let error as CancellationError {
        throw error
    } catch {
        if url.isFileURL || (error as? AVError)?.code == .fileFormatNotRecognized {
            throw AudioDecodeException("cannot read: \(url.lastPathComponent)", underlying: error)
        }
        throw SongUnavailableException("cannot open: \(url)", underlying: error)
    }
}
