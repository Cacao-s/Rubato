package com.ruru.rubato.core.calibration

import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 一個輸出裝置的校正值（data-model `calibration_v1`）。[by]：`tap` 點拍量的、`manual` 手動微調 */
@Serializable
data class CalibrationEntry(
    val type: String,
    val name: String,
    val offsetMs: Int,
    val by: String,
    val at: Long,
) {
    companion object {
        const val BY_TAP = "tap"
        const val BY_MANUAL = "manual"
    }
}

/**
 * 各輸出裝置的延遲校正值（D-63）：用「種類＋產品名稱」當鍵，同型號共用一筆。
 * 不可變；[put] 回傳新的表。
 */
class CalibrationTable(entries: List<CalibrationEntry> = emptyList()) {
    val entries: List<CalibrationEntry> = entries.distinctBy { it.type to it.name }

    fun entryFor(device: OutputDevice): CalibrationEntry? =
        entries.firstOrNull { it.type == device.kind.code && it.name == device.name }

    fun isCalibrated(device: OutputDevice): Boolean = entryFor(device) != null

    /** 判定要扣的值：有校正過用校正值，沒有就用這類裝置的預設值（UQ-03） */
    fun offsetFor(device: OutputDevice): Int = entryFor(device)?.offsetMs ?: DefaultLatency.forKind(device.kind)

    fun put(device: OutputDevice, offsetMs: Int, by: String, atMillis: Long): CalibrationTable {
        val entry = CalibrationEntry(device.kind.code, device.name, clampOffset(offsetMs), by, atMillis)
        return CalibrationTable(entries.filterNot { it.type == entry.type && it.name == entry.name } + entry)
    }

    fun toJson(): String = json.encodeToString(entries)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** 讀不出來（壞掉、版本不同）就當沒有，玩家重新校正即可；範圍外的值丟掉 */
        fun fromJson(text: String?): CalibrationTable {
            if (text.isNullOrBlank()) return CalibrationTable()
            return try {
                CalibrationTable(
                    json.decodeFromString<List<CalibrationEntry>>(text).filter {
                        it.offsetMs in CalibrationParams.OFFSET_MIN_MS..CalibrationParams.OFFSET_MAX_MS &&
                            OutputKind.entries.any { kind -> kind.code == it.type }
                    },
                )
            } catch (_: Exception) {
                CalibrationTable()
            }
        }
    }
}
