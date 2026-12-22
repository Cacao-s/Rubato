package com.ruru.rubato.library

import android.content.Context
import com.ruru.rubato.db.ListSort
import org.json.JSONObject

/**
 * 這台手機的偏好設定裡和「我的遊戲」有關的幾個鍵（data-model〈這台手機的偏好設定〉，檔名 `rubato_device`）：
 * `list_sort`、`touch_warned_v1`（M-21）。示範歌曲有沒有放進清單過（[demoSeeded]）也記在這裡。
 */
class LibraryPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("rubato_device", Context.MODE_PRIVATE)

    var sort: ListSort
        get() = ListSort.fromCode(prefs.getString("list_sort", null))
        set(value) = prefs.edit().putString("list_sort", value.code).apply()

    var demoSeeded: Boolean
        get() = prefs.getBoolean("demo_seeded", false)
        set(value) = prefs.edit().putBoolean("demo_seeded", value).apply()

    /** 這個遊戲、這一版關卡、這個根數的測試結果，提醒過了嗎（M-21） */
    fun wasWarned(gameId: String, chartRev: Int, fingers: Int): Boolean {
        val entry = readWarned().optJSONObject(gameId) ?: return false
        return entry.optInt("rev") == chartRev && entry.optInt("fingers") == fingers
    }

    fun markWarned(gameId: String, chartRev: Int, fingers: Int) {
        val all = readWarned()
        all.put(gameId, JSONObject().put("rev", chartRev).put("fingers", fingers))
        prefs.edit().putString("touch_warned_v1", all.toString()).apply()
    }

    fun forgetWarned(gameId: String) {
        val all = readWarned()
        if (all.has(gameId)) {
            all.remove(gameId)
            prefs.edit().putString("touch_warned_v1", all.toString()).apply()
        }
    }

    private fun readWarned(): JSONObject = try {
        JSONObject(prefs.getString("touch_warned_v1", null) ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }
}
