package com.ruru.rubato.library

import com.ruru.rubato.db.SongLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongListingTest {
    private fun song(id: Int, title: String?, artist: String? = null, file: String = "f$id.mp3") =
        DeviceSong(uri = "content://media/external/audio/media/$id", title = title, artist = artist, durationMs = 200_000, fileName = file)

    private val songs = listOf(song(1, "Alpha", "Zed"), song(2, "Beta", "Yan"), song(3, "Gamma Live", "Zed"), song(4, null, null, "Delta.mp3"))

    @Test
    fun searchMatchesTitleOrArtistIgnoringCase() {
        assertEquals(listOf(1, 3), SongListing.rows(songs, "zed", emptySet(), null).map { it.song.uri.substringAfterLast('/').toInt() })
        assertEquals(listOf(2), SongListing.rows(songs, " BETA ", emptySet(), null).map { it.song.uri.substringAfterLast('/').toInt() })
        assertTrue(SongListing.rows(songs, "nothing", emptySet(), null).isEmpty())
    }

    @Test
    fun songWithoutTagShowsFileNameWithoutExtension() {
        assertEquals("Delta", songs[3].displayTitle)
        assertEquals(1, SongListing.rows(songs, "delta", emptySet(), null).size)
    }

    @Test
    fun createdMarksSongsWhoseUriIsAlreadyAGame() {
        val rows = SongListing.rows(songs, "", setOf("content://media/external/audio/media/2"), null)
        assertEquals(listOf(false, true, false, false), rows.map { it.created })
    }

    @Test
    fun hintPutsTheSameNamedSongFirstAndMarksIt() {
        val rows = SongListing.rows(songs, "", emptySet(), SongLabel(" beta ", null, null, 200_000))
        assertEquals(listOf(2, 1, 3, 4), rows.map { it.song.uri.substringAfterLast('/').toInt() })
        assertTrue(rows[0].maybe)
        assertFalse(rows[1].maybe)
    }

    @Test
    fun hintFallsBackToFileNameWhenTitleIsMissing() {
        val rows = SongListing.rows(songs, "", emptySet(), SongLabel(null, null, "Delta.mp3", 200_000))
        assertEquals(4, rows.first().song.uri.substringAfterLast('/').toInt())
        assertTrue(rows.first().maybe)
    }

    @Test
    fun withoutHintOrderIsKept() {
        assertEquals(listOf(1, 2, 3, 4), SongListing.rows(songs, "", emptySet(), null).map { it.song.uri.substringAfterLast('/').toInt() })
    }
}
