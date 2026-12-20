package com.ruru.rubato.prototype

import android.content.Context
import com.ruru.rubato.core.geometry.TPre
import com.ruru.rubato.core.judge.JudgeConfig

/** 遊玩時畫面更新率（D-65）：跟手機最高，或省電 60Hz */
enum class RefreshMode(val label: String) {
    MAX("跟手機最高"),
    HZ60("60Hz"),
}

/**
 * 試玩設定，**只給試玩原型用**：數字定案後拿掉，或藏到開發者選項（design S9 沒有這些項目）。
 * 判定時間範圍、T_pre、延遲補償都是 F3、F8、design 標「試玩原型再定」的數字。
 */
data class PrototypeSettings(
    /** 節奏點提前幾趟出現（design〈T_pre 的建議〉：一趟、一趟半、兩趟） */
    val tPre: TPre = TPre.ONE_PASS,
    val perfectMs: Int = 50,
    val greatMs: Int = 100,
    val goodMs: Int = 150,
    /** 手動延遲補償：判定時間 ＝ 歌曲時間 − 這個值（data-model〈延遲校正怎麼套用〉）；正數代表玩家按得比較晚 */
    val compensationMs: Int = 0,
    val refreshMode: RefreshMode = RefreshMode.MAX,
    /** 遊玩畫面顯示 FPS 和時間統計 */
    val showStats: Boolean = true,
    /** 打擊音效在接藍牙耳機時也響（正式設定的預設是不響，原型方便量測） */
    val hitOnBluetooth: Boolean = false,
) {
    fun judgeConfig(): JudgeConfig = JudgeConfig(
        perfectMs = perfectMs.toDouble(),
        greatMs = greatMs.toDouble(),
        goodMs = goodMs.toDouble(),
    )

    /** 三個時間範圍維持 Perfect ≤ Great ≤ Good */
    fun withWindows(perfect: Int = perfectMs, great: Int = greatMs, good: Int = goodMs): PrototypeSettings {
        val p = perfect.coerceIn(10, 200)
        val g1 = great.coerceIn(p, 300)
        val g2 = good.coerceIn(g1, 400)
        return copy(perfectMs = p, greatMs = g1, goodMs = g2)
    }

    companion object {
        val T_PRE_LABELS = mapOf(TPre.ONE_PASS to "1 趟", TPre.ONE_AND_HALF_PASSES to "1.5 趟", TPre.TWO_PASSES to "2 趟")
    }
}

/** 存在這台手機的偏好設定（不進備份，只給原型用） */
class PrototypeSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("prototype_settings", Context.MODE_PRIVATE)

    fun load(): PrototypeSettings {
        val d = PrototypeSettings()
        return PrototypeSettings(
            tPre = TPre.entries.firstOrNull { it.name == prefs.getString("tPre", null) } ?: d.tPre,
            perfectMs = prefs.getInt("perfectMs", d.perfectMs),
            greatMs = prefs.getInt("greatMs", d.greatMs),
            goodMs = prefs.getInt("goodMs", d.goodMs),
            compensationMs = prefs.getInt("compensationMs", d.compensationMs),
            refreshMode = RefreshMode.entries.firstOrNull { it.name == prefs.getString("refreshMode", null) } ?: d.refreshMode,
            showStats = prefs.getBoolean("showStats", d.showStats),
            hitOnBluetooth = prefs.getBoolean("hitOnBluetooth", d.hitOnBluetooth),
        ).let { it.withWindows() }
    }

    fun save(settings: PrototypeSettings) {
        prefs.edit()
            .putString("tPre", settings.tPre.name)
            .putInt("perfectMs", settings.perfectMs)
            .putInt("greatMs", settings.greatMs)
            .putInt("goodMs", settings.goodMs)
            .putInt("compensationMs", settings.compensationMs)
            .putString("refreshMode", settings.refreshMode.name)
            .putBoolean("showStats", settings.showStats)
            .putBoolean("hitOnBluetooth", settings.hitOnBluetooth)
            .apply()
    }
}
