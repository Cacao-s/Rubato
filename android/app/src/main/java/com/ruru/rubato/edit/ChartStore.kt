package com.ruru.rubato.edit

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.NoteCounts

/**
 * 修改關卡要讀的一個遊戲（data-model〈game〉）。資料庫版是 `db/DbChartStore`：[gameId] 是 `game.id`、[chart] 是 `chart_json` 解開的、[chartRev] 是 `chart_rev`。
 */
data class StoredGame(
    val gameId: String,
    /** `song_title`，沒有就用 `song_file_name`（不含副檔名），都沒有是 null */
    val title: String?,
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
    /** `song_title`：MP3 標籤裡的歌名，沒有標籤是 null；S33 比對歌對不對得上時只比有標籤的（D-70） */
    val songTagTitle: String? = null,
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

/**
 * 存檔後最佳紀錄標「關卡改過」（F4、M-09）。S1 清單、S7 結算、S14 準備開始三處都用這裡的字和判斷，寫法才會一樣。
 * 最佳紀錄記拿到時的 `chart_rev`（`best_record.score_chart_rev`），和遊戲現在的不同就是改過。
 */
object ChartChanged {
    fun isChanged(scoreChartRev: Int, gameChartRev: Int): Boolean = scoreChartRev != gameChartRev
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
