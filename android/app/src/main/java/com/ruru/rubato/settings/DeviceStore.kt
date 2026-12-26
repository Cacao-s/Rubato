package com.ruru.rubato.settings

import android.content.Context
import android.net.Uri
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.calibration.CalibrationEntry
import com.ruru.rubato.core.calibration.CalibrationTable
import com.ruru.rubato.core.edit.SnapDivision
import com.ruru.rubato.core.touch.normalizedTouchMax

/** 畫面更新率的選擇（D-65，data-model `refresh_mode`）：最順＝跟手機最高，省電＝60Hz */
enum class RefreshChoice(val code: String) {
    MAX("max"),
    SAVER("saver"),
    ;

    companion object {
        fun fromCode(code: String?): RefreshChoice = entries.firstOrNull { it.code == code } ?: MAX
    }
}

/** Where automatic backups go, when the last one was written and a hash of what it held. */
data class AutoBackupFile(val uri: Uri, val savedAt: Long?, val digest: String?)

/**
 * 這台手機的偏好設定（data-model〈這台手機的偏好設定〉，SharedPreferences `rubato_device`）：
 * 不進備份、換機也不搬（D-64、D-68）。S14 之後會讀 [calibration]、[touchMaxFingers]、[tutorialSeen]。
 */
class DeviceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun calibration(): CalibrationTable = CalibrationTable.fromJson(prefs.getString(KEY_CALIBRATION, null))

    /** 存一個輸出裝置的校正值（D-63），回傳存完的整張表 */
    fun saveCalibration(device: OutputDevice, offsetMs: Int, by: String, atMillis: Long = System.currentTimeMillis()): CalibrationTable {
        val table = calibration().put(device, offsetMs, by, atMillis)
        prefs.edit().putString(KEY_CALIBRATION, table.toJson()).apply()
        return table
    }

    /** 判定要扣的延遲：這個裝置校正過用校正值，沒有就用這類裝置的預設值（UQ-03） */
    fun offsetFor(device: OutputDevice): Int = calibration().offsetFor(device)

    fun calibrationEntry(device: OutputDevice): CalibrationEntry? = calibration().entryFor(device)

    /** 觸控測試量到的最多根數（1～10，D-67）；沒測過是 null */
    val touchMaxFingers: Int?
        get() = if (prefs.contains(KEY_TOUCH_MAX)) prefs.getInt(KEY_TOUCH_MAX, 0).takeIf { it in 1..10 } else null

    fun saveTouchMax(count: Int, atMillis: Long = System.currentTimeMillis()): Int? {
        val value = normalizedTouchMax(count) ?: return null
        prefs.edit().putInt(KEY_TOUCH_MAX, value).putLong(KEY_TOUCH_AT, atMillis).apply()
        return value
    }

    var refreshChoice: RefreshChoice
        get() = RefreshChoice.fromCode(prefs.getString(KEY_REFRESH, null))
        set(value) = prefs.edit().putString(KEY_REFRESH, value.code).apply()

    var editSnap: SnapDivision
        get() = SnapDivision.entries.firstOrNull { it.division == prefs.getInt(KEY_EDIT_SNAP, SnapDivision.DEFAULT.division) } ?: SnapDivision.DEFAULT
        set(value) = prefs.edit().putInt(KEY_EDIT_SNAP, value.division).apply()

    /** 看過玩法說明（S14 第一次玩時用，design S15） */
    var tutorialSeen: Boolean
        get() = prefs.getBoolean(KEY_TUTORIAL, false)
        set(value) = prefs.edit().putBoolean(KEY_TUTORIAL, value).apply()

    /** 上次匯出備份的時刻（S13 顯示）；從沒匯出過是 null。不進備份（data-model〈備份與還原〉） */
    var lastExportAt: Long?
        get() = if (prefs.contains(KEY_LAST_EXPORT)) prefs.getLong(KEY_LAST_EXPORT, 0L) else null
        set(value) = prefs.edit().apply { if (value == null) remove(KEY_LAST_EXPORT) else putLong(KEY_LAST_EXPORT, value) }.apply()

    /** Null while automatic backup is off. */
    var autoBackup: AutoBackupFile?
        get() = prefs.getString(KEY_AUTO_BACKUP_URI, null)?.let {
            AutoBackupFile(
                Uri.parse(it),
                if (prefs.contains(KEY_AUTO_BACKUP_AT)) prefs.getLong(KEY_AUTO_BACKUP_AT, 0L) else null,
                prefs.getString(KEY_AUTO_BACKUP_DIGEST, null),
            )
        }
        set(value) = prefs.edit().apply {
            remove(KEY_AUTO_BACKUP_AT)
            putString(KEY_AUTO_BACKUP_URI, value?.uri?.toString())
            putString(KEY_AUTO_BACKUP_DIGEST, value?.digest)
            value?.savedAt?.let { putLong(KEY_AUTO_BACKUP_AT, it) }
        }.apply()

    companion object {
        const val FILE = "rubato_device"
        private const val KEY_AUTO_BACKUP_URI = "auto_backup_uri"
        private const val KEY_AUTO_BACKUP_AT = "auto_backup_at"
        private const val KEY_AUTO_BACKUP_DIGEST = "auto_backup_digest"
        private const val KEY_LAST_EXPORT = "last_export_at"
        private const val KEY_CALIBRATION = "calibration_v1"
        private const val KEY_TOUCH_MAX = "touch_max_fingers"
        private const val KEY_TOUCH_AT = "touch_tested_at"
        private const val KEY_REFRESH = "refresh_mode"
        private const val KEY_TUTORIAL = "tutorial_seen"
        private const val KEY_EDIT_SNAP = "edit_snap"
    }
}
