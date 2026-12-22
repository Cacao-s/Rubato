package com.ruru.rubato.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeDurationTest {
    private val restoredZh = "還原完成：30 個遊戲。找不到音樂的遊戲，點進去重新指定歌；延遲校正和觸控測試不在備份裡，換了手機要重做"
    private val restoredEn = "Restore finished: 30 games. For games with no music, open them and pick the song again. " +
        "Latency calibration and the touch test aren’t in a backup, so redo them on a new phone."

    @Test
    fun shortNoticeStaysTheMinimum() {
        assertEquals(NoticeDuration.MIN_MS, NoticeDuration.millis("音樂換好了"))
        assertEquals(NoticeDuration.MIN_MS, NoticeDuration.millis("Music updated"))
    }

    @Test
    fun restoreNoticeStaysLongerInBothLanguages() {
        for (text in listOf(restoredZh, restoredEn)) {
            val ms = NoticeDuration.millis(text)
            assertTrue("$ms ms: $text", ms in 7_000L..NoticeDuration.MAX_MS)
        }
    }

    @Test
    fun chineseCharactersCountMoreThanLetters() {
        assertTrue(NoticeDuration.millis("字".repeat(30)) > NoticeDuration.millis("a".repeat(30)))
    }

    @Test
    fun neverLongerThanTheMaximum() {
        assertEquals(NoticeDuration.MAX_MS, NoticeDuration.millis("字".repeat(500)))
    }
}
