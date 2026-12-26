package com.ruru.rubato.ui

import android.accessibilityservice.AccessibilityService
import android.media.AudioManager
import android.os.Bundle
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.create.PendingGeneration
import com.ruru.rubato.create.SongInfo
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.demo.DemoSong
import com.ruru.rubato.library.PickMode
import com.ruru.rubato.prepare.PrepareAlert
import com.ruru.rubato.prototype.DemoChart
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GameFlowTest {
    private val context = AppDriver.instrumentation.targetContext

    /** 從「準備開始」重新指定音樂，換好了還說找不到這首歌、這次沒有聲音，要回清單再進來一次才好 */
    @Test
    fun fb20261226d_aSongPickedAgainFromGetReadyIsUsedRightAway() = AppDriver.run {
        val gone = SongRef("content://${context.packageName}.fileprovider/shared/gone.mp3", SongKind.MEDIA_STORE, DemoSong.TITLE, DemoSong.ARTIST, "gone.mp3", DemoSong.DURATION_MS)
        val id = vm.games.create(gone, DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS, DemoChart.build(), 1L)
        val copy = File(File(context.cacheDir, "shared").apply { mkdirs() }, "again.mp3")
        try {
            context.assets.open("demo/demo-song.mp3").use { from -> copy.outputStream().use { from.copyTo(it) } }
            waitUntil("新遊戲在清單") { vm.list.any { it.id == id } }
            onMain { vm.openPrepare(id) }
            waitUntil("找不到音樂") { vm.prepare?.alerts?.firstOrNull() == PrepareAlert.MissingMusic }
            val before = vm.prepare
            onMain {
                vm.openReassignPicker(id)
                vm.onSongPicked(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy), SongKind.MEDIA_STORE)
            }
            waitUntil("選好歌") { vm.mismatchPrompt != null || vm.prepare !== before }
            onMain { vm.confirmMismatch() }
            waitUntil("重新讀完") { vm.prepare !== before && vm.prepare?.loaded == true }
            assertFalse("換好歌還說找不到音樂", vm.prepare!!.alerts.contains(PrepareAlert.MissingMusic))
        } finally {
            onMain { vm.go(Screen.GAMES) }
            vm.games.delete(id)
            copy.delete()
        }
    }

    /** 校正延遲按了「開始」以後按返回，整個 App 被關掉 */
    @Test
    fun fb20261226e_backWhileCalibratingLeavesTheCalibrationNotTheApp() = AppDriver.run {
        val audio = context.getSystemService(AudioManager::class.java)
        val volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)
        try {
            onMain { vm.go(Screen.CALIBRATE) }
            click(R.string.calibration_start)
            waitFor(R.string.calibration_tap_along)
            AppDriver.instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Thread.sleep(1_500)
            assertEquals("App 還開著", Lifecycle.State.RESUMED, scenario.state)
            assertEquals(Screen.GAMES, vm.screen)
        } finally {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
        }
    }

    @Test
    fun theDemoSongCanBeRestoredAfterItIsDeleted() = AppDriver.run {
        val demos = vm.list.filter { it.isDemo }
        demos.forEach { game -> onMain { vm.deleteGame(game.id) } }
        waitUntil("示範歌刪掉") { vm.canRestoreDemo }
        onMain {
            vm.openSettings()
            vm.restoreDemoSong()
            vm.restoreDemoSong()
        }
        waitUntil("示範歌回來") { vm.message != null }
        assertEquals("連按兩下也只放一首", 1, vm.games.list().count { it.isDemo })
        assertFalse(vm.canRestoreDemo)
        assertEquals(vm.list.single { it.isDemo }.id, vm.selectedId)
        assertEquals(R.string.s9_demo_restored, vm.message?.text?.id)
    }

    private fun pending(id: String) = PendingGeneration(
        SongInfo(AudioSource.Asset("demo/demo-song.mp3"), DemoSong.TITLE, DemoSong.ARTIST, DemoSong.DURATION_MS, "demo-song.mp3", DemoSong.TITLE, SongKind.ASSET),
        startMs = 0, endMs = 15_000, gameId = id,
    )

    private fun AppDriver.reopened(work: PendingGeneration): AppViewModel =
        onMain { AppViewModel(context.applicationContext as android.app.Application, SavedStateHandle(mapOf(PendingGeneration.KEY to work.toBundle()))) }

    /** 開 App 的 Intent 誰都送得進來，裡面的資料不能當成我們自己存的「產生到一半」 */
    @Test
    fun anotherAppCannotStartAGeneration() = AppDriver.run(
        Bundle().apply { putBundle(PendingGeneration.KEY, pending(UUID.randomUUID().toString()).toBundle()) },
    ) {
        assertEquals(Screen.GAMES, vm.screen)
        assertFalse(vm.generationInterrupted)
    }

    /** 產生到一半系統把 App 收掉：回來從頭跑，不用重新選歌和範圍（D-60） */
    @Test
    fun aGenerationKilledByTheSystemStartsOverAndSaysSo() = AppDriver.run {
        val id = UUID.randomUUID().toString()
        try {
            val again = reopened(pending(id))
            assertEquals(Screen.GENERATE, again.screen)
            assertTrue(again.generationInterrupted)
            assertEquals(0L to 15_000L, again.rangeStartMs to again.rangeLengthMs)
            waitUntil("重新產生完", seconds = 120) { again.generation is GenerationUi.Done }
            assertEquals(id, again.createdGameId)
            assertEquals(id, again.selectedId)
            assertEquals(1, vm.games.list().count { it.id == id })
        } finally {
            vm.games.delete(id)
        }
    }

    /** 背景已經做完才被收掉：不能再做一個一樣的 */
    @Test
    fun aGenerationThatFinishedInTheBackgroundIsNotRepeated() = AppDriver.run {
        val id = vm.games.create(null, DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS, DemoChart.build(), 1L)
        try {
            val again = reopened(pending(id))
            waitUntil("回清單") { again.screen == Screen.GAMES }
            assertEquals(id, again.selectedId)
        } finally {
            vm.games.delete(id)
        }
    }

    @Test
    fun cancellingAGenerationKeepsTheRangeAndLeavesNoGame() = AppDriver.run {
        val id = UUID.randomUUID().toString()
        val again = reopened(pending(id))
        waitUntil("產生中") { (again.generation as? GenerationUi.Running)?.progress?.let { it > 0f } == true }
        onMain { again.cancelGenerate() }
        assertEquals(Screen.RANGE, again.screen)
        assertEquals(15_000L, again.rangeLengthMs)
        Thread.sleep(1_000)
        assertNull(vm.games.list().firstOrNull { it.id == id })
    }

    @Test
    fun backFromTheRangeGoesToTheSongListNotTheGames() = AppDriver.run {
        val copy = File(File(context.cacheDir, "shared").apply { mkdirs() }, "range.mp3")
        try {
            context.assets.open("demo/demo-song.mp3").use { from -> copy.outputStream().use { from.copyTo(it) } }
            onMain {
                vm.openSongPicker(PickMode.NewGame)
                vm.onSongPicked(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy), SongKind.MEDIA_STORE)
            }
            waitUntil("選範圍") { vm.screen == Screen.RANGE }
            waitFor(R.string.s3_title)
            AppDriver.instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            waitUntil("回到選歌") { vm.screen == Screen.SONG_PICK }
        } finally {
            copy.delete()
        }
    }
}
