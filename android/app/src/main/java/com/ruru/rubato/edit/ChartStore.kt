package com.ruru.rubato.edit

import android.content.Context
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.NoteCounts
import org.json.JSONObject
import java.io.File

/**
 * 修改關卡要讀的一個遊戲（data-model〈game〉）。資料庫的存取層做好之前先用 [ChartStore] 的簡單實作；
 * 之後換成讀 `game` 表：[gameId] 是 `game.id`、[chart] 是 `chart_json` 解開的、[chartRev] 是 `chart_rev`。
 */
data class StoredGame(
    val gameId: String,
    val title: String,
    val artist: String?,
    /** `song_uri`；找不到音樂（匯入時沒選歌）是 null */
    val songUri: String?,
    /** `song_duration_ms` */
    val songDurationMs: Long?,
    val chart: Chart,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    /** `chart_rev`：建立和匯入是 1，每次在 S8 存檔加 1（M-09） */
    val chartRev: Int,
)

/** S8 存檔要寫的東西：整個動作在一個交易裡（data-model〈寫入時機〉） */
class ChartSave(
    val gameId: String,
    val chart: Chart,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    /** 衍生欄位（D-11）：`difficulty`、`tap_count`、`hold_count`、`line_count`、`max_simul` */
    val difficulty: Int,
    val counts: NoteCounts,
    val maxSimultaneous: Int,
)

/**
 * 關卡的讀寫（給資料層接手）。
 * 接手時：[load] 讀 `game`；[save] 一個交易：更新 `chart_json`、範圍、`chart_rev` ＋ 1、衍生欄位，並刪 `edit_draft`
 * （[EditDraftStore.delete]），回傳新的 `chart_rev`。
 */
interface ChartStore {
    fun load(gameId: String): StoredGame?

    /** 第一次放進來（還沒有資料庫時，從遊玩原型的關卡開修改用） */
    fun create(game: StoredGame)

    /** 直接覆蓋，不留原版（WD-17）；回傳新的 `chart_rev` */
    fun save(save: ChartSave): Int
}

/** 記憶體實作，給測試用 */
class MemoryChartStore : ChartStore {
    private val games = HashMap<String, StoredGame>()
    var lastSave: ChartSave? = null
        private set

    override fun load(gameId: String): StoredGame? = games[gameId]

    override fun create(game: StoredGame) {
        games[game.gameId] = game
    }

    override fun save(save: ChartSave): Int {
        val old = games.getValue(save.gameId)
        val next = old.copy(chart = save.chart, rangeStartMs = save.rangeStartMs, rangeEndMs = save.rangeEndMs, chartRev = old.chartRev + 1)
        games[save.gameId] = next
        lastSave = save
        return next.chartRev
    }
}

/** 存到 App 的檔案（`filesDir/charts/{gameId}.json`）的簡單實作；資料庫做好後換掉 */
class FileChartStore(context: Context) : ChartStore {
    private val dir = File(context.filesDir, "charts").apply { mkdirs() }

    override fun load(gameId: String): StoredGame? {
        val file = fileOf(gameId)
        if (!file.exists()) return null
        val json = JSONObject(file.readText())
        return StoredGame(
            gameId = gameId,
            title = json.getString("title"),
            artist = json.optString("artist").takeIf { it.isNotEmpty() },
            songUri = json.optString("songUri").takeIf { it.isNotEmpty() },
            songDurationMs = if (json.has("songDurationMs")) json.getLong("songDurationMs") else null,
            chart = ChartJson.decode(json.getString("chart")),
            rangeStartMs = json.getLong("rangeStartMs"),
            rangeEndMs = json.getLong("rangeEndMs"),
            chartRev = json.getInt("chartRev"),
        )
    }

    override fun create(game: StoredGame) = write(game)

    override fun save(save: ChartSave): Int {
        val old = load(save.gameId) ?: error("no game ${save.gameId}")
        val next = old.copy(chart = save.chart, rangeStartMs = save.rangeStartMs, rangeEndMs = save.rangeEndMs, chartRev = old.chartRev + 1)
        write(next)
        return next.chartRev
    }

    private fun write(game: StoredGame) {
        val json = JSONObject()
            .put("title", game.title)
            .put("artist", game.artist ?: "")
            .put("songUri", game.songUri ?: "")
            .put("chart", ChartJson.encode(game.chart))
            .put("rangeStartMs", game.rangeStartMs)
            .put("rangeEndMs", game.rangeEndMs)
            .put("chartRev", game.chartRev)
        game.songDurationMs?.let { json.put("songDurationMs", it) }
        val temp = File(dir, "${game.gameId}.tmp")
        temp.writeText(json.toString())
        check(temp.renameTo(fileOf(game.gameId)) || fileOf(game.gameId).let { it.delete() && temp.renameTo(it) }) { "cannot write chart" }
    }

