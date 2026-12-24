import AudioToolbox

@MainActor
enum UiSound: String {
    case button, result

    static var enabled = true
    private static var loaded: [UiSound: SystemSoundID] = [:]

    func play() {
        guard Self.enabled, let id = Self.loaded[self] ?? load() else { return }
        AudioServicesPlaySystemSound(id)
    }

    private func load() -> SystemSoundID? {
        var id = SystemSoundID()
        guard let url = Bundle.main.url(forResource: "sounds/ui-\(rawValue)", withExtension: "wav"),
            AudioServicesCreateSystemSoundID(url as CFURL, &id) == kAudioServicesNoError
        else {
            assertionFailure("no sound \(rawValue)")
            return nil
        }
        Self.loaded[self] = id
        return id
    }
}
