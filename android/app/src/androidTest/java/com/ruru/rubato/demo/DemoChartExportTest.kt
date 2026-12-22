package com.ruru.rubato.demo

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.create.GenerationPipeline
import com.ruru.rubato.create.SongInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private const val TAG = "DemoChartExport"

/**
 * 重產示範歌曲的預設譜面（F7）：用正式流程（解碼 → 訊號分析 → AI 模型 → `ChartGenerator`）產生，
 * 寫到 App 的外部檔案資料夾。產生器改版後在模擬器跑這支，再拉回來蓋掉 `assets/demo/demo-chart.json`：
 *
 * ```
 * adb -s <模擬器> pull /sdcard/Android/data/com.ruru.rubato/files/demo-chart.json app/src/main/assets/demo/
 * ```
 */
@RunWith(AndroidJUnit4::class)
class DemoChartExportTest {
    @Test
    fun exportDemoChart() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val song = SongInfo(DemoSong.source, DemoSong.TITLE, DemoSong.ARTIST, DemoSong.DURATION_MS)
        val generated = GenerationPipeline(context).run(song, DemoSong.RANGE_START_MS, DemoSong.RANGE_END_MS) { _, _ -> }
        val chart = generated.song.chart
        val out = File(context.getExternalFilesDir(null), "demo-chart.json")
        out.writeText(ChartJson.encode(chart))

        val playable = chart.playableNotes(DemoSong.RANGE_START_MS, DemoSong.RANGE_END_MS)
        Log.i(
            TAG,
            "wrote ${out.absolutePath}: bpm=${chart.timing.bpm} sweep=${chart.sweep.periodMs}ms " +
                "counts=${generated.counts} difficulty=${generated.song.difficulty} " +
                "maxSimul=${ChartStats.maxSimultaneous(playable)} candidates=${chart.notes.count { !it.enabled }} " +
                "decode=${generated.decodeMs}ms analysis=${generated.analysisMs}ms model=${generated.modelMs}ms " +
                "problems=${generated.modelProblems}",
        )
        assertTrue(generated.modelProblems.toString(), generated.modelProblems.isEmpty())
        assertTrue(playable.isNotEmpty())
    }
}
