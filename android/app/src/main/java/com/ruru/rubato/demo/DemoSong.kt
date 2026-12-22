package com.ruru.rubato.demo

import android.content.Context
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.difficulty.Difficulty
import com.ruru.rubato.create.GenerationPipeline
import com.ruru.rubato.play.PlayableSong

/**
 * App 內建的示範歌曲與預設遊戲（F7）：歌和譜面都在 `assets/demo/`，出處與授權見 `shared/licenses/demo-song.txt`。
 * 譜面是用正式流程（[GenerationPipeline]）預先產生的，重產見 androidTest 的 `DemoChartExportTest`。
 * 資料庫和 S1 清單做好之前，先從首頁直接玩；之後它是清單的第一筆。
 */
object DemoSong {
    const val TITLE = "bright song"
    const val ARTIST = "haruta"
    const val SONG_ASSET = "demo/demo-song.mp3"
    const val CHART_ASSET = "demo/demo-chart.json"

    /** 歌長 2:07 */
    const val DURATION_MS = 127_600L

    /** 預設範圍：從頭開始的前 1 分半（F1、WD-30） */
    const val RANGE_START_MS = 0L
    const val RANGE_END_MS = 90_000L

    val source: AudioSource = AudioSource.Asset(SONG_ASSET)

    /** 只讀預先產生好的譜面（放進資料庫用） */
    fun loadChart(context: Context) = context.assets.open(CHART_ASSET).bufferedReader().use { ChartJson.decode(it.readText()) }

    /** 讀譜面、解碼歌（前導到結尾淡出，和產生時留的一樣）。會花幾秒，在背景執行緒呼叫 */
    fun load(context: Context): PlayableSong {
        val chart = loadChart(context)
        val pcm = AudioFileDecoder(context).decode(
            source = source,
            startUs = maxOf(0L, RANGE_START_MS - GenerationPipeline.DECODE_LEAD_MS) * 1000,
            endUs = (RANGE_END_MS + GenerationPipeline.DECODE_TAIL_MS) * 1000,
        )
        val notes = chart.playableNotes(RANGE_START_MS, RANGE_END_MS)
        return PlayableSong(
            title = TITLE,
            artist = ARTIST,
            pcm = pcm,
            chart = chart,
            rangeStartMs = RANGE_START_MS,
            rangeEndMs = RANGE_END_MS,
            difficulty = Difficulty.of(notes, RANGE_START_MS, RANGE_END_MS),
        )
    }
}
