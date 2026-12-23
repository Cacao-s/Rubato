import QuartzCore

/// Host time in nanoseconds: the clock behind `mach_absolute_time`, `CACurrentMediaTime()`, `UITouch.timestamp`
/// and `AVAudioTime.seconds(forHostTime:)`, and what `SongClock.songTimeAt` expects.
public enum HostTime {
    public static var nowNanos: Int64 { nanos(CACurrentMediaTime()) }

    public static func nanos(_ seconds: Double) -> Int64 { Int64((seconds * 1e9).rounded()) }
}
