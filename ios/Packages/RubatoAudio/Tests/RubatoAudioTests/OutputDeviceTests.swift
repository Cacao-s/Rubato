#if os(iOS)
import AVFoundation
import RubatoCore
import Testing

@testable import RubatoAudio

struct OutputDeviceTests {
    @Test func speakers() {
        #expect(outputKindOf(.builtInSpeaker) == .speaker)
    }

    @Test func wired() {
        #expect(outputKindOf(.headphones) == .wired)
        #expect(outputKindOf(.lineOut) == .wired)
    }

    @Test(arguments: [AVAudioSession.Port.bluetoothA2DP, .bluetoothHFP, .bluetoothLE])
    func bluetoothFamily(_ port: AVAudioSession.Port) {
        #expect(outputKindOf(port) == .bluetooth)
    }

    @Test func usb() {
        #expect(outputKindOf(.usbAudio) == .usb)
    }

    @Test func notMusicOutputs() {
        #expect(outputKindOf(.builtInReceiver) == nil)
        #expect(outputKindOf(.builtInMic) == nil)
    }

    @Test func othersAndUnknownFuturePorts() {
        #expect(outputKindOf(.HDMI) == .other)
        #expect(outputKindOf(.airPlay) == .other)
        #expect(outputKindOf(.carAudio) == .other)
        #expect(outputKindOf(AVAudioSession.Port(rawValue: "FuturePort")) == .other)
    }

    @Test func calibrationKeySurvivesASystemLanguageChange() {
        #expect(outputDevice(port: .builtInSpeaker, name: "Speaker") == outputDevice(port: .builtInSpeaker, name: "喇叭"))
        #expect(outputDevice(port: .headphones, name: "Headphones") == outputDevice(port: .headphones, name: "耳機"))
        #expect(outputDevice(port: .bluetoothA2DP, name: "AirPods Pro")?.calibrationKey == "bluetooth:AirPods Pro")
    }

    @Test @MainActor func sessionIsConfiguredForAGame() {
        DeviceAudio.configureSession()
        let session = AVAudioSession.sharedInstance()
        #expect(session.category == .playback)
        #expect(session.categoryOptions == [])
        #expect(abs(session.preferredIOBufferDuration - DeviceAudio.ioBufferDuration) < 0.0001)
    }
}
#endif
