import Foundation
import RubatoCore
import Testing

@testable import RubatoKit

struct LicenseCatalogTests {
    @Test func listShowsOnlyNameAndVersion() {
        #expect(
            LicenseCatalog.shortTitle(
                "Guava 33.5.0-android (com.google.guava:guava:33.5.0-android, pulled in by LiteRT)")
                == "Guava 33.5.0-android")
        #expect(
            LicenseCatalog.shortTitle("Basic Pitch (spotify/basic-pitch), main branch commit fa59") == "Basic Pitch")
        #expect(LicenseCatalog.shortTitle("librosa 1.1.0") == "librosa 1.1.0")
    }

    @Test func everySharedLicenceStartsWithNameAndUrl() {
        let items = LicenseCatalog(Repo.shared).list()
        for expected in ["librosa", "basic-pitch", "yamnet", "litert", "guava", "outfit", "josefinsans"] {
            #expect(items.contains { $0.fileName.hasPrefix(expected) }, "missing license for \(expected)")
        }
        for item in items {
            #expect(!item.title.isBlank, "\(item.fileName) needs a title line")
            #expect(item.source.contains("http"), "\(item.fileName) needs a source URL on line 2")
        }
    }

    @Test func missingFolderGivesAnEmptyList() {
        #expect(LicenseCatalog(Repo.assets).list().isEmpty)
    }
}

struct DeviceStoreTests {
    private let buds = OutputDevice(kind: .bluetooth, name: "Buds")

    @Test func measurementsStayOnTheDeviceTheyWereTakenOn() {
        let defaults = newDefaults()
        let first = DeviceStore(defaults, model: "iPhone16,1")
        first.saveCalibration(buds, offsetMs: 180, by: CalibrationEntry.byTap)
        first.saveTouchMax(5)
        first.refreshChoice = .saver
        first.tutorialSeen = true
        LibraryPrefs(defaults).markWarned("g", chartRev: 1, fingers: 5)

        let same = DeviceStore(defaults, model: "iPhone16,1")
        #expect(same.offsetFor(buds) == 180)
        #expect(same.touchMaxFingers == 5)
        #expect(same.refreshChoice == .saver)

        let moved = DeviceStore(defaults, model: "iPad14,3")
        #expect(moved.calibrationEntry(buds) == nil)
        #expect(moved.touchMaxFingers == nil)
        #expect(moved.refreshChoice == .max)
        #expect(!LibraryPrefs(defaults).wasWarned("g", chartRev: 1, fingers: 5))
        #expect(moved.tutorialSeen)
    }

    @Test func touchWarningIsRepeatedWhenTheLevelOrTheLimitChanged() {
        let prefs = LibraryPrefs(newDefaults())
        prefs.markWarned("g", chartRev: 2, fingers: 5)
        #expect(prefs.wasWarned("g", chartRev: 2, fingers: 5))
        #expect(!prefs.wasWarned("g", chartRev: 3, fingers: 5))
        #expect(!prefs.wasWarned("g", chartRev: 2, fingers: 4))
        prefs.forgetWarned("g")
        #expect(!prefs.wasWarned("g", chartRev: 2, fingers: 5))
    }
}

@MainActor
struct LocalizerTests {
    @Test func systemLanguageIsTraditionalChineseForAnyChineseDevice() {
        for (device, expected) in [
            ("zh-Hant-TW", AppLanguage.zhHant), ("zh-Hans-CN", .zhHant), ("zh", .zhHant), ("en-US", .en), ("ja-JP", .en),
        ] {
            #expect(Localizer(preferredLanguages: { [device] }).language == expected)
        }
    }

    @Test func choiceWinsAndChangesTheTextAtOnce() {
        let localizer = Localizer(preferredLanguages: { ["en-US"] })
        let text = UiText(.s1_msg_reassigned_others, .int(3))
        #expect(localizer.text(text) == "Music updated, and 3 other games were updated too")
        localizer.setLanguage(.zhHant)
        #expect(localizer.text(text) == "音樂換好了，另外 3 個遊戲也一起換好了")
    }

    @Test func textInsideTextIsTranslatedToo() {
        let localizer = Localizer(preferredLanguages: { ["en"] })
        let text = UiText(.s8_notice_saved_best, .text(UiText(.common_chart_changed)))
        #expect(localizer.text(text) == "Saved. Your best record will be marked \"Level edited\"")
        #expect(localizer.text(.s4_fail_other, "100% & %@") == "Generation failed: 100% & %@")
    }

    @Test func everyKeyHasBothLanguages() {
        for key in StringKey.allCases {
            #expect(StringTable.tables["zh-Hant"]?[key.rawValue] != nil, "\(key.rawValue)")
            #expect(StringTable.tables["en"]?[key.rawValue] != nil, "\(key.rawValue)")
        }
    }
}

@MainActor
struct CalibrationModelTests {
    private let audio = FakeAudio()
    private let device = DeviceStore(newDefaults())
    private let model: CalibrationModel

    init() throws {
        let settings = SettingsState(
            games: DbGameSettingsStore(try RubatoDb(url: nil)), device: device, audio: audio, localizer: Localizer(),
            maxRefreshRate: 120)
        audio.currentOutput = OutputDevice(kind: .bluetooth, name: "Buds")
        model = CalibrationModel(settings: settings, audio: audio)
    }

    private func tapAll(late: Double) {
        for beat in CalibrationTrack.beatTimesMs { model.tap(atNanos: Int64((beat + late) * 1_000_000)) }
    }

    @Test func steadyTapsAreMeasuredAndSavedForTheDevice() throws {
        model.begin()
        #expect(model.phase == .running)
        tapAll(late: 200)
        #expect(model.phase == .measured(offsetMs: 200))
        #expect(audio.calibrations[0].released)
        model.save()
        #expect(model.entry?.offsetMs == 200)
        #expect(device.offsetFor(OutputDevice(kind: .bluetooth, name: "Buds")) == 200)
    }

    @Test func silentPhoneAndCallsExplainWhy() {
        audio.isSilent = true
        model.begin()
        #expect(model.phase == .idle(.silent))
        audio.isSilent = false
        audio.calibrationAllowed = false
        model.begin()
        #expect(model.phase == .idle(.interrupted))
    }

    @Test func changingTheOutputStopsTheRun() {
        model.begin()
        audio.currentOutput = OutputDevice(kind: .speaker, name: "")
        audio.calibrations[0].interrupt(AudioInterruption(.outputChanged))
        #expect(model.phase == .idle(.deviceChanged))
        #expect(model.device?.kind == .speaker)
        #expect(model.tapCount == 0)
    }

    @Test func leavingTheAppStopsTheRun() {
        model.begin()
        model.onHostPaused()
        #expect(model.phase == .idle(.interrupted))
        #expect(audio.calibrations[0].released)
    }

    @Test func fineTuneStoresAManualValue() {
        let before = model.offsetMs
        model.adjust(steps: 1)
        #expect(model.offsetMs == before + 5)
        #expect(model.entry?.by == CalibrationEntry.byManual)
    }
}
