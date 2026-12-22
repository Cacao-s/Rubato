package com.ruru.rubato.backup

import com.ruru.rubato.core.chart.ChartJson

/** 備份檔裡要查的幾件事。Android 用 [AndroidBackupSource] 讀，單元測試用假的 */
interface BackupSource {
    fun hasSqliteHeader(): Boolean
    fun integrityOk(): Boolean
    fun tableNames(): Set<String>
    fun settingsRowCount(): Int
    fun userVersion(): Int
    fun gameCount(): Int
    fun exportedAt(): Long?
    fun charts(): Sequence<String>
}

/** 還原前檢查的結果（design〈備份與還原〉、data-model〈還原〉） */
sealed interface BackupVerdict {
    /** 檔案可以還原：備份裡有幾個遊戲、什麼時候匯出（M-22，沒有記錄是 null） */
    data class Ok(val gameCount: Int, val exportedAt: Long?) : BackupVerdict

    /** 不是 Rubato 的備份 */
    data object NotBackup : BackupVerdict

    /** 備份檔壞了 */
    data object Corrupt : BackupVerdict

    /** 備份來自較新版的 Rubato */
    data object TooNew : BackupVerdict
}

/** 還原前的檢查（D-15）：檔頭、`integrity_check`、表、`user_version`、每份譜面解得開，依序檢查 */
object BackupCheck {
    val REQUIRED_TABLES = setOf("game", "best_record", "edit_draft", "settings", "backup_meta")

    fun check(source: BackupSource, appUserVersion: Int): BackupVerdict {
        if (!source.hasSqliteHeader()) return BackupVerdict.NotBackup
        return try {
            if (!source.integrityOk()) return BackupVerdict.Corrupt
            if (!source.tableNames().containsAll(REQUIRED_TABLES) || source.settingsRowCount() != 1) return BackupVerdict.NotBackup
            val version = source.userVersion()
            if (version < 1) return BackupVerdict.NotBackup
            if (version > appUserVersion) return BackupVerdict.TooNew
            for (chart in source.charts()) ChartJson.decode(chart)
            BackupVerdict.Ok(source.gameCount(), source.exportedAt())
        } catch (_: Exception) {
            BackupVerdict.Corrupt
        }
    }
}
