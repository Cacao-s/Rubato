import Foundation
import RubatoAudio

#if os(iOS)
    import UIKit
#endif

/// Everything `AppModel` takes from the outside. Tests and previews replace parts of it.
@MainActor
public struct AppEnvironment {
    /// Holds `rubato.db` and `Songs/`.
    public var directory: URL
    public var temporaryDirectory: URL
    public var defaults: UserDefaults
    public var resources: AppResources
    public var localizer: Localizer
    public var library: any SongLibrary
    public var decoder: any SongDecoding
    public var audio: any AudioSystem
    /// Nil uses `GenerationPipeline`.
    public var generator: (any ChartGenerating)?
    public var background: any BackgroundRunning
    public var nowMs: () -> Int64
    public var appVersion: String
    public var deviceModel: String?
    /// Fingers every device of this kind can follow at once.
    public var guaranteedFingers: Int
    /// In Hz.
    public var maxRefreshRate: Double

    public init(
        directory: URL, temporaryDirectory: URL, defaults: UserDefaults, resources: AppResources, localizer: Localizer,
        library: any SongLibrary, decoder: any SongDecoding, audio: any AudioSystem,
        generator: (any ChartGenerating)? = nil, background: any BackgroundRunning = NoBackgroundTime(),
        nowMs: (() -> Int64)? = nil, appVersion: String, deviceModel: String? = nil, guaranteedFingers: Int = 5,
        maxRefreshRate: Double = 60
    ) {
        self.directory = directory
        self.temporaryDirectory = temporaryDirectory
        self.defaults = defaults
        self.resources = resources
        self.localizer = localizer
        self.library = library
        self.decoder = decoder
        self.audio = audio
        self.generator = generator
        self.background = background
        self.nowMs = nowMs ?? currentTimeMillis
        self.appVersion = appVersion
        self.deviceModel = deviceModel
        self.guaranteedFingers = guaranteedFingers
        self.maxRefreshRate = maxRefreshRate
    }

    #if os(iOS)
        public static func live() -> AppEnvironment {
            AppEnvironment(
                directory: FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0],
                temporaryDirectory: FileManager.default.temporaryDirectory, defaults: .standard,
                resources: .main, localizer: .shared, library: MediaSongLibrary(), decoder: LiveSongDecoder(),
                audio: LiveAudioSystem(), background: BackgroundTime(),
                appVersion: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0",
                deviceModel: hardwareModel(), guaranteedFingers: UIDevice.current.userInterfaceIdiom == .pad ? 10 : 5,
                maxRefreshRate: Double(UIScreen.main.maximumFramesPerSecond))
        }

        private static func hardwareModel() -> String {
            if let simulated = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] { return simulated }
            var info = utsname()
            uname(&info)
            return withUnsafeBytes(of: &info.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        }
    #endif
}
