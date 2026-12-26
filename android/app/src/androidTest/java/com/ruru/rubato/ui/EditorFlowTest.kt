package com.ruru.rubato.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruru.rubato.audio.AudioInterruptionMonitor.Interruption
import com.ruru.rubato.audio.AudioInterruptionMonitor.Reason
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.core.edit.SnapDivision
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.demo.DemoSong
import com.ruru.rubato.edit.EditorController
import com.ruru.rubato.edit.SongState
import com.ruru.rubato.play.PlayPhase
import com.ruru.rubato.prototype.DemoChart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditorFlowTest {
    private val buds = OutputDevice(OutputKind.BLUETOOTH, "Buds")

    private fun withEditor(endMs: Long = DemoChart.RANGE_END_MS, body: AppDriver.(EditorController, String) -> Unit) = AppDriver.run {
        val song = SongRef(com.ruru.rubato.db.DemoSongRef.URI, SongKind.ASSET, DemoSong.TITLE, DemoSong.ARTIST, "demo-song.mp3", DemoSong.DURATION_MS)
        val id = vm.games.create(song, DemoChart.RANGE_START_MS, endMs, DemoChart.build(), 1L)
        try {
            onMain { vm.openEditor(id) }
            waitUntil("歌讀完") { vm.editor?.songState == SongState.Ready }
            body(vm.editor!!, id)
        } finally {
            onMain { vm.play?.let { it.quit(); vm.exitPlay() }; vm.editor?.discardAndLeave() }
            vm.games.delete(id)
        }
    }

    /** 試玩完要停在結束的地方，才能馬上改剛剛覺得不對的那一段（WD-16） */
    @Test
    fun aTrialStartsAtThePlayheadAndComesBackWhereItEnded() = withEditor { editor, _ ->
        val from = DemoChart.RANGE_START_MS + 5_000
        onMain { editor.seekTo(from); editor.requestTrial() }
        val trial = vm.play!!
        assertTrue(trial.isTrial)
        assertEquals(editor.timeMs, trial.song.rangeStartMs)
        assertEquals(DemoChart.RANGE_END_MS, trial.song.rangeEndMs)
        waitUntil("試玩過了開頭") { trial.audio.songTimeAt(System.nanoTime()) / 1000 > trial.song.rangeStartMs + 500 }
        onMain { trial.pause() }
        waitUntil("回到修改") { vm.screen == Screen.EDIT }
        assertTrue("停在 ${editor.timeMs}", editor.timeMs >= trial.song.rangeStartMs + 500)
        assertEquals(trial.pausedAtMs, editor.timeMs.toDouble(), 1.0)
    }

    @Test
    fun aCallDuringATrialGoesBackToTheEditorWithoutThePauseMenu() = withEditor { editor, _ ->
        onMain { editor.requestTrial() }
        val trial = vm.play!!
        waitUntil("開始試玩") { trial.phase == PlayPhase.Playing }
        onMain { trial.onInterrupted(Interruption(Reason.FOCUS_LOSS_TRANSIENT, null)) }
        waitUntil("回到修改") { vm.screen == Screen.EDIT && vm.play == null }
    }

    /** 沒停的話，拔掉耳機音樂會從喇叭放出來，來電時音樂和鈴聲一起響，換裝置後畫面和聲音差一個延遲（D-37） */
    @Test
    fun unpluggingANewOutputOrACallStopsTheEditorAndSaysWhy() = withEditor { editor, _ ->
        for (reason in listOf(Reason.BECOMING_NOISY, Reason.OUTPUT_CHANGED, Reason.FOCUS_LOSS, Reason.FOCUS_LOSS_TRANSIENT)) {
            onMain { editor.play() }
            assertTrue(editor.playing)
            onMain { editor.onInterrupted(Interruption(reason, buds)) }
            assertFalse("$reason", editor.playing)
            assertNotNull(editor.notice)
        }
    }

    @Test
    fun playingAgainAtTheEndStartsOver() = withEditor { editor, _ ->
        onMain { editor.seekTo(DemoChart.RANGE_END_MS); editor.play() }
        assertTrue("從頭播，停在 ${editor.timeMs}", editor.timeMs < DemoChart.RANGE_START_MS + 1_000)
    }

    /** 範圍的結尾只碰到最後一趟一下下，畫面停在前一趟，這時也算在結尾 */
    @Test
    fun playingAgainAtTheEndStartsOverWhenTheLastPassIsTooShortToShow() = withEditor(DemoChart.RANGE_START_MS + 26_100) { editor, _ ->
        onMain { editor.seekTo(DemoChart.RANGE_START_MS + 26_100); editor.play() }
        assertTrue("從頭播，停在 ${editor.timeMs}", editor.timeMs < DemoChart.RANGE_START_MS + 1_000)
    }

    @Test
    fun theSnapChoiceIsRememberedAndLeavingSelectsTheGame() = withEditor { editor, id ->
        val before = vm.device.editSnap
        try {
            onMain { editor.chooseSnap(SnapDivision.THIRD); editor.requestExit() }
            waitUntil("回到清單") { vm.screen == Screen.GAMES }
            assertEquals(id, vm.selectedId)
            onMain { vm.openEditor(id) }
            waitUntil("再打開") { vm.editor != null }
            assertEquals(SnapDivision.THIRD, vm.editor!!.snap)
        } finally {
            vm.device.editSnap = before
        }
    }
}
