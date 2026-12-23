package com.ruru.rubato.prototype

import android.content.Context
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.TPre
import com.ruru.rubato.core.judge.JudgeConfig

/**
 * 試玩設定，**只給試玩原型用**：數字定案後拿掉，或藏到開發者選項（design S9 沒有這些項目）。
 * 判定時間範圍、T_pre 是 F3、design 標「試玩原型再定」的數字；補償、打擊音效、更新率已改讀正式設定（[com.ruru.rubato.play.PlayOptions]）。
 */
data class PrototypeSettings(
    /** 節奏點提前幾趟出現（design〈T_pre 的建議〉：一趟、一趟半、兩趟） */
    val tPre: TPre = Geometry.DEFAULT_T_PRE,
    val perfectMs: Int = JudgeConfig.PERFECT_MS.toInt(),
    val greatMs: Int = JudgeConfig.GREAT_MS.toInt(),
    val goodMs: Int = JudgeConfig.GOOD_MS.toInt(),
    /** 遊玩畫面顯示 FPS 和時間統計 */
    val showStats: Boolean = true,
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
            showStats = prefs.getBoolean("showStats", d.showStats),
        ).let { it.withWindows() }
    }

    fun save(settings: PrototypeSettings) {
        prefs.edit()
            .putString("tPre", settings.tPre.name)
            .putInt("perfectMs", settings.perfectMs)
            .putInt("greatMs", settings.greatMs)
            .putInt("goodMs", settings.goodMs)
            .putBoolean("showStats", settings.showStats)
            .apply()
    }
}

/** 開發用工具（試玩設定、量測、測試譜面、遊玩統計、時間統計）只在 debug 版出現，release 版一律藏起來 */
object DevTools {
    val enabled: Boolean = com.ruru.rubato.BuildConfig.DEBUG
}
