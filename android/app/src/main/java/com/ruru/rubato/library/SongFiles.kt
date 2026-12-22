package com.ruru.rubato.library

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.edit.SongSources

/** 歌讀不讀得到（S1、S14 執行時查，不存，data-model〈歌和遊戲的對應〉） */
object SongAccess {
    fun isReadable(context: Context, songUri: String?): Boolean {
        if (songUri == null) return false
        return when (val source = SongSources.decode(songUri)) {
            is AudioSource.Asset -> try {
                context.assets.openFd(source.path).close()
                true
            } catch (_: Exception) {
                false
            }
            is AudioSource.ContentUri -> try {
                context.contentResolver.openAssetFileDescriptor(source.uri, "r")?.use { true } ?: false
            } catch (_: Exception) {
                false
            }
            is AudioSource.FilePath -> java.io.File(source.path).canRead()
        }
    }
}

/** 封面（UQ-08）：執行時從 MP3 標籤讀，沒有就回 null，畫面用預設圖 */
object CoverLoader {
    private const val MAX_EDGE = 320

    fun load(context: Context, songUri: String?): ImageBitmap? {
        if (songUri == null) return null
        val retriever = MediaMetadataRetriever()
        return try {
            when (val source = SongSources.decode(songUri)) {
                is AudioSource.Asset -> context.assets.openFd(source.path).use {
                    retriever.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                is AudioSource.ContentUri -> retriever.setDataSource(context, source.uri)
                is AudioSource.FilePath -> retriever.setDataSource(source.path)
            }
            val bytes = retriever.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= MAX_EDGE && bounds.outHeight / (sample * 2) >= MAX_EDGE) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }
}

/** 檔案挑選器選的歌要長期存取權限（D-09）；每個 App 有上限：Android 10 以下 128 筆、11 以上 512 筆 */
object UriPermissions {
    val limit: Int get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) 512 else 128

    /** 接近上限就提醒（S2：建議改用音樂清單） */
    fun isNearLimit(context: Context): Boolean = used(context) >= limit * 9 / 10

    fun used(context: Context): Int = context.contentResolver.persistedUriPermissions.size

    /** 回傳 false 是沒拿到（上限滿了或這個來源不給長期權限）；還是可以建立遊戲，只是之後可能找不到音樂 */
    fun take(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        false
    }

    /** 沒有別的遊戲在用這個位置時釋放（刪除、重新指定之後） */
    fun release(context: Context, songUri: String?) {
        if (songUri == null || songUri.startsWith("asset:")) return
        try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(songUri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
    }
}

/** 歌對不上（D-70、design S16）：歌名或長度和關卡記的不一樣 */
data class SongMismatch(val titleDiffers: Boolean, val durationDiffers: Boolean)

object SongMatch {
    /** 長度差超過這個值就提醒；容許值試玩定（design S16），先用 2 秒 */
    const val DURATION_TOLERANCE_MS = 2_000L

    /** 歌名只比兩邊都有標籤的（去前後空白、不分大小寫）；有一邊沒有，就只比長度 */
    fun check(oldTitle: String?, oldDurationMs: Long, newTagTitle: String?, newDurationMs: Long): SongMismatch? {
        val titleDiffers = oldTitle != null && newTagTitle != null && !oldTitle.trim().equals(newTagTitle.trim(), ignoreCase = true)
        val durationDiffers = kotlin.math.abs(oldDurationMs - newDurationMs) > DURATION_TOLERANCE_MS
        return if (titleDiffers || durationDiffers) SongMismatch(titleDiffers, durationDiffers) else null
    }
}
