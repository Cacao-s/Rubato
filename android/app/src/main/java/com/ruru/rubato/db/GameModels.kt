package com.ruru.rubato.db

import com.ruru.rubato.core.Rank
import com.ruru.rubato.edit.ChartChanged

/** 歌的來源代碼（data-model `song_source`）；App 內建的示範歌曲是 [ASSET]，位置見 [DemoSongRef] */
object SongKind {
    const val MEDIA_STORE = "media_store"
    const val DOCUMENT = "document"
    const val ASSET = "asset"
}

/** 一首歌的位置與標籤（`game` 表的歌的六個欄位，M-03） */
data class SongRef(
    val uri: String,
    val source: String,
    val title: String?,
    val artist: String?,
    val fileName: String?,
    val durationMs: Long,
)

/** 歌的歌名、歌手、檔名、長度（沒有選歌的匯入遊戲也有，UQ-05）：S1、S12、S16 顯示和比對用 */
data class SongLabel(val title: String?, val artist: String?, val fileName: String?, val durationMs: Long)

/** 最佳紀錄（`best_record`，F4） */
data class BestRecord(val score: Long, val rank: Rank?, val maxCombo: Int, val scoreChartRev: Int)

/** S1 清單的一列：不含譜面（data-model〈共通規則〉清單查詢不讀 `chart_json`） */
data class GameListItem(
    val id: String,
    val song: SongRef?,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val chartRev: Int,
    val difficulty: Int,
    val tapCount: Int,
    val holdCount: Int,
    val lineCount: Int,
    val maxSimul: Int,
    val createdAt: Long,
    val lastPlayedAt: Long?,
    val best: BestRecord?,
    val label: SongLabel = SongLabel(song?.title, song?.artist, song?.fileName, song?.durationMs ?: rangeEndMs),
) {
    /** 歌名讀不到時用檔名（M-03） */
    val title: String get() = label.title ?: label.fileName?.substringBeforeLast('.') ?: "（沒有歌名）"
    val artist: String? get() = label.artist

    /** 有最佳紀錄、而且關卡在那之後改過（F4、M-09） */
    val chartChanged: Boolean get() = best != null && ChartChanged.isChanged(best.scoreChartRev, chartRev)
    val isDemo: Boolean get() = song?.uri == DemoSongRef.URI
    val playedAt: Long get() = lastPlayedAt ?: createdAt
}

/** 開始玩要用的：譜面和版本 */
data class StoredChart(val chartJson: String, val chartRev: Int)

/** 內建示範歌曲在 `game.song_uri` 的位置（F7）：格式和 S8 的 `SongSources` 一致，不是 content URI，不用長期權限 */
object DemoSongRef {
    const val URI = "asset:demo/demo-song.mp3"
}

enum class ListSort(val code: String) {
    PLAYED("played"),
    CREATED("created"),
    TITLE("title"),
    DIFFICULTY("difficulty"),
    ;

    companion object {
        fun fromCode(code: String?): ListSort = entries.firstOrNull { it.code == code } ?: PLAYED
    }
}

fun List<GameListItem>.sortedBy(sort: ListSort): List<GameListItem> = when (sort) {
    ListSort.PLAYED -> sortedByDescending { it.playedAt }
    ListSort.CREATED -> sortedByDescending { it.createdAt }
    ListSort.TITLE -> sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    ListSort.DIFFICULTY -> sortedByDescending { it.difficulty }
}
