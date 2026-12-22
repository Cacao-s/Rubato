package com.ruru.rubato.db

import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.difficulty.Difficulty
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 範圍內、啟用中的點算出來的衍生欄位（`game.difficulty` 等，D-11） */
data class GameDerived(val difficulty: Int, val tap: Int, val hold: Int, val line: Int, val maxSimul: Int) {
    companion object {
        fun of(chart: Chart, rangeStartMs: Long, rangeEndMs: Long): GameDerived {
            val notes = chart.playableNotes(rangeStartMs, rangeEndMs)
            val counts = ChartStats.counts(notes)
            return GameDerived(
                difficulty = Difficulty.of(notes, rangeStartMs, rangeEndMs),
                tap = counts.tap,
                hold = counts.hold,
                line = counts.line,
                maxSimul = ChartStats.maxSimultaneous(notes).coerceIn(1, 10),
            )
        }
    }
}

/**
 * 遊戲的存取（Repository，不放商業規則）。每次寫完 [dataVersion] 加 1，畫面重查（D-04、data-model〈寫入時機〉）。
 * 查詢和寫入都會碰檔案，在背景執行緒呼叫。
 */
class GameRepository(private val db: RubatoDatabase) {
    private val version = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> get() = version

    private fun bump() {
        version.value = version.value + 1
    }

    /** 同一個資料庫的別的表（最佳紀錄）寫完，清單也要重查 */
    fun bumpExternal() = bump()

    fun list(): List<GameListItem> = db.gameQueries.gameList().executeAsList().map { row ->
        GameListItem(
            id = row.id,
            song = row.song_uri?.let {
                SongRef(it, row.song_source.orEmpty(), row.song_title, row.song_artist, row.song_file_name, row.song_duration_ms)
            },
            rangeStartMs = row.range_start_ms,
            rangeEndMs = row.range_end_ms,
            chartRev = row.chart_rev.toInt(),
            difficulty = row.difficulty.toInt(),
            tapCount = row.tap_count.toInt(),
            holdCount = row.hold_count.toInt(),
            lineCount = row.line_count.toInt(),
            maxSimul = row.max_simul.toInt(),
            createdAt = row.created_at,
            lastPlayedAt = row.last_played_at,
            label = SongLabel(row.song_title, row.song_artist, row.song_file_name, row.song_duration_ms),
            best = row.best_score?.let {
                BestRecord(it, rankOf(row.best_rank), row.best_max_combo?.toInt() ?: 0, row.best_chart_rev?.toInt() ?: 1)
            },
        )
    }

    fun count(): Int = db.gameQueries.gameList().executeAsList().size

    /** 分享用：整列（含譜面）。清單查詢不讀譜面，所以另外一條 */
    fun row(id: String): Game? = db.gameQueries.gameById(id).executeAsOneOrNull()

    fun chart(id: String): StoredChart? =
        db.gameQueries.chartById(id).executeAsOneOrNull()?.let { StoredChart(it.chart_json, it.chart_rev.toInt()) }

    /** 建立（S4 完成，D-50）：一個交易新增一列，`chart_rev` = 1 */
    fun create(song: SongRef?, rangeStartMs: Long, rangeEndMs: Long, chart: Chart, nowMs: Long, id: String = UUID.randomUUID().toString(), label: SongLabel? = null): String {
        val derived = GameDerived.of(chart, rangeStartMs, rangeEndMs)
        val names = song?.let { SongLabel(it.title, it.artist, it.fileName, it.durationMs) } ?: label
        db.gameQueries.insertGame(
            Game(
                id = id,
                song_uri = song?.uri,
                song_source = song?.source,
                song_title = names?.title,
                song_artist = names?.artist,
                song_file_name = names?.fileName,
                song_duration_ms = names?.durationMs ?: rangeEndMs,
                range_start_ms = rangeStartMs,
                range_end_ms = rangeEndMs,
                chart_json = ChartJson.encode(chart),
                chart_rev = 1,
                difficulty = derived.difficulty.toLong(),
                tap_count = derived.tap.toLong(),
                hold_count = derived.hold.toLong(),
                line_count = derived.line.toLong(),
                max_simul = derived.maxSimul.toLong(),
                derived_version = Difficulty.FORMULA_VERSION.toLong(),
                created_at = nowMs,
                last_played_at = null,
            ),
        )
        bump()
        return id
    }

    /** 開始正式遊玩（進 S5）：更新最近玩過（M-10） */
    fun markPlayed(id: String, nowMs: Long) {
        db.gameQueries.markPlayed(nowMs, id)
        bump()
    }

    /** 刪除：最佳紀錄、草稿跟著刪（外鍵 cascade）。回傳原本的歌的位置，讓上層決定要不要釋放長期權限 */
    fun delete(id: String): String? {
        val uri = db.gameQueries.songUriById(id).executeAsOneOrNull()?.song_uri
        db.gameQueries.deleteGame(id)
        bump()
        return uri
    }

    /** 這個位置還有幾個遊戲在用 */
    fun usageOf(songUri: String): Int = db.gameQueries.countBySongUri(songUri).executeAsOne().toInt()

    /**
     * 重新指定音樂（M-04、DQ-01）：這個遊戲的歌換成 [song]；原本指向同一個檔案的其他遊戲一起換。
     * 回傳 [Reassigned]：另外換了幾個、原本的位置（舊位置沒人用就釋放權限）。
     */
    fun reassignSong(id: String, song: SongRef): Reassigned {
        val oldUri = db.gameQueries.songUriById(id).executeAsOneOrNull()?.song_uri
        var others = 0
        db.transaction {
            if (oldUri == null) {
                db.gameQueries.updateSongById(song.uri, song.source, song.title, song.artist, song.fileName, song.durationMs, id)
            } else {
                val sameFile = db.gameQueries.countBySongUri(oldUri).executeAsOne().toInt()
                others = (sameFile - 1).coerceAtLeast(0)
                db.gameQueries.updateSongByUri(song.uri, song.source, song.title, song.artist, song.fileName, song.durationMs, oldUri)
            }
        }
        bump()
        return Reassigned(others, oldUri)
    }

    private fun rankOf(code: String?): Rank? = Rank.entries.firstOrNull { it.code == code }
}

class Reassigned(val others: Int, val oldUri: String?)
