package com.ruru.rubato.ui

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.MainActivity
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.allocateDirectShorts
import com.ruru.rubato.play.PlayController
import com.ruru.rubato.play.PlayPhase
import com.ruru.rubato.play.PlayableSong
import com.ruru.rubato.prototype.DemoChart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 暫停中 Activity 重建（換語言、深淺色、字級；manifest 沒設 configChanges）之後按「繼續」（修正 I）。
 * 修正 I 之前遊玩畫面拆掉時就把播放器釋放了，這一局卻留在 ViewModel 裡，按「繼續」閃退
 * （`IllegalStateException: player released`）。現在這一局和播放器一起留著，離開遊玩才釋放。
 *
 * 歌是當場做的 35 秒靜音（有音樂的路徑，走 MusicPlayer），不用外部音檔、不會出聲。
 */
@RunWith(AndroidJUnit4::class)
class PlayRecreateTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun pausedGameResumesAfterActivityIsRecreated() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val vm = viewModelOf(scenario)
            instrumentation.runOnMainSync { vm.beginPlay(silentSong(), gameId = null, songUri = null, hasMusic = true) }
            val controller: PlayController = vm.play!!
            waitUntil("開始玩") { controller.phase == PlayPhase.Playing }
            Thread.sleep(PLAY_MS)
            instrumentation.runOnMainSync { controller.pause() }
            assertTrue(controller.phase is PlayPhase.Paused)

            scenario.recreate()

            assertSame("重建後是同一個 ViewModel", vm, viewModelOf(scenario))
            assertSame("重建後還是同一局", controller, vm.play)
            instrumentation.runOnMainSync { controller.resume() }
            assertEquals(PlayPhase.Playing, controller.phase)
            assertTrue("重建時不釋放播放器", musicThreadAlive())
            Thread.sleep(PLAY_MS)

            instrumentation.runOnMainSync {
                controller.quit()
                vm.exitPlay()
            }
            assertNull(vm.play)
            waitUntil("離開遊玩後播放器釋放") { !musicThreadAlive() }
        }
    }

    private fun viewModelOf(scenario: ActivityScenario<MainActivity>): AppViewModel {
        var vm: AppViewModel? = null
        scenario.onActivity { vm = ViewModelProvider(it)[AppViewModel::class.java] }
        return vm!!
    }

    private fun silentSong(): PlayableSong {
        val frames = SAMPLE_RATE * SONG_SECONDS
        val samples = allocateDirectShorts(frames * DecodedPcm.CHANNELS)
        return PlayableSong(
            title = "recreate",
            artist = null,
            pcm = DecodedPcm(SAMPLE_RATE, 0, samples),
            chart = DemoChart.build(),
            rangeStartMs = DemoChart.RANGE_START_MS,
            rangeEndMs = DemoChart.RANGE_END_MS,
            difficulty = 1,
        )
    }

    /** MusicPlayer 的寫入執行緒還在：播放器還沒釋放 */
    private fun musicThreadAlive(): Boolean = Thread.getAllStackTraces().keys.any { it.name == "rubato-music" && it.isAlive }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (!condition()) {
            check(System.nanoTime() < deadline) { "等不到：$what" }
            Thread.sleep(20)
        }
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
        const val SONG_SECONDS = 35
        const val PLAY_MS = 500L
        const val WAIT_NANOS = 5_000_000_000L
    }
}
