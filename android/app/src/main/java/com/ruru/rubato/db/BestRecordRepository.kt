package com.ruru.rubato.db

import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.edit.ChartChanged
import java.util.UUID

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
    fun get(gameId: String, speed: PlaySpeed): BestRecord? =
        db.bestRecordQueries.bestByGame(gameId, speed.percent.toLong()).executeAsOneOrNull()?.toModel()

    fun exists(gameId: String): Boolean = db.bestRecordQueries.bestExists(gameId).executeAsOne()

    /** 玩完一局（到 S7）才呼叫；試玩、提前結束不動（F3）。同一個交易寫最佳紀錄和這一局的紀錄 */
    fun record(gameId: String, speed: PlaySpeed, summary: ScoreSummary, nowMs: Long): BestUpdate? {
        val update = db.transactionWithResult {
            val chartRev = db.gameQueries.chartById(gameId).executeAsOneOrNull()?.chart_rev ?: return@transactionWithResult null
            val result = BestRecordRule.apply(get(gameId, speed), summary, chartRev.toInt())
            val best = result.current
            db.bestRecordQueries.upsertBest(
                gameId, speed.percent.toLong(), best.score, (best.rank ?: summary.rank).code, best.maxCombo.toLong(), best.scoreChartRev.toLong(),
            )
            db.playRecordQueries.insertPlay(
                Play_record(
                    id = UUID.randomUUID().toString(),
                    game_id = gameId,
                    played_at = nowMs,
                    chart_rev = chartRev,
                    speed = speed.percent.toLong(),
                    score = summary.score,
                    rank = summary.rank.code,
                    max_combo = summary.maxCombo.toLong(),
                    perfect = summary.perfect.toLong(),
                    great = summary.great.toLong(),
                    good = summary.good.toLong(),
                    miss = summary.miss.toLong(),
                ),
            )
            result
        }
        if (update != null) games.bumpExternal()
        return update
    }
}

internal fun Best_record.toModel() =
    BestRecord(score, Rank.entries.firstOrNull { it.code == rank }, max_combo.toInt(), score_chart_rev.toInt())
