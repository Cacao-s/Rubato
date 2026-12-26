package com.ruru.rubato.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.ruru.rubato.core.analysis.SongPrint
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.edit.EditState
import com.ruru.rubato.core.share.LevelFile
import com.ruru.rubato.core.share.LevelFileCodec
import com.ruru.rubato.core.share.LevelFileException
import com.ruru.rubato.core.share.LevelFileProblem
import com.ruru.rubato.core.share.LevelSong
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.SongLabel
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.library.SongVerdict
import java.io.File

/** 要送出去的關卡檔：預設檔名「歌名.rubato」和內容 */
class BuiltLevel(val fileName: String, val bytes: ByteArray)

/** 匯入畫面（S12）的狀態：讀進來的關卡、玩家選的歌、匯入完成的遊戲 */
class ImportDraft(val level: LevelFile) {
    var song: SongRef? by mutableStateOf(null)

    /** 手機裡已經有同一首歌的遊戲，自動帶入時記那個遊戲的歌名（顯示「你已經有…，會另外新增一個」） */
    var sameSongTitle: String? by mutableStateOf(null)
    var createdId: String? by mutableStateOf(null)
    var busy: Boolean by mutableStateOf(false)

    /** 選的歌和關卡的歌比對的結果；還沒選歌、正在比對是 null */
    var verdict: SongVerdict? by mutableStateOf(null)
    var listening: Boolean by mutableStateOf(false)

    val label: SongLabel = SongLabel(level.song.title, level.song.artist, level.song.fileName, level.song.durationMs)
    val state: EditState get() = EditState(level.chart, level.rangeStartMs, level.rangeEndMs)

    /** 給「每一刻都晚 [offsetMs]」的歌用的關卡 */
    fun shifted(offsetMs: Long): LevelFile {
        if (offsetMs == 0L) return level
        val moved = state.shifted(offsetMs) ?: return level
        return level.copy(
            song = level.song.copy(print = level.song.print?.shifted(offsetMs)),
            rangeStartMs = moved.rangeStartMs,
            rangeEndMs = moved.rangeEndMs,
            chart = moved.chart,
        )
    }
}

/** S12 的檔案進出：把一個遊戲做成關卡檔（分享或存檔），讀朋友的關卡檔（D-16）。會碰檔案，在背景執行緒呼叫 */
class LevelTransfer(private val context: Context, private val games: GameRepository) {
    fun build(gameId: String, nowMs: Long): BuiltLevel? {
        val row = games.row(gameId) ?: return null
        val file = LevelFile(
            appVersion = appVersion(),
            exportedAt = nowMs,
            song = LevelSong(row.song_title, row.song_artist, row.song_file_name, row.song_duration_ms, row.song_print?.let(SongPrint::parse)),
            rangeStartMs = row.range_start_ms,
            rangeEndMs = row.range_end_ms,
            chart = ChartJson.decode(row.chart_json),
        )
        val label = row.song_title ?: row.song_file_name?.substringBeforeLast('.') ?: "rubato"
        return BuiltLevel(LevelFileCodec.defaultFileName(label), LevelFileCodec.encode(file).toByteArray(Charsets.UTF_8))
    }

    fun writeTo(uri: Uri, level: BuiltLevel) {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("cannot open $uri")
        stream.use { it.write(level.bytes) }
    }

    /** 「傳給朋友」：寫到 `cacheDir/shared/`，用 FileProvider 給系統分享畫面 */
    fun shareIntent(level: BuiltLevel): Intent {
        val dir = File(context.cacheDir, SHARE_DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, level.fileName).apply { writeBytes(level.bytes) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = MIME
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** 讀朋友給的檔案：最多讀 [LevelFileCodec.MAX_BYTES] 加 1 個位元組，超過就不是關卡檔；讀不到也當成壞了 */
    fun read(uri: Uri): LevelFile {
        val bytes = try {
            val stream = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot open $uri")
            stream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (out.size() <= LevelFileCodec.MAX_BYTES) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: java.io.IOException) {
            throw LevelFileException(LevelFileProblem.NOT_LEVEL, "cannot read the file", e)
        } catch (e: SecurityException) {
            throw LevelFileException(LevelFileProblem.NOT_LEVEL, "cannot read the file", e)
        }
        return LevelFileCodec.decode(bytes)
    }

    private fun appVersion(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    } catch (_: Exception) {
        ""
    }

    companion object {
        const val SHARE_DIR = "shared"
        const val MIME = "application/octet-stream"
    }
}
