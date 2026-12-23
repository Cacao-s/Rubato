import SwiftUI

struct EditorLayout: Equatable {
    enum Hints { case stage, column, below, none }

    let stacked: Bool
    let rail: Bool
    let hints: Hints
    let tight: Bool
    let twoRowBar: Bool
    let labelledTransport: Bool
    let timeOnTop: Bool
    let margin: CGFloat
    let gap: CGFloat
    let columnGap: CGFloat
    let top: CGFloat
    let bottom: CGFloat
    let row: CGFloat
    let side: CGFloat
    let stage: CGSize
    let timeline: CGFloat

    init(size: CGSize, insets: EdgeInsets, metrics: LayoutMetrics, text: CGFloat, banners: Int) {
        let stacked = size.width <= size.height * 1.2
        let roomy = metrics.roomy
        let row = metrics.scaled(44)
        let gap: CGFloat = roomy ? 12 : 6
        let columnGap: CGFloat = roomy ? 16 : 12
        let margin = roomy && !metrics.stacked ? 24 : max(16 - min(insets.leading, insets.trailing), 0)
        let top = max((roomy ? 12 : 6) - insets.top, 0)
        let bottom = max((roomy ? 16 : 6) - insets.bottom, 0)
        let width = max(size.width - 2 * margin, 1)
        let unit = metrics.scale * text
        let twoRowBar = width < 280 * metrics.scale + 250 * unit
        let timeOnTop = width < 420 * unit
        let rows = 2 + (twoRowBar ? 1 : 0) + (timeOnTop ? 1 : 0) + banners
        let free = max(size.height - top - bottom - CGFloat(rows) * (row + gap) - gap, 1)
        let timelineMin = metrics.scaled(36)
        let timelineMax = roomy ? metrics.scaled(88) : 44

        self.stacked = stacked
        self.margin = margin
        self.gap = gap
        self.columnGap = columnGap
        self.top = top
        self.bottom = bottom
        self.row = row
        self.twoRowBar = twoRowBar
        self.timeOnTop = timeOnTop
        labelledTransport = width >= 620 * unit

        if stacked {
            let tools = metrics.stacked ? 2 * row + 4 * gap + 72 * unit : row + 2 * gap
            let height = min(width * 9 / 16, max(free - timelineMin - tools, 90))
            stage = CGSize(width: (height * 16 / 9).rounded(), height: height.rounded())
            timeline = min(timelineMax, max(free - tools - height, timelineMin))
            side = width
            rail = false
            tight = false
            hints = metrics.stacked ? .below : .stage
        } else {
            let railWidth = (66 * unit).rounded()
            let widest = width - 2 * (railWidth + columnGap)
            let height = min((free - timelineMin), widest * 9 / 16)
            stage = CGSize(width: (height * 16 / 9).rounded(), height: height.rounded())
            timeline = min(timelineMax, max(free - height, timelineMin))
            let room = (width - stage.width) / 2 - columnGap
            rail = room < 96 * unit
            tight = height < 184 * unit
            side = rail ? railWidth : min(room, 220 * metrics.scale)
            if !rail && room >= 128 * unit && height >= metrics.scaled(100) + 56 * unit {
                hints = .column
            } else {
                hints = stage.width >= 340 * metrics.scale ? .stage : .none
            }
        }
    }
}
