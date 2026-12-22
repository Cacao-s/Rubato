package com.ruru.rubato.backup

import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.prototype.DemoChart
import org.junit.Assert.assertEquals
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
        var charts: List<String> = listOf(ChartJson.encode(DemoChart.build())),
        var failOnRead: Boolean = false,
    ) : BackupSource {
        override fun hasSqliteHeader() = header
        override fun integrityOk() = if (failOnRead) throw IllegalStateException("cannot open") else integrity
        override fun tableNames() = tables
        override fun settingsRowCount() = settingsRows
        override fun userVersion() = version
        override fun gameCount() = games
        override fun exportedAt() = exported
        override fun charts() = charts.asSequence()
    }

    private fun check(source: FakeSource, appVersion: Int = 1) = BackupCheck.check(source, appVersion)

    @Test
    fun goodBackupReportsGameCountAndExportTime() {
        assertEquals(BackupVerdict.Ok(3, 1_766_313_000_000), check(FakeSource()))
        assertEquals(BackupVerdict.Ok(0, null), check(FakeSource(games = 0, exported = null, charts = emptyList())))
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
        assertEquals(BackupVerdict.Corrupt, check(FakeSource(charts = listOf("{not json"))))
    }

    @Test
    fun orderIsHeaderThenIntegrityThenTablesThenVersion() {
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(header = false, integrity = false)))
        assertEquals(BackupVerdict.Corrupt, check(FakeSource(integrity = false, tables = emptySet())))
        assertEquals(BackupVerdict.NotBackup, check(FakeSource(tables = emptySet(), version = 9)))
    }
}
