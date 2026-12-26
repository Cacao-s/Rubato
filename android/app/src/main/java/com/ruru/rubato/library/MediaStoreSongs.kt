package com.ruru.rubato.library

import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.ruru.rubato.audio.SongTypes

/** 音樂清單裡的一首（S2，D-09）：[uri] 是 MediaStore 的 content URI，存進 `song_uri`，`song_source` 是 `media_store` */
data class DeviceSong(
    val uri: String,
    val title: String?,
    val artist: String?,
    val durationMs: Long,
    val fileName: String?,
) {
    val displayTitle: String get() = title?.takeIf { it.isNotBlank() } ?: fileName?.substringBeforeLast('.').orEmpty()
}

/** 讀音樂清單要的權限：Android 13 起 `READ_MEDIA_AUDIO`，以下 `READ_EXTERNAL_STORAGE`（D-09） */
object AudioPermission {
    val name: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            android.Manifest.permission.READ_MEDIA_AUDIO
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun isGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED
}

/** 用 MediaStore 列出手機裡 App 播得出來的歌（[SongTypes]，F1）。會碰資料庫，在背景執行緒呼叫 */
object MediaStoreSongs {
    private val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.MIME_TYPE,
    )

    private const val SELECTION =
        "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND " +
            "${MediaStore.Audio.Media.IS_ALARM} = 0 AND ${MediaStore.Audio.Media.DURATION} > 0"

    fun query(context: Context): List<DeviceSong> {
        val songs = mutableListOf<DeviceSong>()
        val cursor = context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            SELECTION,
            null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
        ) ?: return emptyList()
        cursor.use {
            val id = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val title = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artist = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val duration = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val name = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val type = it.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            while (it.moveToNext()) {
                if (!SongTypes.isPlayable(it.getString(type), it.getString(name))) continue
                songs += DeviceSong(
                    uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it.getLong(id)).toString(),
                    title = it.getString(title),
                    artist = it.getString(artist)?.takeIf { value -> value != MediaStore.UNKNOWN_STRING },
                    durationMs = it.getLong(duration),
                    fileName = it.getString(name),
                )
            }
        }
        return songs
    }
}

/** S2 的三種用途（design S2）：標題不同；後兩種把同名的歌排最上面、標「可能是這首」 */
sealed interface PickMode {
    data object NewGame : PickMode
    data class Reassign(val gameId: String, val label: com.ruru.rubato.db.SongLabel) : PickMode
    data class ImportFind(val label: com.ruru.rubato.db.SongLabel) : PickMode

    /** 找歌的線索：重新指定、匯入找歌才有 */
    val hint: com.ruru.rubato.db.SongLabel?
        get() = when (this) {
            NewGame -> null
            is Reassign -> label
            is ImportFind -> label
        }
}

/** S2 清單的搜尋、排序、標記（純函式，單元測試用） */
object SongListing {
    data class Row(val song: DeviceSong, val created: Boolean, val maybe: Boolean)

    /** 搜尋歌名或歌手（不分大小寫）；有線索時同名的排最前面（保持原本順序） */
    fun rows(
        songs: List<DeviceSong>,
        query: String,
        createdUris: Set<String>,
        hint: com.ruru.rubato.db.SongLabel?,
    ): List<Row> {
        val needle = query.trim()
        val hintTitle = hint?.title?.trim()?.takeIf { it.isNotEmpty() } ?: hint?.fileName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
        val rows = songs
            .filter { needle.isEmpty() || it.displayTitle.contains(needle, ignoreCase = true) || it.artist?.contains(needle, ignoreCase = true) == true }
            .map { song ->
                Row(
                    song = song,
                    created = song.uri in createdUris,
                    maybe = hintTitle != null && song.displayTitle.trim().equals(hintTitle, ignoreCase = true),
                )
            }
        return rows.filter { it.maybe } + rows.filter { !it.maybe }
    }
}
