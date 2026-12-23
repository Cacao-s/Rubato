import RubatoCore

public enum EditLatency {
    public static func songUsAt(_ clock: some SongClock, pressNanos: Int64, compensationMs: Int) -> Int64 {
        clock.songTimeAt(pressNanos - Int64(compensationMs) * 1_000_000)
    }
}
