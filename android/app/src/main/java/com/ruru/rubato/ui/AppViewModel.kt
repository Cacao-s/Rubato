package com.ruru.rubato.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ruru.rubato.audio.AudioDecodeException
import com.ruru.rubato.audio.SongUnavailableException
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.difficulty.Difficulty
import com.ruru.rubato.core.generator.NoRhythmException
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.create.GenerationPipeline
import com.ruru.rubato.create.GenerationStage
import com.ruru.rubato.create.Generated
import com.ruru.rubato.create.NotMp3Exception
import com.ruru.rubato.create.SongInfo
import com.ruru.rubato.create.SongInfoLoader
import com.ruru.rubato.demo.DemoSong
import com.ruru.rubato.edit.EditorController
import com.ruru.rubato.edit.FileChartStore
import com.ruru.rubato.edit.FileEditDraftStore
import com.ruru.rubato.edit.SongSources
import com.ruru.rubato.edit.StoredGame
import com.ruru.rubato.play.PlayController
import com.ruru.rubato.play.PlayableSong
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.prototype.PrototypeSettings
import com.ruru.rubato.prototype.PrototypeSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 試玩原型的畫面（簡化版的 S1～S7，加上原型專用的試玩設定、量測） */
enum class Screen { HOME, RANGE, GENERATE, PLAY, RESULT, SETTINGS, MEASURE, APP_SETTINGS, EDIT }

sealed interface GenerationUi {
    data object Idle : GenerationUi
    data class Running(val stage: GenerationStage, val progress: Float) : GenerationUi
    data class Done(val generated: Generated) : GenerationUi

    /** [retryRange]：換一段（回 S3）比換一首有用 */
    data class Failed(val message: String, val retryRange: Boolean) : GenerationUi
}

class ResultUi(val song: PlayableSong, val summary: ScoreSummary)

