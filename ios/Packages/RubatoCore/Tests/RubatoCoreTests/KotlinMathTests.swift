import Testing

@testable import RubatoCore

@Suite struct KotlinMathTests {
    @Test func roundingMatchesJavaAtTheEdges() {
        #expect(0.49999999999999994.roundToLong() == 0)
        #expect(2.5.roundToLong() == 3)
        #expect((-2.5).roundToLong() == -2)
        #expect(Double.nan.roundToLong() == 0)
        #expect(Double.infinity.roundToLong() == .max)
        #expect((-1e300).roundToLong() == .min)
        #expect(1e300.roundToInt() == Int(Int32.max))
        #expect((-Double.infinity).roundToInt() == Int(Int32.min))
        #expect(Float.infinity.roundToInt() == Int(Int32.max))
    }
}
