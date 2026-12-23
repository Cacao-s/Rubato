import Foundation
import RubatoCore
import RubatoKit

func clock(_ ms: Int64) -> String { minuteSecond(ms) }

func clockRange(_ startMs: Int64, _ endMs: Int64) -> String { "\(clock(startMs))–\(clock(endMs))" }

func unbrokenPhrases(_ text: String) -> String {
    text.replacingOccurrences(of: "(?<! ) (?! )", with: "\u{00A0}", options: .regularExpression)
        .replacingOccurrences(of: "(?<=\\S)(?=[^\\x00-\\x7F\\s])|(?<=[^\\x00-\\x7F\\s])(?=\\S)", with: "\u{2060}", options: .regularExpression)
}

func scoreText(_ score: Int64) -> String { String(format: "%07lld", score) }

func rankLabel(_ rank: Rank) -> String {
    switch rank {
    case .sPlus: "S+"
    case .s: "S"
    case .aPlus: "A+"
    case .a: "A"
    case .bPlus: "B+"
    case .b: "B"
    case .cPlus: "C+"
    case .c: "C"
    }
}

func rankText(_ rank: Rank?) -> String { rank.map(rankLabel) ?? "–" }

func formatOffset(_ ms: Int) -> String { String(format: "%+ld", ms) }

@MainActor
func outputLabel(_ device: OutputDevice?) -> String {
    guard let device else { return tr(.output_unknown) }
    let kind =
        switch device.kind {
        case .speaker: tr(.output_speaker)
        case .wired: tr(.output_wired)
        case .bluetooth: tr(.output_bluetooth)
        case .usb: tr(.output_usb)
        case .other: tr(.output_other)
        }
    return device.kind == .speaker || device.name.isEmpty ? kind : "\(kind) \(device.name)"
}
