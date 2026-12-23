import Darwin
import Foundation

public enum HostClock {
    private static let timebase: (numer: UInt64, denom: UInt64) = {
        var info = mach_timebase_info_data_t()
        mach_timebase_info(&info)
        return (UInt64(info.numer), UInt64(info.denom))
    }()

    public static func nanoTime() -> Int64 { Int64(clock_gettime_nsec_np(CLOCK_UPTIME_RAW)) }

    public static func nanos(_ mediaTime: TimeInterval) -> Int64 { Int64(mediaTime * 1_000_000_000) }

    public static func nanos(hostTime: UInt64) -> Int64 { Int64(hostTime * timebase.numer / timebase.denom) }
}
