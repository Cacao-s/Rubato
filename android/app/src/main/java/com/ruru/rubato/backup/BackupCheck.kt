package com.ruru.rubato.backup

import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartValidator
import com.ruru.rubato.core.edit.RangeRules

/** 備份裡一個遊戲或草稿會拿來計算的欄位；[songDurationMs] 是 null 表示草稿 */
data class BackupLevel(val chartJson: String, val rangeStartMs: Long, val rangeEndMs: Long, val songDurationMs: Long?)

/** 備份檔裡要查的幾件事。Android 用 [AndroidBackupSource] 讀，單元測試用假的 */
interface BackupSource {
    fun hasSqliteHeader(): Boolean
    fun integrityOk(): Boolean
    fun tableNames(): Set<String>
    fun settingsRowCount(): Int
    fun userVersion(): Int
    fun gameCount(): Int
    fun exportedAt(): Long?

    /** 升級到這一版 App 的 schema */
    fun upgrade()

    /** 每一欄的型別和大小都是 App 讀得回來的 */
    fun valuesOk(): Boolean
    fun levels(): Sequence<BackupLevel>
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

/** 還原前的檢查（D-15）：檔頭、`integrity_check`、表、`user_version`、升級、每一欄的值、每份譜面和範圍，依序檢查 */
object BackupCheck {
    /** 第一版就有的表；後來的表在升級時才出現 */
    val REQUIRED_TABLES = setOf("game", "best_record", "edit_draft", "settings", "backup_meta")

    fun check(source: BackupSource, appUserVersion: Int): BackupVerdict {
        if (!source.hasSqliteHeader()) return BackupVerdict.NotBackup
        return try {
            if (!source.integrityOk()) return BackupVerdict.Corrupt
            if (!source.tableNames().containsAll(REQUIRED_TABLES) || source.settingsRowCount() != 1) return BackupVerdict.NotBackup
            val version = source.userVersion()
            if (version < 1) return BackupVerdict.NotBackup
            if (version > appUserVersion) return BackupVerdict.TooNew
            source.upgrade()
            if (!source.valuesOk()) return BackupVerdict.Corrupt
            source.levels().forEach(::verify)
            BackupVerdict.Ok(source.gameCount(), source.exportedAt())
        } catch (_: Exception) {
            BackupVerdict.Corrupt
        }
    }

    /** 和分享的關卡檔同樣的限制。草稿可能改到一半，不看節奏點 */
    private fun verify(level: BackupLevel) {
        val chart = ChartJson.decode(level.chartJson)
        require(RangeRules.validate(level.rangeStartMs, level.rangeEndMs) == null && level.rangeEndMs <= ChartValidator.MAX_TIME_MS)
        val duration = level.songDurationMs ?: return
        require(duration in 1..ChartValidator.MAX_TIME_MS)
        require(ChartValidator.rangeProblems(chart, level.rangeStartMs, level.rangeEndMs).isEmpty())
    }
}
