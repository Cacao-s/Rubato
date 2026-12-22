package com.ruru.rubato.core.calibration

import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LatencyEstimatorTest {
    private fun success(taps: List<Double>): CalibrationResult.Success {
        val result = estimateOffset(taps)
        assertTrue("expected Success but was $result", result is CalibrationResult.Success)
        return result as CalibrationResult.Success
    }

    @Test
    fun `前 4 下不算，剩下的取中位數`() {
        val taps = listOf(900.0, -500.0, 300.0, 700.0) + listOf(170.0, 180.0, 175.0, 190.0, 185.0, 176.0, 182.0, 178.0)
        assertEquals(179, success(taps).offsetMs)
    }

    @Test
    fun `離中位數太遠的點丟掉`() {
        val taps = List(4) { 0.0 } + listOf(100.0, 105.0, 95.0, 100.0, 102.0, 98.0, 100.0, 400.0)
        assertEquals(100, success(taps).offsetMs)
    }

    @Test
    fun `點得太散就請重來`() {
        val taps = List(4) { 0.0 } + listOf(90.0, -90.0, 85.0, -85.0, 90.0, -90.0, 80.0, -80.0)
        assertEquals(CalibrationResult.TooScattered, estimateOffset(taps))
    }

    @Test
    fun `次數不夠`() {
        assertEquals(CalibrationResult.NotEnoughTaps, estimateOffset(List(8) { 100.0 }))
        assertEquals(CalibrationResult.NotEnoughTaps, estimateOffset(emptyList()))
    }

    @Test
    fun `結果限制在負 200 到正 800`() {
        assertEquals(800, success(List(12) { 950.0 }).offsetMs)
        assertEquals(-200, clampOffset(-500))
        assertEquals(800, clampOffset(2000))
    }

    @Test
    fun `手動微調每格 5 ms 並停在範圍內`() {
        assertEquals(185, stepOffset(180, 1))
        assertEquals(170, stepOffset(180, -2))
        assertEquals(800, stepOffset(795, 3))
        assertEquals(-200, stepOffset(-195, -3))
    }

    @Test
    fun `點擊配到最近的一拍，雙擊只留比較準的一下`() {
        val beats = listOf(1000.0, 1545.0, 2090.0)
        val taps = listOf(1020.0, 1530.0, 1540.0, 2300.0, 5000.0)
        // 1530、1540 都配到第二拍，留比較準的 1540；2300 離第三拍 210，沒超過半拍，保留；5000 太遠，丟掉
        assertEquals(listOf(20.0, -5.0, 210.0), matchTapsToBeats(taps, beats))
    }

    @Test
    fun `沒有拍點就沒有結果`() {
        assertTrue(matchTapsToBeats(listOf(1.0), emptyList()).isEmpty())
    }
}

class CalibrationTableTest {
    private val buds = OutputDevice(OutputKind.BLUETOOTH, "Buds X")
    private val speaker = OutputDevice(OutputKind.SPEAKER, "")

    @Test
    fun `沒校正過用這類裝置的預設值`() {
        val table = CalibrationTable()
        assertEquals(DefaultLatency.forKind(OutputKind.BLUETOOTH), table.offsetFor(buds))
        assertEquals(DefaultLatency.forKind(OutputKind.SPEAKER), table.offsetFor(speaker))
        assertTrue(!table.isCalibrated(buds))
    }

    @Test
    fun `每個裝置各記一筆，同裝置覆蓋`() {
        val table = CalibrationTable()
            .put(buds, 182, CalibrationEntry.BY_TAP, 1L)
            .put(speaker, 24, CalibrationEntry.BY_TAP, 2L)
            .put(buds, 176, CalibrationEntry.BY_MANUAL, 3L)
        assertEquals(2, table.entries.size)
        assertEquals(176, table.offsetFor(buds))
        assertEquals(24, table.offsetFor(speaker))
        assertEquals(CalibrationEntry.BY_MANUAL, table.entryFor(buds)?.by)
        assertEquals(DefaultLatency.forKind(OutputKind.BLUETOOTH), table.offsetFor(OutputDevice(OutputKind.BLUETOOTH, "Other Buds")))
    }

    @Test
    fun `存成 JSON 再讀回來一樣`() {
        val table = CalibrationTable().put(buds, 182, CalibrationEntry.BY_TAP, 1766313000000L)
        val back = CalibrationTable.fromJson(table.toJson())
        assertEquals(table.entries, back.entries)
    }

    @Test
    fun `讀不出來或範圍外的當沒有`() {
        assertEquals(0, CalibrationTable.fromJson("not json").entries.size)
        assertEquals(0, CalibrationTable.fromJson(null).entries.size)
        val outOfRange = """[{"type":"bluetooth","name":"A","offsetMs":5000,"by":"tap","at":1},{"type":"bluetooth","name":"B","offsetMs":10,"by":"tap","at":1,"extra":1}]"""
        assertEquals(listOf("B"), CalibrationTable.fromJson(outOfRange).entries.map { it.name })
    }

    @Test
    fun `校正值寫進去時限制在範圍內`() {
        assertEquals(800, CalibrationTable().put(buds, 9999, CalibrationEntry.BY_MANUAL, 1L).offsetFor(buds))
    }
}
