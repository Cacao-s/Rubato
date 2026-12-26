import RubatoCore

public struct PlayOptions: Equatable, Sendable {
    public var hitSound: Bool
    public var hitOnBluetooth: Bool
    public var refresh: RefreshChoice

    public init(hitSound: Bool = true, hitOnBluetooth: Bool = false, refresh: RefreshChoice = .max) {
        self.hitSound = hitSound
        self.hitOnBluetooth = hitOnBluetooth
        self.refresh = refresh
    }
}

public struct PlayableSong: Sendable {
    public let title: String?
    public let artist: String?
    public let pcm: DecodedPcm?
    public let chart: Chart
    public let rangeStartMs: Int64
    public let rangeEndMs: Int64
    public let difficulty: Int
    public let speed: PlaySpeed

    public init(
        title: String?, artist: String?, pcm: DecodedPcm?, chart: Chart, rangeStartMs: Int64, rangeEndMs: Int64,
        difficulty: Int, speed: PlaySpeed = .normal
    ) {
        self.title = title
        self.artist = artist
        self.pcm = pcm
        self.chart = chart
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.difficulty = difficulty
        self.speed = speed
    }

    func withoutMusic() -> PlayableSong {
        PlayableSong(
            title: title, artist: artist, pcm: nil, chart: chart, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs,
            difficulty: difficulty, speed: speed)
    }

    @MainActor public func displayTitle() -> String {
        let name = title ?? StringKey.common_untitled.text()
        guard let artist = artist?.nilIfBlank else { return name }
        return "\(name) - \(artist)"
    }
}
