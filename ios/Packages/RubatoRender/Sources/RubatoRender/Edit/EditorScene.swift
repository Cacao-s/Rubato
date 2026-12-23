import RubatoCore
import RubatoEditing

/// What the editor shows for one page (one sweep pass) at one moment.
///
/// ```swift
/// var scene = EditorScene(state: session.state, page: page, snap: .half, timeMs: songMs)
/// let (from, to) = page.labelSpan(rangeStartMs: session.state.rangeStartMs, rangeEndMs: session.state.rangeEndMs)
/// scene.header = "第 1 趟  \(EditorRenderer.clock(from))～\(EditorRenderer.clock(to))   往上掃 ▲"
/// ```
public struct EditorScene {
    public struct Reject {
        public var note: Note
        public var blockers: [Note]

        public init(note: Note, blockers: [Note]) {
            self.note = note
            self.blockers = blockers
        }
    }

    public var state: EditState
    public var page: PassPage
    public var snap: SnapDivision
    public var timeMs: Int64
    public var header = ""
    public var reject: Reject?
    public var gesturePreview: Note?
    public var notice: String?

    public init(state: EditState, page: PassPage, snap: SnapDivision, timeMs: Int64) {
        self.state = state
        self.page = page
        self.snap = snap
        self.timeMs = timeMs
    }
}
