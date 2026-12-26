package com.ruru.rubato.backup

import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.prototype.DemoChart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BackupCheckTest {
    private class FakeSource(
        var header: Boolean = true,
        var integrity: Boolean = true,
        var tables: Set<String> = BackupCheck.REQUIRED_TABLES,
        var settingsRows: Int = 1,
        var version: Int = 1,
        var games: Int = 3,
        var exported: Long? = 1_766_313_000_000,
        var values: Boolean = true,
        var levels: List<BackupLevel> = listOf(level()),
        var failOnRead: Boolean = false,
    ) : BackupSource {
        override fun hasSqliteHeader() = header
        override fun integrityOk() = if (failOnRead) throw IllegalStateException("cannot open") else integrity
        override fun tableNames() = tables
        override fun settingsRowCount() = settingsRows
        override fun userVersion() = version
        override fun gameCount() = games
        override fun exportedAt() = exported
        override fun upgrade() = Unit
        override fun valuesOk() = values
        override fun levels() = levels.asSequence()
    }

    private fun check(source: FakeSource, appVersion: Int = 1) = BackupCheck.check(source, appVersion)

    @Test
    fun goodBackupReportsGameCountAndExportTime() {
        assertEquals(BackupVerdict.Ok(3, 1_766_313_000_000), check(FakeSource()))
        assertEquals(BackupVerdict.Ok(0, null), check(FakeSource(games = 0, exported = null, levels = emptyList())))
    }

    @Test
    fun notSqliteIsNotABackup() {
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(header = false)))
    }

    @Test
    fun failedIntegrityOrUnreadableIsCorrupt() {
        assertEquals(BackupVerdict.Corrupt, check(FakeSource(integrity = false)))
        assertEquals(BackupVerdict.Corrupt, check(FakeSource(failOnRead = true)))
    }

    @Test
    fun missingTableOrWrongSettingsRowsIsNotABackup() {
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(tables = BackupCheck.REQUIRED_TABLES - "backup_meta")))
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(settingsRows = 0)))
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(settingsRows = 2)))
    }

    @Test
    fun userVersionBelowOneIsNotABackupAndNewerIsTooNew() {
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(version = 0)))
        assertEquals(BackupVerdict.TooNew, check(FakeSource(version = 2), appVersion = 1))
        assertEquals(BackupVerdict.Ok(3, 1_766_313_000_000), check(FakeSource(version = 1), appVersion = 2))
    }

    @Test
    fun unreadableChartIsCorrupt() {
        assertEquals(BackupVerdict.Corrupt, check(FakeSource(levels = listOf(level(chart = "{not json")))))
    }

    /** Milliseconds become microseconds and frames on every start of the app, so a huge one would stop it for good. */
    @Test
    fun timesOutOfRangeAreCorrupt() {
        val max = Long.MAX_VALUE
        val bad = listOf(
            level(duration = max), level(duration = 0), level(duration = -1), level(duration = 1_000_000_001),
            level(0, max), level(max - 60_000, max), level(-1, 60_000), level(0, 9_999), level(0, 300_001),
            level(max - 60_000, max, duration = null), level(0, max, duration = null), level(900_000, 960_000),
        )
        for (item in bad) assertEquals("$item".take(80), BackupVerdict.Corrupt, check(FakeSource(levels = listOf(level(), item))))
    }

    @Test
    fun aDraftMayStillLackNotes() {
        val empty = ChartJson.encode(DemoChart.build().copy(notes = emptyList()))
        assertNotEquals(BackupVerdict.Corrupt, check(FakeSource(levels = listOf(level(duration = null, chart = empty)))))
        assertEquals(BackupVerdict.Corrupt, check(FakeSource(levels = listOf(level(chart = empty)))))
    }

    @Test
    fun valuesOfTheWrongTypeAreCorrupt() {
        assertEquals(BackupVerdict.Corrupt, check(FakeSource(values = false)))
    }

    @Test
    fun orderIsHeaderThenIntegrityThenTablesThenVersion() {
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(header = false, integrity = false)))
        assertEquals(BackupVerdict.Corrupt, check(FakeSource(integrity = false, tables = emptySet())))
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(tables = emptySet(), version = 9)))
    }

    private companion object {
        fun level(
            start: Long = DemoChart.RANGE_START_MS,
            end: Long = DemoChart.RANGE_END_MS,
            duration: Long? = 200_000,
            chart: String = ChartJson.encode(DemoChart.build()),
        ) = BackupLevel(chart, start, end, duration)
    }
}
