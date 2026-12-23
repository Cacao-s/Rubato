import Foundation
import RubatoCore

public enum DemoSong {
    public static let title = "bright song"
    public static let artist = "haruta"
    public static let songAsset = "demo/demo-song.mp3"
    public static let chartAsset = "demo/demo-chart.json"
    public static let durationMs: Int64 = 127_600
    public static let rangeStartMs: Int64 = 0
    public static let rangeEndMs: Int64 = 90_000

    public static func loadChart(_ resources: AppResources) throws -> Chart {
        try ChartJson.decode(String(contentsOf: resources.url(chartAsset), encoding: .utf8))
    }

    static let ref = SongRef(
        uri: DemoSongRef.uri, source: SongKind.asset, title: title, artist: artist, fileName: "demo-song.mp3",
        durationMs: durationMs)
}
