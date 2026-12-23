public struct PlayLayout: Equatable, Sendable {
    public var surfaceWidth: Int
    public var surfaceHeight: Int
    public var left: Float
    public var top: Float
    public var width: Float
    public var height: Float

    public init(surfaceWidth: Int, surfaceHeight: Int, left: Float, top: Float, width: Float, height: Float) {
        self.surfaceWidth = surfaceWidth
        self.surfaceHeight = surfaceHeight
        self.left = left
        self.top = top
        self.width = width
        self.height = height
    }

    public func screenX(_ x: Double) -> Float { left + Float(x * Double(width)) }
    public func screenY(_ y: Double) -> Float { top + Float(y * Double(height)) }

    public func size(_ value: Double) -> Float { Float(value * Double(height)) }

    public func playX(_ screenX: Float) -> Double { Double((screenX - left) / width) }
    public func playY(_ screenY: Float) -> Double { Double((screenY - top) / height) }

    public func backgroundCrop(imageWidth: Int, imageHeight: Int) -> [Int] {
        let scale = max(Float(surfaceWidth) / Float(imageWidth), Float(surfaceHeight) / Float(imageHeight))
        let left = ((Float(imageWidth) - Float(surfaceWidth) / scale) / 2).roundToInt()
        let top = ((Float(imageHeight) - Float(surfaceHeight) / scale) / 2).roundToInt()
        return [left, top, imageWidth - left, imageHeight - top]
    }

    public static func fit(surfaceWidth: Int, surfaceHeight: Int) -> PlayLayout {
        let w = Float(surfaceWidth)
        let h = Float(surfaceHeight)
        let aspect = Float(Geometry.aspect)
        if w / h > aspect {
            let width = h * aspect
            return PlayLayout(
                surfaceWidth: surfaceWidth, surfaceHeight: surfaceHeight, left: (w - width) / 2, top: 0, width: width,
                height: h)
        } else {
            let height = w / aspect
            return PlayLayout(
                surfaceWidth: surfaceWidth, surfaceHeight: surfaceHeight, left: 0, top: (h - height) / 2, width: w,
                height: height)
        }
    }
}
