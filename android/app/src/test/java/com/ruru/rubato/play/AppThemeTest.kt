package com.ruru.rubato.play

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppThemeTest {
    @Test
    fun `theme_id 空的或找不到時用第一套`() {
        assertEquals(AppTheme.starTrail, AppTheme.byId(null))
        assertEquals(AppTheme.starTrail, AppTheme.byId("star_trail"))
        assertEquals(AppTheme.firstSnow, AppTheme.byId("theme_2"))
    }

    @Test
    fun `主題 id 不帶顯示名稱也不帶亮暗`() {
        for (theme in AppTheme.all) {
            assertTrue(theme.id, Regex("theme_[0-9]+").matches(theme.id))
        }
    }

    @Test
    fun `初雪的打擊音效是約 70 毫秒的 16 位元 WAV`() {
        val file = File("src/main/assets/themes/theme_2/hit.wav")
        val wav = parseWav16(file.readBytes())!!
        assertEquals(1, wav.channelCount)
        val ms = wav.samples.size * 1000 / wav.sampleRate
        assertTrue("ms=$ms", ms in 50..80)
        assertTrue(wav.samples.any { it.toInt() != 0 })
    }

    @Test
    fun `不是 WAV 的檔案回 null`() {
        assertNull(parseWav16(ByteArray(64)))
    }
}
