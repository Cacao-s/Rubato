package com.ruru.rubato.share

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.core.share.LevelFileException
import com.ruru.rubato.core.share.LevelFileProblem
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.prototype.DemoChart
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** S12：把 DB 裡的遊戲做成關卡檔、寫檔、分享用的 FileProvider、再讀回來 */
@RunWith(AndroidJUnit4::class)
class LevelTransferTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val games = GameRepository(RubatoDb.get(context))
    private val transfer = LevelTransfer(context, games)

    private fun newGame(): String = games.create(
        SongRef("content://media/external/audio/media/9", SongKind.MEDIA_STORE, "Song Z", "Artist Z", "z.mp3", 200_000),
        DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS, DemoChart.build(), System.currentTimeMillis(),
    )

    @Test
    fun buildWriteAndReadBack() {
        val id = newGame()
        try {
            val built = transfer.build(id, 1234L)!!
            assertEquals("Song Z.rubato", built.fileName)
            val out = File(context.getExternalFilesDir(null), "export-test.rubato")
            transfer.writeTo(Uri.fromFile(out), built)
            val level = transfer.read(Uri.fromFile(out))
            assertEquals("Song Z", level.song.title)
            assertEquals(200_000L, level.song.durationMs)
            assertEquals(DemoChart.RANGE_END_MS, level.rangeEndMs)
        } finally {
            games.delete(id)
        }
    }

    @Test
    fun shareIntentUsesFileProviderUriThatCanBeRead() {
        val id = newGame()
        try {
            val chooser = transfer.shareIntent(transfer.build(id, 1L)!!)
            val send = chooser.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)!!
            val uri = send.getParcelableExtra<Uri>(android.content.Intent.EXTRA_STREAM)!!
            assertTrue(uri.toString().startsWith("content://${context.packageName}.fileprovider/"))
            assertNotNull(transfer.read(uri))
        } finally {
            games.delete(id)
        }
    }

    @Test
    fun readingAJunkFileIsReportedAsNotALevel() {
        val junk = File(context.cacheDir, "junk.rubato").apply { writeText("nope") }
        assertEquals(LevelFileProblem.NOT_LEVEL, assertThrows(LevelFileException::class.java) { transfer.read(Uri.fromFile(junk)) }.problem)
        assertEquals(
            LevelFileProblem.NOT_LEVEL,
            assertThrows(LevelFileException::class.java) { transfer.read(Uri.fromFile(File(context.cacheDir, "missing.rubato"))) }.problem,
        )
    }
}