    private fun fileOf(gameId: String) = File(dir, "$gameId.json")
}

/** 一份存到一半的修改（data-model〈edit_draft〉）：整份譜面和範圍，拉桿倍率在譜面裡；復原紀錄不存 */
data class EditDraft(
    val gameId: String,
    /** 從哪一版改的；載入時和 `game.chart_rev` 不同就丟掉草稿 */
    val baseChartRev: Int,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val chart: Chart,
    /** 給 S33 顯示「上次改到一半還沒存（12/21 21:03）」，毫秒時間戳 */
    val savedAtMs: Long,
)

/**
 * 修改草稿的讀寫，每個遊戲最多一份（給資料層接手）。
 * 接手時換成 `edit_draft` 資料表：[save] 覆蓋舊的、[delete] 在存檔、「不存，離開」、S33「丟掉」時呼叫。
 */
interface EditDraftStore {
    fun load(gameId: String): EditDraft?
    fun save(draft: EditDraft)
    fun delete(gameId: String)
}

class MemoryEditDraftStore : EditDraftStore {
    private val drafts = HashMap<String, EditDraft>()
    override fun load(gameId: String): EditDraft? = drafts[gameId]
    override fun save(draft: EditDraft) {
        drafts[draft.gameId] = draft
    }
    override fun delete(gameId: String) {
        drafts.remove(gameId)
    }
}

/** 存到 App 的檔案（`filesDir/edit-drafts/{gameId}.json`）的簡單實作；資料庫做好後換掉 */
class FileEditDraftStore(context: Context) : EditDraftStore {
    private val dir = File(context.filesDir, "edit-drafts").apply { mkdirs() }

    override fun load(gameId: String): EditDraft? {
        val file = File(dir, "$gameId.json")
        if (!file.exists()) return null
        return try {
            val json = JSONObject(file.readText())
            EditDraft(
                gameId = gameId,
                baseChartRev = json.getInt("baseChartRev"),
                rangeStartMs = json.getLong("rangeStartMs"),
                rangeEndMs = json.getLong("rangeEndMs"),
                chart = ChartJson.decode(json.getString("chart")),
                savedAtMs = json.getLong("savedAtMs"),
            )
        } catch (_: Exception) {
            file.delete()
            null
        }
    }

    override fun save(draft: EditDraft) {
        val json = JSONObject()
            .put("baseChartRev", draft.baseChartRev)
            .put("rangeStartMs", draft.rangeStartMs)
            .put("rangeEndMs", draft.rangeEndMs)
            .put("chart", ChartJson.encode(draft.chart))
            .put("savedAtMs", draft.savedAtMs)
        File(dir, "${draft.gameId}.json").writeText(json.toString())
    }

    override fun delete(gameId: String) {
        File(dir, "$gameId.json").delete()
    }
}

/**
 * 存檔後最佳紀錄標「關卡改過」（F4、M-09）。S1 清單、S7 結算、S14 準備開始三處都用這裡的字和判斷，寫法才會一樣。
 * 最佳紀錄記拿到時的 `chart_rev`（`best_record.score_chart_rev`），和遊戲現在的不同就是改過。
 */
object ChartChanged {
    const val LABEL = "關卡改過"

    fun isChanged(scoreChartRev: Int, gameChartRev: Int): Boolean = scoreChartRev != gameChartRev

    /** 存檔後的提示多一句（design S8〈存檔〉） */
    const val SAVE_NOTICE_SUFFIX = "最佳紀錄會標「關卡改過」"
}

/** `song_uri` 字串和解碼用的來源互轉：App 內建的歌（示範歌曲）存成 `asset:路徑` */
object SongSources {
    private const val ASSET_PREFIX = "asset:"

    fun encode(source: com.ruru.rubato.audio.AudioSource): String? = when (source) {
        is com.ruru.rubato.audio.AudioSource.ContentUri -> source.uri.toString()
        is com.ruru.rubato.audio.AudioSource.Asset -> ASSET_PREFIX + source.path
        is com.ruru.rubato.audio.AudioSource.FilePath -> source.path
    }

    fun decode(text: String): com.ruru.rubato.audio.AudioSource = when {
        text.startsWith(ASSET_PREFIX) -> com.ruru.rubato.audio.AudioSource.Asset(text.removePrefix(ASSET_PREFIX))
        else -> com.ruru.rubato.audio.AudioSource.ContentUri(android.net.Uri.parse(text))
    }
}
