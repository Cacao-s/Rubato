import Foundation
import QuartzCore
import Testing

@testable import RubatoAudio

struct HostClockTests {
    @Test func displayAndTouchTimesShareTheAudioClock() {
        let before = HostClock.nanoTime()
        let display = HostClock.nanos(CACurrentMediaTime())
        let touch = HostClock.nanos(ProcessInfo.processInfo.systemUptime)
        let audio = HostClock.nanos(hostTime: mach_absolute_time())
        let after = HostClock.nanoTime()
        for time in [display, touch, audio] {
            #expect(time >= before - 1_000)
            #expect(time <= after + 1_000)
        }
    }
}
