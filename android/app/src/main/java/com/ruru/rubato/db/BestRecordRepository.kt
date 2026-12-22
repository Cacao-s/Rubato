package com.ruru.rubato.db

import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.edit.ChartChanged

/** 玩完一局之後最佳紀錄怎麼變（F4、data-model〈最佳紀錄〉） */
enum class BestOutcome {
    /** 第一次玩：S7 顯示「NEW」，不列之前的 */
    FIRST,

    /** 破紀錄：S7 顯示「NEW 新紀錄！」並列之前的最佳 */
    NEW_RECORD,

    /** 分數一樣、而且最佳是改關卡前拿的：只更新版本，「關卡改過」消失，不顯示 NEW */
    REFRESHED,

    /** 沒破紀錄 */
    UNCHANGED,
}

class BestUpdate(val outcome: BestOutcome, val previous: BestRecord?, val current: BestRecord, val chartChanged: Boolean)

/** 最佳紀錄的規則（不碰資料庫，好測） */
object BestRecordRule {
    fun apply(existing: BestRecord?, summary: ScoreSummary, chartRev: Int): BestUpdate {
        if (existing == null) {
            val record = BestRecord(summary.score, summary.rank, summary.maxCombo, chartRev)
            return BestUpdate(BestOutcome.FIRST, null, record, chartChanged = false)
        }
        val maxCombo = maxOf(existing.maxCombo, summary.maxCombo)
        return when {
            summary.score > existing.score -> BestUpdate(
                BestOutcome.NEW_RECORD,
                existing,
                BestRecord(summary.score, summary.rank, maxCombo, chartRev),
                chartChanged = false,
            )
            summary.score == existing.score && ChartChanged.isChanged(existing.scoreChartRev, chartRev) -> BestUpdate(
                BestOutcome.REFRESHED,
                existing,
                existing.copy(maxCombo = maxCombo, scoreChartRev = chartRev),
                chartChanged = false,
            )
            else -> BestUpdate(
                BestOutcome.UNCHANGED,
                existing,
                existing.copy(maxCombo = maxCombo),
                chartChanged = ChartChanged.isChanged(existing.scoreChartRev, chartRev),
            )
        }
    }
}

class BestRecordRepository(private val db: RubatoDatabase, private val games: GameRepository) {
    fun get(gameId: String): BestRecord? = db.bestRecordQueries.bestByGame(gameId).executeAsOneOrNull()?.let {
        BestRecord(it.score, Rank.entries.firstOrNull { rank -> rank.code == it.rank }, it.max_combo.toInt(), it.score_chart_rev.toInt())
    }

    /** 玩完一局（到 S7）才呼叫；試玩、提前結束不動（F3）。同一個交易讀、算、寫 */
    fun record(gameId: String, summary: ScoreSummary): BestUpdate? {
        var update: BestUpdate? = null
        db.transaction {
            val chartRev = db.gameQueries.chartById(gameId).executeAsOneOrNull()?.chart_rev?.toInt() ?: return@transaction
            val result = BestRecordRule.apply(get(gameId), summary, chartRev)
            val best = result.current
            db.bestRecordQueries.upsertBest(gameId, best.score, (best.rank ?: summary.rank).code, best.maxCombo.toLong(), best.scoreChartRev.toLong())
            update = result
        }
        if (update != null) games.bumpExternal()
        return update
    }
}
