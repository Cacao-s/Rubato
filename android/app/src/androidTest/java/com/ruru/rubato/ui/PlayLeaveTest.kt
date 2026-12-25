package com.ruru.rubato.ui

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.MainActivity
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.allocateDirectShorts
import com.ruru.rubato.play.PlayPhase
import com.ruru.rubato.play.PlayableSong
import com.ruru.rubato.prototype.DemoChart
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** 離開遊玩畫面（提前結束、玩完）時最後一格可能還在畫：不能閃退，音樂也不能留著 */
@RunWith(AndroidJUnit4::class)
class PlayLeaveTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun leavingWhileAFrameIsDrawnDoesNotCrash() = withApp { vm ->
        repeat(20) {
            instrumentation.runOnMainSync { vm.beginPlay(song(endMs = DemoChart.RANGE_END_MS), gameId = null, songUri = null, hasMusic = true) }
            waitUntil("開始玩") { vm.play?.phase == PlayPhase.Playing }
            Thread.sleep(300)
            instrumentation.runOnMainSync {
                vm.play!!.quit()
                vm.exitPlay()
            }
            waitUntil("回到清單") { vm.play == null && vm.screen != Screen.PLAY }
            Thread.sleep(200)
        }
    }

    @Test
    fun resultDoesNotKeepTheMusic() = withApp { vm ->
        instrumentation.runOnMainSync { vm.beginPlay(song(endMs = 1_000), gameId = null, songUri = null, hasMusic = true) }
        waitUntil("結算") { vm.screen == Screen.RESULT }
        assertNull(vm.result!!.song.pcm)
        Thread.sleep(500)
        instrumentation.runOnMainSync { vm.go(Screen.GAMES) }
    }

    private fun song(endMs: Long) = PlayableSong(
        title = "leave", artist = null,
        pcm = DecodedPcm(SAMPLE_RATE, 0, allocateDirectShorts(SAMPLE_RATE * 3 * DecodedPcm.CHANNELS)),
        chart = DemoChart.build(), rangeStartMs = 0, rangeEndMs = endMs, difficulty = 1,
    )

    private fun withApp(body: (AppViewModel) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var vm: AppViewModel? = null
            scenario.onActivity { vm = ViewModelProvider(it)[AppViewModel::class.java] }
            body(vm!!)
        }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 15_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadline) { "等不到：$what" }
            Thread.sleep(20)
        }
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
    }
}
