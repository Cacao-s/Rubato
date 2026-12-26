package com.ruru.rubato.create

import android.os.Bundle
import com.ruru.rubato.edit.SongSources

class PendingGeneration(val song: SongInfo, val startMs: Long, val endMs: Long, val gameId: String) {
    fun toBundle() = Bundle().apply {
        putString("uri", SongSources.encode(song.source))
        putString("kind", song.sourceKind)
        putString("title", song.title)
        putString("artist", song.artist)
        putString("file", song.fileName)
        putString("tag", song.tagTitle)
        putLong("duration", song.durationMs)
        putLong("start", startMs)
        putLong("end", endMs)
        putString("game", gameId)
    }

    companion object {
        const val KEY = "generating"

        fun from(bundle: Bundle): PendingGeneration? {
            val uri = bundle.getString("uri") ?: return null
            val song = SongInfo(
                source = SongSources.decode(uri),
                title = bundle.getString("title"),
                artist = bundle.getString("artist"),
                durationMs = bundle.getLong("duration"),
                fileName = bundle.getString("file"),
                tagTitle = bundle.getString("tag"),
                sourceKind = bundle.getString("kind") ?: return null,
            )
            return PendingGeneration(song, bundle.getLong("start"), bundle.getLong("end"), bundle.getString("game") ?: return null)
        }
    }
}
