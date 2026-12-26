import RubatoKit
import SwiftUI

@MainActor
final class ScreenTrail<Place: Equatable> {
    private var current: Place?
    private(set) var direction: CGFloat = 0

    func follow(_ place: Place, direction: (_ from: Place, _ to: Place) -> CGFloat) {
        guard place != current else { return }
        if let current { self.direction = direction(current, place) }
        current = place
    }
}

private struct ScreenShift<Place: Equatable>: ViewModifier {
    let trail: ScreenTrail<Place>
    let side: CGFloat

    func body(content: Content) -> some View {
        content
            .offset(x: side * 32 * trail.direction)
            .opacity(side == 0 ? 1 : 0)
    }
}

extension AnyTransition {
    @MainActor
    static func screen<Place: Equatable>(_ trail: ScreenTrail<Place>, still: Bool) -> AnyTransition {
        if still { return .opacity }
        let settled = ScreenShift(trail: trail, side: 0)
        return .asymmetric(
            insertion: .modifier(active: ScreenShift(trail: trail, side: 1), identity: settled),
            removal: .modifier(active: ScreenShift(trail: trail, side: -1), identity: settled))
    }
}

extension Animation {
    static var screen: Animation { .spring(response: 0.26, dampingFraction: 1) }
}

extension Screen {
    var depth: Int {
        switch self {
        case .games: 0
        case .importLevel, .appSettings, .records: 1
        case .songPick: 2
        case .range: 3
        case .generate: 4
        case .prepare: 5
        case .calibrate, .touchTest, .howTo: 6
        case .play, .result, .edit: 7
        }
    }

    static func direction(from: Screen, to: Screen) -> CGFloat {
        let staged: Set<Screen> = [.prepare, .play, .result, .edit]
        let checks: Set<Screen> = [.calibrate, .touchTest, .howTo]
        if staged.contains(from) && !checks.contains(to) || staged.contains(to) && !checks.contains(from) { return 0 }
        return to.depth > from.depth ? 1 : -1
    }
}

struct Held<Value, Content: View>: View {
    @State private var last: Value?
    let value: Value?
    @ViewBuilder let content: (Value) -> Content

    init(_ value: Value?, @ViewBuilder content: @escaping (Value) -> Content) {
        self.value = value
        self.content = content
        _last = State(initialValue: value)
    }

    var body: some View {
        if let value = value ?? last { content(value) }
    }
}

struct Watching<Object: ObservableObject, Content: View>: View {
    @ObservedObject private var object: Object
    private let content: (Object) -> Content

    init(_ object: Object, @ViewBuilder content: @escaping (Object) -> Content) {
        self.object = object
        self.content = content
    }

    var body: some View { content(object) }
}

extension Binding where Value == Bool {
    @MainActor
    func present() {
        guard wrappedValue else { return wrappedValue = true }
        wrappedValue = false
        DispatchQueue.main.async { wrappedValue = true }
    }
}
