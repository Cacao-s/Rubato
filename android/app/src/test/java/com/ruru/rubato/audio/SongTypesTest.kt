package com.ruru.rubato.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongTypesTest {
    @Test
    fun everySupportedExtensionIsTakenWhateverTheSystemCallsIt() {
        for (name in listOf("a.mp3", "a.m4a", "a.aac", "a.mp4", "a.m4b", "a.wav", "a.wave", "a.flac", "a.ogg", "a.oga", "a.opus", "a.webm", "A.B.MP3")) {
            assertTrue(name, SongTypes.isPlayable("application/octet-stream", name))
            assertTrue(name, SongTypes.isPlayable(null, name))
        }
    }

    @Test
    fun theTypeIsEnoughWhenTheNameSaysNothing() {
        for (type in listOf("audio/mpeg", "audio/mp4", "audio/aac", "audio/aac-adts", "audio/x-wav", "audio/flac", "audio/ogg", "application/ogg", "audio/opus", "audio/webm", "video/webm", "video/mp4", "Audio/MPEG")) {
            assertTrue(type, SongTypes.isPlayable(type, null))
            assertTrue(type, SongTypes.isPlayable(type, "download"))
        }
    }

    @Test
    fun otherFilesAreNot() {
        assertFalse(SongTypes.isPlayable("audio/midi", "a.mid"))
        assertFalse(SongTypes.isPlayable("audio/x-ms-wma", "a.wma"))
        assertFalse(SongTypes.isPlayable("audio/amr", "voice.amr"))
        assertFalse(SongTypes.isPlayable("text/plain", "mp3"))
        assertFalse(SongTypes.isPlayable(null, null))
    }

    @Test
    fun protectedSongsAreKnownByName() {
        assertTrue(SongTypes.isProtected("Song.M4P"))
        assertFalse(SongTypes.isProtected("Song.m4a"))
        assertFalse(SongTypes.isPlayable("audio/mp4", "Song.m4p"))
    }
}
