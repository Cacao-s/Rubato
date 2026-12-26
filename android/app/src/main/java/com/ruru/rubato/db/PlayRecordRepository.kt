package com.ruru.rubato.db

import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.core.score.ScoreSummary

/** 每一局玩完的紀錄，新的在前面 */
class PlayRecordRepository(private val db: RubatoDatabase) {
    fun list(): List<PlayRecord> = db.playRecordQueries.playRecords().executeAsList().map { row ->
        PlayRecord(
            id = row.id,
            gameId = row.game_id,
            playedAt = row.played_at,
            speed = PlaySpeed.of(row.speed) ?: PlaySpeed.NORMAL,
            summary = ScoreSummary(
                score = row.score,
                rank = Rank.entries.firstOrNull { it.code == row.rank } ?: Rank.of(row.score),
                maxCombo = row.max_combo.toInt(),
                perfect = row.perfect.toInt(),
                great = row.great.toInt(),
                good = row.good.toInt(),
                miss = row.miss.toInt(),
            ),
            songUri = row.song_uri,
            label = SongLabel(row.song_title, row.song_artist, row.song_file_name, row.song_duration_ms),
        )
    }
}