/**
 * 試玩原型的整個 App 狀態（D-04 的 AppViewModel 之後再照架構做；這裡只求能試玩）。
 * 不寫資料庫：產生的關卡、成績都只留在記憶體。
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = PrototypeSettingsStore(app)

    var settings: PrototypeSettings by mutableStateOf(store.load())
        private set

    var screen: Screen by mutableStateOf(Screen.HOME)
        private set

    var song: SongInfo? by mutableStateOf(null)
        private set

    var rangeStartMs: Long by mutableStateOf(0L)
    var rangeLengthMs: Long by mutableStateOf(DEFAULT_LENGTH_MS)

    /** 首頁的錯誤提示 */
    var message: String? by mutableStateOf(null)
        private set

    var loadingSong: Boolean by mutableStateOf(false)
        private set

    var generation: GenerationUi by mutableStateOf(GenerationUi.Idle)
        private set

    /** 最近一次產生好的關卡（再玩一次用） */
    var prepared: PlayableSong? by mutableStateOf(null)
        private set

    var play: PlayController? by mutableStateOf(null)
        private set

    var result: ResultUi? by mutableStateOf(null)
        private set


    /** S8 修改關卡（沒有資料庫之前，關卡和草稿先存到 App 的檔案） */
    var editor: EditorController? by mutableStateOf(null)
        private set

    private val chartStore = FileChartStore(app)
    private val draftStore = FileEditDraftStore(app)
    private var trialFromEditor: Long? = null

    /** 從結算（S7）或除錯入口進修改；[song] 是玩的那一首 */
    fun openEditor(song: PlayableSong) {
        val gameId = "proto-" + (song.title + song.rangeStartMs).hashCode().toUInt().toString(16)
        val picked = this.song?.takeIf { it.title == song.title }
        val stored = chartStore.load(gameId) ?: StoredGame(
            gameId = gameId,
            title = song.title,
            artist = song.artist,
            songUri = picked?.let { SongSources.encode(it.source) },
            songDurationMs = picked?.durationMs,
            chart = song.chart,
            rangeStartMs = song.rangeStartMs,
            rangeEndMs = song.rangeEndMs,
            chartRev = 1,
        ).also(chartStore::create)
        editor?.release()
        editor = EditorController(
            context = getApplication(),
            scope = viewModelScope,
            game = stored,
            initialPcm = song.pcm,
            chartStore = chartStore,
            draftStore = draftStore,
            draft = draftStore.load(gameId),
            onTrial = { trial, startMs ->
                trialFromEditor = startMs
                startPlay(trial)
            },
            onLeave = {
                editor = null
                screen = Screen.HOME
            },
        )
        screen = Screen.EDIT
    }

    /** 首頁的除錯入口：最近產生的關卡，沒有就用測試譜面（無聲） */
    fun openEditorDebug() {
        val chart = DemoChart.build()
        val demo = PlayableSong(
            title = DemoChart.TITLE,
            artist = null,
            pcm = null,
            chart = chart,
            rangeStartMs = DemoChart.RANGE_START_MS,
            rangeEndMs = DemoChart.RANGE_END_MS,
            difficulty = Difficulty.of(chart.playableNotes(DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS), DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS),
        )
        openEditor(prepared ?: demo)
    }

    /** 切到背景：沒存的修改存成草稿（S8） */
    fun onHostStopped() {
        editor?.onHostStopped()
    }
    private var job: Job? = null

    fun updateSettings(value: PrototypeSettings) {
        settings = value
        store.save(value)
    }

    fun go(target: Screen) {
        message = null
        screen = target
    }

    /** S2：檔案挑選器選好（D-09：ACTION_OPEN_DOCUMENT） */
    fun onSongPicked(uri: Uri?) {
        if (uri == null) return
        message = null
        loadingSong = true
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { SongInfoLoader.load(getApplication(), uri) }
                if (info.durationMs < MIN_LENGTH_MS) {
                    message = "這首歌不到 10 秒，換一首試試"
                    return@launch
                }
                song = info
                rangeStartMs = 0
                rangeLengthMs = minOf(DEFAULT_LENGTH_MS, info.durationMs)
                screen = Screen.RANGE
            } catch (_: NotMp3Exception) {
                message = "目前只支援 MP3"
            } catch (_: Exception) {
                message = "這個檔案讀不出來，換一首試試"
            } finally {
                loadingSong = false
            }
        }
    }

    /** S3「建立」→ S4 */
    fun startGenerate() {
        val info = song ?: return
        job?.cancel()
        generation = GenerationUi.Running(GenerationStage.DECODE, 0f)
        screen = Screen.GENERATE
        val start = rangeStartMs
        val end = rangeStartMs + rangeLengthMs
        job = viewModelScope.launch {
            try {
                val generated = GenerationPipeline(getApplication()).run(info, start, end) { stage, progress ->
                    generation = GenerationUi.Running(stage, progress)
                }
                prepared = generated.song
                generation = GenerationUi.Done(generated)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SongUnavailableException) {
                generation = GenerationUi.Failed("讀不到這首歌", retryRange = false)
            } catch (_: AudioDecodeException) {
                generation = GenerationUi.Failed("這個 MP3 解不開", retryRange = false)
            } catch (_: NoRhythmException) {
                generation = GenerationUi.Failed("這段抓不到節奏", retryRange = true)
            } catch (_: OutOfMemoryError) {
                generation = GenerationUi.Failed("記憶體不夠，範圍短一點再試", retryRange = true)
            } catch (e: Exception) {
                generation = GenerationUi.Failed("產生失敗：${e.javaClass.simpleName}", retryRange = true)
            }
        }
    }

    /** S4「取消」：回 S3，範圍保留 */
    fun cancelGenerate() {
        job?.cancel()
        job = null
        generation = GenerationUi.Idle
        screen = Screen.RANGE
    }

    fun playPrepared() {
        prepared?.let(::startPlay)
    }

    /** 示範歌曲（F7）：內建的歌和預設遊戲，不用選檔、不用產生 */
    fun playDemoSong() {
        if (loadingSong) return
        message = null
        loadingSong = true
        viewModelScope.launch {
            try {
                startPlay(withContext(Dispatchers.IO) { DemoSong.load(getApplication()) })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "示範歌曲讀不出來"
            } finally {
                loadingSong = false
            }
        }
    }

    /** 測試譜面：沒有音樂，固定含點擊、長按、畫線 */
    fun playDemo() {
        val chart = DemoChart.build()
        val notes = chart.playableNotes(DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS)
        startPlay(
            PlayableSong(
                title = DemoChart.TITLE,
                artist = null,
                pcm = null,
                chart = chart,
                rangeStartMs = DemoChart.RANGE_START_MS,
                rangeEndMs = DemoChart.RANGE_END_MS,
                difficulty = Difficulty.of(notes, DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS),
            ),
        )
    }

    fun replay() {
        result?.song?.let(::startPlay)
    }

    /** 遊玩畫面離開（結束、不記成績）：回首頁；音訊在遊玩畫面拆掉時釋放 */
    fun exitPlay() {
        play = null
        val trial = trialFromEditor
        trialFromEditor = null
        if (trial != null && editor != null) {
            editor?.onTrialFinished(trial)
            screen = Screen.EDIT
        } else {
            screen = Screen.HOME
        }
    }

    private fun startPlay(song: PlayableSong) {
        message = null
        play = PlayController(getApplication(), song, settings) { summary ->
            val trial = trialFromEditor
            if (trial != null && editor != null) {
                trialFromEditor = null
                play = null
                editor?.onTrialFinished(trial)
                screen = Screen.EDIT
                return@PlayController
            }
            result = ResultUi(song, summary)
            play = null
            screen = Screen.RESULT
        }
        screen = Screen.PLAY
    }

    companion object {
        /** 預設從頭開始的前 1 分半（F1、WD-30） */
        const val DEFAULT_LENGTH_MS = 90_000L
        const val MIN_LENGTH_MS = 10_000L

        /** 範圍最長 5 分鐘（F1、DQ-02） */
        const val MAX_LENGTH_MS = 300_000L

        fun countsText(song: PlayableSong): String {
            val counts = ChartStats.counts(song.chart.playableNotes(song.rangeStartMs, song.rangeEndMs))
            return "點擊 ${counts.tap} · 長按 ${counts.hold} · 畫線 ${counts.line}"
        }
    }
}
