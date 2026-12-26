package com.ruru.rubato.ui

import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruru.rubato.R
import com.ruru.rubato.core.analysis.SongPrint
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.share.LevelFileCodec
import com.ruru.rubato.db.Game
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.edit.SongState
import com.ruru.rubato.library.SongMismatch
import com.ruru.rubato.library.SongVerdict
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.share.LevelTransfer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** Another copy of a song often starts a little earlier or later; the level has to move with it. */
@RunWith(AndroidJUnit4::class)
class SongAlignmentTest {
    private val context = AppDriver.instrumentation.targetContext
    private val folder = File(context.cacheDir, "shared")
    private val firstNote = DemoChart.build().notes[0].t

    @Before
    fun clean() {
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After
    fun cleanUp() {
        folder.deleteRecursively()
    }

    /** Notes without a steady beat, 44 seconds of them, whose beginning is [laterMs] into the file. */
    private fun sound(name: String, seed: Int, laterMs: Int = 0, lengthMs: Int = 44_000 + laterMs): Uri {
        val random = Random(seed)
        val mono = FloatArray((44_000 + maxOf(laterMs, 0)) * RATE / 1000)
        var at = 0.0
        while (at < 44) {
            val pitch = 220.0 + random.nextInt(24) * 40
            val length = 0.08 + random.nextDouble() * 0.3
            val loud = 0.1 + random.nextDouble() * 0.4
            val start = ((at + laterMs / 1000.0) * RATE).toInt()
            for (i in 0 until (length * RATE).toInt()) {
                if (start + i in mono.indices) mono[start + i] += (loud * (1 - i / (length * RATE)) * sin(2 * PI * pitch * i / RATE)).toFloat()
            }
            at += 0.09 + random.nextDouble() * 0.35
        }
        val frames = lengthMs * RATE / 1000
        val file = ByteBuffer.allocate(44 + frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        file.put("RIFF".toByteArray()).putInt(36 + frames * 2).put("WAVEfmt ".toByteArray()).putInt(16)
        file.putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(frames * 2)
        for (i in 0 until frames) file.putShort(((mono.getOrElse(i) { 0f }).coerceIn(-1f, 1f) * 32767).toInt().toShort())
        File(folder, "$name.wav").writeBytes(file.array())
        return uri(name)
    }

    private fun uri(name: String): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(folder, "$name.wav"))

    private fun AppDriver.oneGame(name: String = "Song"): String {
        val song = SongRef(uri(name).toString(), SongKind.MEDIA_STORE, "Song", null, "$name.wav", 44_000)
        val id = vm.games.create(song, DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS, DemoChart.build(), 1L)
        waitUntil("the game is listed") { vm.list.any { it.id == id } }
        return id
    }

    private fun AppDriver.reassign(id: String, to: Uri) {
        onMain {
            vm.openReassignPicker(id)
            vm.onSongPicked(to, SongKind.MEDIA_STORE)
        }
        waitUntil("compared") { !vm.loadingSong }
    }

    private fun Game.firstNote(): Long = ChartJson.decode(chart_json).notes[0].t

    private fun assertNear(what: String, expected: Long, actual: Long) = assertTrue("$what: $actual, not $expected", abs(actual - expected) <= 5)

    private fun playing(body: AppDriver.() -> Unit) = AppDriver.run {
        val before = vm.games.list().map { it.id }.toSet()
        try {
            body()
        } finally {
            onMain { vm.go(Screen.GAMES) }
            vm.games.list().map { it.id }.filter { it !in before }.forEach(vm.games::delete)
        }
    }

    @Test
    fun anotherCopyOfTheSongMovesTheLevelWithoutAsking() = playing {
        sound("Song", seed = 1)
        val id = oneGame()
        reassign(id, sound("Song (other rip)", seed = 1, laterMs = 640, lengthMs = 48_000))
        assertNull("the length differs, but it is the same recording", vm.mismatchPrompt)
        assertEquals(R.string.s1_msg_reassigned_aligned, vm.message?.text?.id)
        val row = vm.games.row(id)!!
        assertNear("first note", firstNote + 640, row.firstNote())
        assertEquals(row.firstNote() - firstNote, row.range_start_ms)
        assertEquals(1L, row.chart_rev)
        assertEquals("the print moved along", row.firstNote() - firstNote, SongPrint.parse(row.song_print!!)!!.startMs)
    }

    @Test
    fun gamesOfTheSameFileMoveTogetherWithTheirDrafts() = playing {
        sound("Song", seed = 1)
        val first = oneGame()
        val second = oneGame()
        onMain { vm.openEditor(second) }
        waitUntil("editor") { vm.editor?.songState == SongState.Ready }
        val editor = vm.editor!!
        onMain {
            editor.touchDown(0.5, editor.page.yAtTime(400))
            editor.touchUp()
            editor.onHostStopped()
        }
        assertTrue(editor.isDirty)
        val copy = sound("Copy", seed = 1, laterMs = -1_200)
        onMain {
            editor.requestReassign()
            vm.onSongPicked(copy, SongKind.MEDIA_STORE)
        }
        waitUntil("back in the editor") { !vm.loadingSong && vm.screen == Screen.EDIT }
        assertEquals(R.string.s1_msg_reassigned_others_aligned, vm.message?.text?.id)
        for (id in listOf(first, second)) assertNear("first note", firstNote - 1_200, vm.games.row(id)!!.firstNote())
        assertNear("last note of the draft", DemoChart.build().notes.maxOf { it.t } - 1_200, editor.state.chart.notes.maxOf { it.t })
        assertTrue(editor.isDirty)
        onMain { editor.undo() }
        assertNear("undo stays lined up", firstNote - 1_200, editor.state.playable[0].t)
    }

    @Test
    fun aRecordingThatSoundsDifferentIsAskedAboutEvenWithTheSameName() = playing {
        sound("Song", seed = 1)
        val id = oneGame()
        onMain { vm.openPrepare(id) }
        waitUntil("loaded") { vm.prepare?.loaded == true }
        waitUntil("the print is made while preparing") { vm.games.row(id)!!.song_print != null }
        val print = vm.games.row(id)!!.song_print
        onMain { vm.go(Screen.GAMES) }
        reassign(id, sound("Other", seed = 2))
        assertEquals(SongMismatch(titleDiffers = false, durationDiffers = false, soundDiffers = true), vm.mismatchPrompt?.mismatch)
        onMain { vm.confirmMismatch() }
        waitUntil("used anyway") { vm.message != null }
        assertEquals(R.string.s1_msg_reassigned, vm.message?.text?.id)
        val row = vm.games.row(id)!!
        assertEquals(firstNote, row.firstNote())
        assertEquals("still the print of the song the level was made for", print, row.song_print)
    }

    private fun AppDriver.share(id: String): Uri {
        val transfer = LevelTransfer(context, vm.games)
        val file = File(folder, "friend.rubato")
        runBlocking { vm.levelFileName(id) }
        file.writeBytes(transfer.build(id, 1L)!!.bytes)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    @Test
    fun aLevelOfAFriendIsLinedUpWithMyCopy() = playing {
        sound("Song", seed = 1)
        val id = oneGame()
        val file = share(id)
        val shared = LevelFileCodec.decode(File(folder, "friend.rubato").readBytes())
        assertNotNull(shared.song.print)
        val mine = sound("Mine", seed = 1, laterMs = 230)
        onMain { vm.onLevelFilePicked(file) }
        waitUntil("listened") { vm.importDraft?.verdict != null }
        assertEquals("the game it came from is on this phone", SongVerdict.Fits(0), vm.importDraft?.verdict)
        onMain {
            vm.openImportSongPicker()
            vm.onSongPicked(mine, SongKind.MEDIA_STORE)
        }
        waitUntil("compared") { !vm.loadingSong }
        val draft = vm.importDraft!!
        assertNull(vm.mismatchPrompt)
        assertEquals(Screen.IMPORT_LEVEL, vm.screen)
        val moved = draft.verdict!!.offsetMs
        assertNear("offset", 230, moved)
        onMain { vm.confirmImport(withSong = true) }
        waitUntil("imported") { draft.createdId != null }
        val row = vm.games.row(draft.createdId!!)!!
        assertEquals(moved, row.range_start_ms)
        assertEquals(DemoChart.RANGE_END_MS + moved, row.range_end_ms)
        assertEquals(firstNote + moved, row.firstNote())
        assertEquals(shared.song.print!!.startMs + moved, SongPrint.parse(row.song_print!!)!!.startMs)
    }

    @Test
    fun importingWithoutASongKeepsTheLevelAsItWasMade() = playing {
        sound("Song", seed = 1)
        val id = oneGame()
        val file = share(id)
        onMain { vm.deleteGame(id) }
        waitUntil("deleted") { vm.list.none { it.id == id } }
        onMain { vm.onLevelFilePicked(file) }
        waitUntil("read") { vm.importDraft != null }
        onMain { vm.confirmImport(withSong = false) }
        waitUntil("imported") { vm.importDraft?.createdId != null }
        val copy = vm.importDraft!!.createdId!!
        assertNotNull(vm.games.row(copy)!!.song_print)
        assertEquals(firstNote, vm.games.row(copy)!!.firstNote())
        onMain { vm.closeImport() }
        reassign(copy, sound("Later", seed = 1, laterMs = 3_000))
        assertNull(vm.mismatchPrompt)
        assertNear("first note", firstNote + 3_000, vm.games.row(copy)!!.firstNote())
    }

    private companion object {
        const val RATE = 22_050
    }
}
