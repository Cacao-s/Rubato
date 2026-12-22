package com.ruru.rubato.db

/** S8 還沒存檔的整份狀態（`edit_draft`，M-20） */
data class EditDraft(
    val gameId: String,
    val baseChartRev: Int,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val chartJson: String,
    val savedAt: Long,
)

/** 修改草稿的資料庫實作；S8 的 `EditDraftStore` 介面進 main 之後，包一層接上即可 */
class EditDraftRepository(private val db: RubatoDatabase) {
    fun get(gameId: String): EditDraft? = db.editDraftQueries.draftByGame(gameId).executeAsOneOrNull()?.let {
        EditDraft(it.game_id, it.base_chart_rev.toInt(), it.range_start_ms, it.range_end_ms, it.chart_json, it.saved_at)
    }

    fun save(draft: EditDraft) {
        db.editDraftQueries.upsertDraft(
            draft.gameId, draft.baseChartRev.toLong(), draft.rangeStartMs, draft.rangeEndMs, draft.chartJson, draft.savedAt,
        )
    }

    fun delete(gameId: String) {
        db.editDraftQueries.deleteDraft(gameId)
    }
}
