package com.ruru.rubato.library

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.demo.DemoSong
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 捲動清單時同一首歌的封面不重讀（一張 2.5 MB 的封面每次出現都要重解），留著的總量有上限 */
@RunWith(AndroidJUnit4::class)
class CoverLoaderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "covers").apply { mkdirs() }

    @Test
    fun coverIsReadOnce() = runBlocking {
        val song = song("with-cover", cover = 1_000)
        val first = load(song)
        assertNotNull(first)
        assertTrue("縮到清單用得到的大小：${first!!.width}", first.width in 320..639)
        song.delete()
        assertSame(first, load(song))
        assertSame(first, CoverLoader.loaded(uri(song)))
    }

    @Test
    fun missingSongIsReadAgain() = runBlocking {
        val song = song("comes-back", cover = 400)
        val bytes = song.readBytes()
        song.delete()
        assertNull(load(song))
        song.writeBytes(bytes)
        assertNotNull("權限給了、檔案回來了就要看得到", load(song))
        song.delete()
        Unit
    }

    @Test
    fun oldCoversMakeRoom() = runBlocking {
        val first = song("first", cover = 600)
        load(first)
        for (number in 0 until 40) song("more-$number", cover = 600).let { load(it); it.delete() }
        assertNull("40 張 600×600 約 55 MB，超過上限", CoverLoader.loaded(uri(first)))
        assertEquals(600, load(first)!!.width)
        first.delete()
        Unit
    }

    private suspend fun load(song: File): ImageBitmap? = CoverLoader.load(context, uri(song))

    private fun uri(song: File) = Uri.fromFile(song).toString()

    private fun song(name: String, cover: Int): File {
        val jpeg = ByteArrayOutputStream().also {
            Bitmap.createBitmap(cover, cover, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray()
        val picture = byteArrayOf(0) + "image/jpeg".toByteArray() + byteArrayOf(0, 3, 0) + jpeg
        val frame = "APIC".toByteArray() + ByteBuffer.allocate(6).putInt(picture.size).putShort(0).array() + picture
        val size = ByteArray(4) { (frame.size shr (21 - 7 * it) and 0x7f).toByte() }
        val demo = context.assets.open(DemoSong.SONG_ASSET).use { it.readBytes() }
        return File(folder, "$name.mp3").apply { writeBytes("ID3".toByteArray() + byteArrayOf(3, 0, 0) + size + frame + demo) }
    }
}
