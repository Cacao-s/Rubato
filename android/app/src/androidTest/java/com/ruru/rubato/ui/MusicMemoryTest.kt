package com.ruru.rubato.ui

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.MainActivity
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.demo.DemoSong
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** 解碼好的音樂一分鐘約 10 MB，算在 App 的 heap 上限裡（192～256 MB）：用不到的不能留著，離開畫面就不能再讀 */
@RunWith(AndroidJUnit4::class)
class MusicMemoryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun leavingPrepareStopsReadingTheSong() = withApp { vm ->
        withGame(vm, copies = 20, lengthMs = 60_000) { id ->
            instrumentation.runOnMainSync { vm.openPrepare(id) }
            val prepare = vm.prepare!!
            waitUntil("關卡讀好") { prepare.chart != null }
            Thread.sleep(500)
            instrumentation.runOnMainSync { vm.go(Screen.GAMES) }
            assertNotNull("離開後 1 秒內停下來", runBlocking { withTimeoutOrNull(1_000) { prepare.job!!.join() } })
        }
    }

    @Test
    fun fb20261226b_editorCanBeOpenedAgainAndAgain() = withApp { vm ->
        withGame(vm, copies = 3, lengthMs = AppViewModel.MAX_LENGTH_MS) { id ->
            repeat(12) {
                instrumentation.runOnMainSync { vm.openEditor(id) }
                waitUntil("進 S8") { vm.editor != null }
                Thread.sleep(300)
                instrumentation.runOnMainSync { vm.editor!!.requestExit() }
                waitUntil("回 S1") { vm.screen == Screen.GAMES && vm.editor == null }
            }
        }
    }

    private fun withGame(vm: AppViewModel, copies: Int, lengthMs: Long, body: (String) -> Unit) {
        val context = instrumentation.targetContext
        val file = File(context.cacheDir, "long.mp3")
        val demo = context.assets.open(DemoSong.SONG_ASSET).use { it.readBytes() }
        file.outputStream().use { out -> repeat(copies) { out.write(demo) } }
        val durationMs = copies * DemoSong.DURATION_MS
        val startMs = durationMs - lengthMs
        val demoChart = DemoSong.loadChart(context)
        val chart = demoChart.copy(
            analyzed = listOf(demoChart.analyzed.first().copy(startMs = startMs, endMs = durationMs)),
            notes = listOf(TapNote(startMs + 1_000, 0.5, importance = 0.5)),
        )
        val id = vm.games.create(
            SongRef(Uri.fromFile(file).toString(), SongKind.DOCUMENT, "long", null, file.name, durationMs),
            startMs, durationMs, chart, System.currentTimeMillis(),
        )
        try {
            waitUntil("清單") { vm.list.any { it.id == id } }
            body(id)
        } finally {
            vm.games.delete(id)
            file.delete()
        }
    }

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
}
