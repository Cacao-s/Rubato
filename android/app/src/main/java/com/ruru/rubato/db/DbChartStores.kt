package com.ruru.rubato.db

import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.difficulty.Difficulty
import com.ruru.rubato.edit.ChartSave
import com.ruru.rubato.edit.ChartStore
import com.ruru.rubato.edit.EditDraft
import com.ruru.rubato.edit.EditDraftStore
import com.ruru.rubato.edit.StoredGame

/** S8 讀寫關卡的資料庫版：讀 `game` 表；存檔是一個交易（data-model〈寫入時機〉） */
class DbChartStore(private val db: RubatoDatabase, private val games: GameRepository) : ChartStore {
    override fun load(gameId: String): StoredGame? = db.gameQueries.gameById(gameId).executeAsOneOrNull()?.let {
        StoredGame(
            gameId = it.id,
            title = it.song_title ?: it.song_file_name?.substringBeforeLast('.'),
            artist = it.song_artist,
            songUri = it.song_uri,
            songDurationMs = if (it.song_uri == null) null else it.song_duration_ms,
            songTagTitle = it.song_title,
            chart = ChartJson.decode(it.chart_json),
            rangeStartMs = it.range_start_ms,
            rangeEndMs = it.range_end_ms,
            chartRev = it.chart_rev.toInt(),
        )
    }

    /** 遊戲都由 [GameRepository.create] 建立；這裡只確認它在 */
    override fun create(game: StoredGame) {
        check(db.gameQueries.chartById(game.gameId).executeAsOneOrNull() != null) { "game ${game.gameId} does not exist" }
    }

    override fun save(save: ChartSave): Int {
        var rev = 0
        db.transaction {
            db.gameQueries.saveChart(
                chartJson = ChartJson.encode(save.chart),
                rangeStartMs = save.rangeStartMs,
                rangeEndMs = save.rangeEndMs,
                difficulty = save.difficulty.toLong(),
                tap = save.counts.tap.toLong(),
                hold = save.counts.hold.toLong(),
                line = save.counts.line.toLong(),
                maxSimul = save.maxSimultaneous.coerceIn(1, 10).toLong(),
                derivedVersion = Difficulty.FORMULA_VERSION.toLong(),
                id = save.gameId,
            )
            db.editDraftQueries.deleteDraft(save.gameId)
            rev = db.gameQueries.chartById(save.gameId).executeAsOne().chart_rev.toInt()
        }
        games.bumpExternal()
        return rev
    }
}

/** S8 修改草稿的資料庫版（`edit_draft`，M-20）：每個遊戲最多一份 */
class DbEditDraftStore(private val db: RubatoDatabase) : EditDraftStore {
    override fun load(gameId: String): EditDraft? {
        val row = db.editDraftQueries.draftByGame(gameId).executeAsOneOrNull() ?: return null
        return try {
            EditDraft(gameId, row.base_chart_rev.toInt(), row.range_start_ms, row.range_end_ms, ChartJson.decode(row.chart_json), row.saved_at)
        } catch (_: Exception) {
            db.editDraftQueries.deleteDraft(gameId)
            null
        }
    }

    override fun save(draft: EditDraft) {
        db.editDraftQueries.upsertDraft(
            draft.gameId, draft.baseChartRev.toLong(), draft.rangeStartMs, draft.rangeEndMs, ChartJson.encode(draft.chart), draft.savedAtMs,
        )
    }

    override fun delete(gameId: String) {
        db.editDraftQueries.deleteDraft(gameId)
    }
}
