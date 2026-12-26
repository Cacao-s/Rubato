package com.ruru.rubato.db

import com.ruru.rubato.core.analysis.SongPrint
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.core.difficulty.Difficulty
import com.ruru.rubato.core.edit.EditState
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

    fun list(): List<GameListItem> = db.transactionWithResult {
        val bests = HashMap<String, HashMap<PlaySpeed, BestRecord>>()
        for (row in db.bestRecordQueries.allBests().executeAsList()) {
            val speed = PlaySpeed.of(row.speed) ?: continue
            bests.getOrPut(row.game_id, ::HashMap)[speed] = row.toModel()
        }
        val speed = PlaySpeed.of(db.settingsQueries.settingsRow().executeAsOneOrNull()?.speed) ?: PlaySpeed.NORMAL
        db.gameQueries.gameList().executeAsList().map { item(it, bests[it.id].orEmpty(), speed) }
    }

    private fun item(row: GameList, bests: Map<PlaySpeed, BestRecord>, defaultSpeed: PlaySpeed) =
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
            bests = bests,
            ownSpeed = PlaySpeed.of(row.speed),
            defaultSpeed = defaultSpeed,
        )

    fun count(): Int = db.gameQueries.countGames().executeAsOne().toInt()

    /** 分享用：整列（含譜面）。清單查詢不讀譜面，所以另外一條 */
    fun row(id: String): Game? = db.gameQueries.gameById(id).executeAsOneOrNull()

    fun chart(id: String): StoredChart? =
        db.gameQueries.chartById(id).executeAsOneOrNull()?.let { StoredChart(it.chart_json, it.chart_rev.toInt()) }

    /** 建立（S4 完成，D-50）：一個交易新增一列，`chart_rev` = 1 */
    fun create(
        song: SongRef?,
        rangeStartMs: Long,
        rangeEndMs: Long,
        chart: Chart,
        nowMs: Long,
        id: String = UUID.randomUUID().toString(),
        label: SongLabel? = null,
        print: SongPrint? = null,
    ): String {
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
                speed = null,
                song_print = print?.text,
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

    /** 這個遊戲自己的速度；null 是照設定 */
    fun setSpeed(id: String, speed: PlaySpeed?) {
        db.gameQueries.setSpeed(speed?.percent?.toLong(), id)
        bump()
    }

    fun songPrint(id: String): SongPrint? =
        db.gameQueries.songPrintById(id).executeAsOneOrNull()?.song_print?.let(SongPrint::parse)

    fun setSongPrint(id: String, print: SongPrint) {
        db.gameQueries.setSongPrint(print.text, id)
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
     * [offsetMs] 是新的歌裡每一刻晚多少，關卡、草稿、指紋一起移動；`chart_rev` 不變。
     * 回傳 [Reassigned]：另外換了幾個、原本的位置（舊位置沒人用就釋放權限）。
     */
    fun reassignSong(id: String, song: SongRef, offsetMs: Long = 0): Reassigned {
        val oldUri = db.gameQueries.songUriById(id).executeAsOneOrNull()?.song_uri
        var others = 0
        db.transaction {
            if (offsetMs != 0L) {
                val ids = if (oldUri == null) listOf(id) else db.gameQueries.idsBySongUri(oldUri).executeAsList()
                for (game in ids) shift(game, offsetMs)
            }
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

    private fun shift(id: String, offsetMs: Long) {
        val row = db.gameQueries.gameById(id).executeAsOneOrNull() ?: return
        val moved = row.level().shifted(offsetMs) ?: return
        val derived = GameDerived.of(moved.chart, moved.rangeStartMs, moved.rangeEndMs)
        db.gameQueries.moveChart(
            chartJson = ChartJson.encode(moved.chart),
            rangeStartMs = moved.rangeStartMs,
            rangeEndMs = moved.rangeEndMs,
            print = row.song_print?.let(SongPrint::parse)?.shifted(offsetMs)?.text,
            difficulty = derived.difficulty.toLong(),
            tap = derived.tap.toLong(),
            hold = derived.hold.toLong(),
            line = derived.line.toLong(),
            maxSimul = derived.maxSimul.toLong(),
            derivedVersion = Difficulty.FORMULA_VERSION.toLong(),
            id = id,
        )
        val drafts = DbEditDraftStore(db)
        val draft = drafts.load(id) ?: return
        val state = EditState(draft.chart, draft.rangeStartMs, draft.rangeEndMs).shifted(offsetMs)
        if (state == null) {
            drafts.delete(id)
        } else {
            drafts.save(draft.copy(rangeStartMs = state.rangeStartMs, rangeEndMs = state.rangeEndMs, chart = state.chart))
        }
    }
}

fun Game.level(): EditState = EditState(ChartJson.decode(chart_json), range_start_ms, range_end_ms)

class Reassigned(val others: Int, val oldUri: String?)
