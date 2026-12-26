package com.ruru.rubato.edit

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.audio.AudioInterruptionMonitor
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.audio.MusicPlayer
import com.ruru.rubato.audio.OutputDeviceTracker
import com.ruru.rubato.audio.SilentSongPlayer
import com.ruru.rubato.audio.SongPlayer
import com.ruru.rubato.audio.SongUnavailableException
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.Waveform
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.edit.AddResult
import com.ruru.rubato.core.edit.ChartEditing
import com.ruru.rubato.core.edit.EditLatency
import com.ruru.rubato.core.edit.EditSession
import com.ruru.rubato.core.edit.EditState
import com.ruru.rubato.core.edit.GestureBuilder
import com.ruru.rubato.core.edit.LineRecorder
import com.ruru.rubato.core.edit.NoteHitTest
import com.ruru.rubato.core.edit.PassPage
import com.ruru.rubato.core.geometry.passIndex
import com.ruru.rubato.core.geometry.passStartMs
import com.ruru.rubato.core.edit.RangePlan
import com.ruru.rubato.core.edit.RangeRules
import com.ruru.rubato.core.edit.SnapDivision
import com.ruru.rubato.core.generator.NoRhythmException
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.create.GenerationStage
import com.ruru.rubato.create.SongInfoLoader
import com.ruru.rubato.library.SongMatch
import com.ruru.rubato.library.SongMismatch
import com.ruru.rubato.play.PlayableSong
import com.ruru.rubato.settings.outputName
import com.ruru.rubato.ui.UiText
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 左欄的模式（design S8）：增加（預設）、減少 */
enum class EditMode { ADD, REMOVE }

enum class EditPanel { NONE, DENSITY, RANGE }

/** 歌的狀態（design S8〈進來、讀取歌曲、離開〉） */
sealed interface SongState {
    /** 背景讀取歌曲，讀完才能播放、慢速、試玩 */
    data class Loading(val progress: Float) : SongState
    data object Ready : SongState

    /** 找不到音樂：照樣可以改，沒有聲音，判定線照樣走 */
    data object Missing : SongState
}

/** 手動加點被擋時畫面標出來的東西：想加的位置紅色虛框、擋到的點標紅 1.5 秒、提示 2 秒 */
class RejectMark(val note: Note, val blockers: List<Note>, val message: UiText, val untilNanos: Long)

/**
 * S33 接著改之前先比對歌對不對得上（D-70）：關卡記的和現在讀到的歌名、長度不同，先出 S16。
 * 歌名是 MP3 標籤裡的，讀不到是 null（畫面顯示「－」）。
 */
class SongMismatchPrompt(
    val recordedTitle: String?,
    val recordedDurationMs: Long,
    val foundTitle: String?,
    val foundDurationMs: Long,
    val mismatch: SongMismatch,
)

/** S31 的「試聽開頭」「試聽結尾」 */
enum class RangePreview { START, END }

/** 改範圍套用到一半的進度（要分析新段落時） */
data class ExtendProgress(val segment: Int, val total: Int, val stage: GenerationStage, val fraction: Float)

/**
 * 修改關卡（S8）一次進來到離開的全部狀態：譜面和復原重做（[EditSession]）、播放、手勢、S30、S31、S32、S33。
 * 動作都在主執行緒；背景工作（讀歌、分析新段落）用 [scope]。畫面讀 Compose 狀態，不用自己通知。
 *
 * 遊玩區畫的是「一趟一頁」（UQ-21）：播放位置 [timeMs] 在哪一趟就畫哪一趟，判定線就是播放位置。
 */
class EditorController(
    private val context: Context,
    private val scope: CoroutineScope,
    game: StoredGame,
    initialPcm: DecodedPcm?,
    private val chartStore: ChartStore,
    private val draftStore: EditDraftStore,
    draft: EditDraft?,
    /** 這個遊戲有最佳紀錄時，存檔提示多一句「最佳紀錄會標『關卡改過』」 */
    private val hasBestRecord: Boolean = false,
    /** 目前輸出裝置要扣的延遲校正（毫秒，和遊玩判定同一個值，從這台手機的偏好設定讀）；參數是現在有沒有音樂 */
    private val compensationMs: (hasMusic: Boolean) -> Int = { 0 },
    private val nanoClock: () -> Long = System::nanoTime,
    private val onTrial: (PlayableSong) -> Unit,
    private val onLeave: () -> Unit,
    /** 「重新指定」「換一首」：走 S2 重新指定用途，選好由 [onSongReassigned] 接回來（design S2、S8） */
    private val onReassign: () -> Unit = {},
    snap: SnapDivision = SnapDivision.DEFAULT,
    private val onSnap: (SnapDivision) -> Unit = {},
) {
    val gameId: String = game.gameId
    val title: String = game.title ?: context.getString(R.string.common_untitled)
    val artist: String? = game.artist
    val displayTitle: String get() = if (artist.isNullOrBlank()) title else "$title - $artist"
    private var songSource: AudioSource? = game.songUri?.let(SongSources::decode)
    private var songDurationMs: Long? = game.songDurationMs
    private var chartRev: Int = game.chartRev

    private var session = EditSession(EditState(game.chart, game.rangeStartMs, game.rangeEndMs))

    /** 還沒決定要不要接著改的草稿（S33）；有值時畫面先出對話框 */
    var pendingDraft: EditDraft? by mutableStateOf(draft?.takeIf { it.baseChartRev == chartRev })
        private set

    private var recordedTagTitle: String? = game.songTagTitle

    /** 正在比對歌對不對得上；比對完才決定出 S16 還是直接出 S33 */
    var checkingSong: Boolean by mutableStateOf(false)
        private set

    /** 對不上時的 S16；玩家選「照樣使用」或換了一首對得上的就清掉 */
    var songMismatch: SongMismatchPrompt? by mutableStateOf(null)
        private set

    /** S33 要出現了嗎：有草稿，而且歌比對完、沒有對不上的待決定 */
    val showDraftDialog: Boolean get() = pendingDraft != null && !checkingSong && songMismatch == null

    private var version by mutableIntStateOf(0)
    private var preview: EditState? by mutableStateOf(null)

    val state: EditState
        get() {
            version
            return preview ?: session.state
        }
    val canUndo: Boolean get() = version >= 0 && session.canUndo
    val canRedo: Boolean get() = version >= 0 && session.canRedo
    val isDirty: Boolean get() = version >= 0 && session.isDirty
    val canSave: Boolean get() = version >= 0 && session.canSave
    val difficultyDelta: Int get() = state.difficulty - session.openedDifficulty

    var mode: EditMode by mutableStateOf(EditMode.ADD)
    var snap: SnapDivision by mutableStateOf(snap)
        private set
    var speed: Float by mutableFloatStateOf(1f)
        private set
    var panel: EditPanel by mutableStateOf(EditPanel.NONE)
        private set
    var showExitDialog: Boolean by mutableStateOf(false)
        private set

    /** 這台手機測到的手指數（還沒測就是 null）；超過的點照樣加，但提示一次（D-67） */
    var maxFingers: Int? = null

    private var crowdedIn: EditState? = null
    private var crowded: List<Long> = emptyList()

    val crowdedTimes: List<Long>
        get() {
            val s = state
            if (s !== crowdedIn) {
                crowdedIn = s
                crowded = CrowdedSpots.times(s.playable, maxFingers)
            }
            return crowded
        }

    fun nextCrowded() {
        CrowdedSpots.next(crowdedTimes, timeMs)?.let(::seekTo)
    }

    /** 播放位置（歌曲毫秒）；播放中由 [tick] 每格更新 */
    var timeMs: Long by mutableLongStateOf(clampToVisible(game.rangeStartMs, session.state))
        private set
    var playing: Boolean by mutableStateOf(false)
        private set

    var songState: SongState by mutableStateOf(if (initialPcm != null) SongState.Ready else if (game.songUri == null) SongState.Missing else SongState.Loading(0f))
        private set
    var waveform: FloatArray? by mutableStateOf(null)
        private set

    var notice: UiText? by mutableStateOf(null)
        private set
    private var noticeUntil = 0L
    var reject: RejectMark? by mutableStateOf(null)
        private set

    /** 手勢進行中的預覽：手指現在會加的那個點 */
    var gesturePreview: Note? by mutableStateOf(null)
        private set

    /** 播放中的畫面時間，每格換一次，讓畫面重畫 */
    var frameTick: Long by mutableLongStateOf(0)
        private set

    private var pcm: DecodedPcm? = initialPcm
    private var player: SongPlayer = initialPcm?.let { MusicPlayer(it) } ?: SilentSongPlayer()
    private var loadJob: Job? = null
    private var extendJob: Job? = null
    private var released = false

    val hasMusic: Boolean get() = songState != SongState.Missing

    /** 範圍最多放寬到歌的長度；不知道長度（匯入沒選歌）就是 null */
    val songDurationLimit: Long? get() = songDurationMs

    /** 遊玩區的高度有幾 dp，換算 dp 和遊玩區比例用；畫面量好就設 */
    var viewHeightDp: Float = 360f

    private val builder: GestureBuilder get() = GestureBuilder(state.chart, snap)

    init {
        if (initialPcm == null && songState is SongState.Loading) loadSong()
        else initialPcm?.let { computeWaveform(it) }
        if (pendingDraft != null) checkSong()
    }

    // ───── S33 之前：比對歌對不對得上（D-70，對不上出 S16） ─────

    private fun checkSong() {
        val source = songSource as? AudioSource.ContentUri
        val recordedDuration = songDurationMs
        if (source == null || recordedDuration == null) {
            songMismatch = null
            return
        }
        checkingSong = true
        scope.launch {
            val prompt = try {
                withContext(Dispatchers.IO) {
                    val info = SongInfoLoader.load(context, source.uri)
                    SongMatch.check(recordedTagTitle, recordedDuration, info.tagTitle, info.durationMs)?.let {
                        SongMismatchPrompt(recordedTagTitle, recordedDuration, info.tagTitle, info.durationMs, it)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            songMismatch = prompt
            checkingSong = false
        }
    }

    /** S16「照樣使用」：用這首歌，接著出 S33 */
    fun keepMismatchedSong() {
        songMismatch = null
    }

    // ───── 播放與時間軸 ─────

    private fun visibleRange(s: EditState): LongRange = PassPage.visibleRange(s.chart.sweep, s.rangeStartMs, s.rangeEndMs)

    /** 看得到的第一趟的趟序（S8 的「第 1 趟」）；標籤的趟數從它算起 */
    val firstPassIndex: Long get() = visibleRange(state).first

    val page: PassPage
        get() {
            val s = state
            val range = visibleRange(s)
            val index = s.chart.sweep.passIndex(timeMs.toDouble()).coerceIn(range.first, range.last)
            return PassPage(s.chart.sweep, index)
        }

    /** 把時間收進看得到的趟：開頭、結尾只碰到範圍一瞬間的那一趟不能停 */
    private fun clampToVisible(ms: Long, s: EditState = state): Long {
        val range = visibleRange(s)
        val sweep = s.chart.sweep
        val low = maxOf(s.rangeStartMs, sweep.passStartMs(range.first))
        val high = minOf(s.rangeEndMs, sweep.passStartMs(range.last + 1)) - 1
        return ms.coerceIn(low, maxOf(low, high))
    }

    private val sound = AudioInterruptionMonitor(context, OutputDeviceTracker(context)) { onInterrupted(it) }

    private fun takeSound(): Boolean {
        sound.start()
        if (sound.requestFocus()) return true
        show(UiText(R.string.s5_call_notice))
        return false
    }

    internal fun onInterrupted(interruption: AudioInterruptionMonitor.Interruption) {
        val text = when (interruption.reason) {
            AudioInterruptionMonitor.Reason.FOCUS_LOSS -> UiText(R.string.s6_reason_focus_loss)
            AudioInterruptionMonitor.Reason.FOCUS_LOSS_TRANSIENT -> UiText(R.string.s6_reason_call)
            AudioInterruptionMonitor.Reason.BECOMING_NOISY -> UiText(R.string.s6_reason_noisy)
            AudioInterruptionMonitor.Reason.OUTPUT_CHANGED -> UiText(R.string.s6_reason_output_changed, outputName(interruption.output))
            else -> return
        }
        if ((!playing || !hasMusic) && previewing == null) return
        pause()
        stopPreview()
        show(text, INTERRUPTED_NOTICE_MS)
    }

    fun togglePlay() {
        if (playing) pause() else play()
    }

    private fun backFromEnd() {
        if (timeMs >= clampToVisible(state.rangeEndMs - 1)) timeMs = clampToVisible(state.rangeStartMs)
    }

    fun play() {
        if (songState is SongState.Loading) {
            show(UiText(R.string.s8_notice_loading_play))
            return
        }
        if (hasMusic && !takeSound()) return
        backFromEnd()
        refreshLatency()
        applySpeed()
        player.playFrom(timeMs * 1000)
        playing = true
    }

    fun pause() {
        if (!playing) return
        timeMs = currentMs()
        player.pause()
        playing = false
    }

    fun seekTo(ms: Long) {
        val s = state
        timeMs = clampToVisible(ms.coerceIn(s.rangeStartMs, s.rangeEndMs - 1), s)
        if (playing) player.playFrom(timeMs * 1000)
        cancelGesture()
    }

    fun previousPass() = seekTo(page.startMs - state.chart.sweep.periodMs)
    fun nextPass() = seekTo(page.endMs)
    fun stepBack() = seekTo(builder.prevGrid(timeMs))
    fun stepForward() = seekTo(builder.nextGrid(timeMs))

    fun chooseSnap(value: SnapDivision) {
        snap = value
        onSnap(value)
    }

    fun changeSpeed(value: Float) {
        speed = value
        if (playing) {
            val now = currentMs()
            timeMs = now
            applySpeed()
            player.playFrom(now * 1000)
        }
    }

    private fun applySpeed() {
        when (val p = player) {
            is MusicPlayer -> p.speed = speed
            is SilentSongPlayer -> p.speed = speed
        }
    }

    private fun currentMs(): Long = if (playing) player.songTimeAt(nanoClock()).floorDiv(1000) else timeMs

    /** 這台手機現在要扣的延遲校正（毫秒）：開始播放、手指按下時重讀，之後同一個手勢內不變 */
    private var latencyMs = 0

    private fun refreshLatency() {
        latencyMs = compensationMs(songState != SongState.Missing)
    }

    /** 邊播邊加點時，手指落下那一刻記成歌的哪個時間：扣掉延遲校正，慢速時照 D-35 的時鐘對照（[EditLatency]）；暫停時就是判定線的時間 */
    private fun pressedMs(): Long = if (playing) EditLatency.songUsAt(player, nanoClock(), latencyMs).floorDiv(1000) else timeMs

    /** 每一格畫面呼叫：更新播放位置、手勢計時、提示過期 */
    fun tick() {
        val now = nanoClock()
        if (playing) {
            val t = currentMs()
            timeMs = t
            val end = state.rangeEndMs
            if (t >= end) {
                player.pause()
                playing = false
                timeMs = end - 1
                finishGestureAtPlayEnd()
            }
            frameTick++
        }
        gestureTick(now)
        previewPlayer?.let { if (it.songTimeAt(now) / 1000 >= previewStopMs) stopPreview() }
        if (notice != null && now >= noticeUntil) notice = null
        reject?.let { if (now >= it.untilNanos) reject = null }
    }

    private fun show(text: UiText, millis: Long = NOTICE_MS) {
        notice = text
        noticeUntil = nanoClock() + millis * 1_000_000
    }

    // ───── 手勢（design S8〈增加模式：三種手勢〉〈減少模式〉） ─────

    private sealed interface Gesture
    private class Pending(val x: Double, val y: Double, val downNanos: Long, val downMs: Long) : Gesture
    private class Holding(val headMs: Long, val x: Double, val pressedWhilePlaying: Boolean) : Gesture {
        var dragEndMs: Long? = null
    }
    private class Lining(val recorder: LineRecorder, val pageEndMs: Long, var lastX: Double) : Gesture

    private var gesture: Gesture? = null
    private var downPage: PassPage? = null

    private fun slop(): Double = (SLOP_DP / viewHeightDp).toDouble()
    private fun judgeLineTolerance(): Double = (JUDGE_LINE_DP / viewHeightDp).toDouble()
    private fun hitRadius(): Double = maxOf(Geometry.HIT_RADIUS, (MIN_HIT_DP / 2 / viewHeightDp).toDouble())

    /** [x]、[y] 是遊玩區座標（0～1） */
    fun touchDown(x: Double, y: Double) {
        if (pendingDraft != null || panel != EditPanel.NONE || showExitDialog) return
        if (playing) refreshLatency()
        gesture = Pending(x, y, nanoClock(), pressedMs())
        downPage = page
    }

    fun touchMove(x: Double, y: Double) {
        when (val g = gesture ?: return) {
            is Pending -> {
                if (mode == EditMode.ADD && distance(g.x, g.y, x, y) > slop()) {
                    startLine(g, x, y)
                } else if (mode == EditMode.REMOVE && distance(g.x, g.y, x, y) > slop()) {
                    gesture = null
                }
            }
            is Holding -> if (!g.pressedWhilePlaying) {
                val page = downPage ?: return
                val t = pageTime(page, y)
                g.dragEndMs = if (t > g.headMs && distance(x, y, g.x, page.yAtTime(g.headMs)) > slop()) t else null
                gesturePreview = builder.holdPaused(g.headMs, g.x, g.dragEndMs)
            }
            is Lining -> {
                g.lastX = x
                if (!playing) {
                    val page = downPage ?: return
                    g.recorder.update(pageTime(page, y), x)
                    gesturePreview = g.recorder.preview() ?: builder.tap(g.recorder.head.first, g.recorder.head.second)
                }
            }
        }
    }

    fun touchUp() {
        val g = gesture ?: return
        gesture = null
        gesturePreview = null
        when (g) {
            is Pending -> if (mode == EditMode.REMOVE) removeAt(g.x, g.y) else addTap(g)
            is Holding -> addHold(g)
            is Lining -> finishLine(g)
        }
    }

    fun cancelGesture() {
        gesture = null
        gesturePreview = null
    }

    private fun gestureTick(now: Long) {
        when (val g = gesture ?: return) {
            is Pending -> if (mode == EditMode.ADD && now - g.downNanos >= LONG_PRESS_MS * 1_000_000) {
                val head = headTime(g)
                val holding = Holding(builder.snapTime(head), g.x, playing)
                gesture = holding
                gesturePreview = builder.holdPaused(holding.headMs, g.x, null)
            }
            is Lining -> if (playing) updatePlayingLine(g)
            is Holding -> Unit
        }
    }

    private fun pageTime(page: PassPage, y: Double): Long = minOf(page.timeAtY(y), page.endMs - 1)

    /** 點下去那一刻的時間：播放時是按下的當下；暫停時由高度換算，靠近判定線就用判定線的時間 */
    private fun headTime(g: Pending): Long {
        if (playing) return g.downMs
        val page = downPage ?: page
        val judgeY = page.yAtTime(timeMs)
        return if (abs(g.y - judgeY) <= judgeLineTolerance() && page.contains(timeMs)) timeMs else pageTime(page, g.y)
    }

    private fun startLine(g: Pending, x: Double, y: Double) {
        val head = headTime(g)
        val recorder = LineRecorder(builder, head, g.x)
        val page = if (playing) PassPage.at(state.chart.sweep, head) else downPage ?: page
        val lining = Lining(recorder, page.endMs, x)
        gesture = lining
        if (playing) updatePlayingLine(lining) else {
            recorder.update(pageTime(page, y), x)
            gesturePreview = recorder.preview() ?: builder.tap(recorder.head.first, recorder.head.second)
        }
    }

    /** 播放時畫線：手指跟著判定線走，每到一條格線記一個點；碰到轉折點切成兩條 */
    private fun updatePlayingLine(g: Lining) {
        val now = pressedMs()
        if (now >= g.pageEndMs) {
            finishLine(g, cutAtMs = g.pageEndMs)
            val next = PassPage.at(state.chart.sweep, g.pageEndMs)
            val recorder = LineRecorder(builder, next.startMs, g.lastX)
            val lining = Lining(recorder, next.endMs, g.lastX)
            gesture = lining
            downPage = next
            recorder.update(now, g.lastX)
            gesturePreview = recorder.preview() ?: builder.tap(recorder.head.first, recorder.head.second)
            return
        }
        g.recorder.update(now, g.lastX)
        gesturePreview = g.recorder.preview() ?: builder.tap(g.recorder.head.first, g.recorder.head.second)
    }

    private fun finishLine(g: Lining, cutAtMs: Long = Long.MAX_VALUE) {
        val note = g.recorder.finish()
        val cut = if (note is com.ruru.rubato.core.chart.LineNote && cutAtMs != Long.MAX_VALUE) {
            val points = note.points.filter { it.t < cutAtMs }
            if (points.isEmpty()) ChartEditing.manualTap(note.t, note.x) else note.copy(points = points)
        } else {
            note
        }
        commitAdd(cut)
    }

    private fun finishGestureAtPlayEnd() {
        when (val g = gesture) {
            is Lining -> {
                gesture = null
                gesturePreview = null
                finishLine(g)
            }
            is Holding -> {
                gesture = null
                gesturePreview = null
                addHold(g)
            }
            else -> Unit
        }
    }

    private fun addTap(g: Pending) {
        val t = headTime(g)
        commitAdd(builder.tap(t, g.x))
    }

    private fun addHold(g: Holding) {
        if (g.pressedWhilePlaying) {
            commitAdd(builder.holdPlaying(g.headMs, pressedMs(), g.x))
        } else {
            commitAdd(builder.holdPaused(g.headMs, g.x, g.dragEndMs))
        }
    }

    private fun removeAt(x: Double, y: Double) {
        val page = downPage ?: page
        val hit = NoteHitTest.find(state.playable, page, x, y, hitRadius()) ?: return
        commit(ChartEditing.remove(session.state, hit))
        reject = null
    }

    private fun commitAdd(note: Note) {
        when (val result = ChartEditing.add(session.state, note, maxFingers)) {
            is AddResult.Added -> {
                commit(result.state)
                reject = null
                if (result.exceedsFingers) show(UiText(R.string.s8_notice_fingers, maxFingers ?: 0), 3_000)
            }
            is AddResult.Rejected -> {
                reject = RejectMark(result.note, result.blockers, result.reason.text(), nanoClock() + REJECT_MS * 1_000_000)
                show(result.reason.text(), NOTICE_MS)
            }
        }
    }

    private fun distance(x1: Double, y1: Double, x2: Double, y2: Double): Double = Geometry.distance(x1, y1, x2, y2)

    // ───── 復原、重做、存檔、離開 ─────

    private fun commit(next: EditState) {
        session.commit(next)
        preview = null
        version++
    }

    fun undo() {
        if (session.undo()) afterHistoryMove()
    }

    fun redo() {
        if (session.redo()) afterHistoryMove()
    }

    private fun afterHistoryMove() {
        preview = null
        reject = null
        version++
        seekTo(timeMs)
    }

    /** 存檔：直接覆蓋，留在原地（WD-17）；至少 1 個點（F6）。回傳存成功了沒 */
    fun save(): Boolean {
        if (!session.canSave) {
            show(UiText(R.string.s8_notice_need_note))
            return false
        }
        if (!session.isDirty) {
            show(UiText(R.string.s8_notice_nothing_to_save))
            return true
        }
        val s = session.state
        chartRev = chartStore.save(
            ChartSave(
                gameId = gameId,
                chart = s.chart,
                rangeStartMs = s.rangeStartMs,
                rangeEndMs = s.rangeEndMs,
                difficulty = s.difficulty,
                counts = s.counts,
                maxSimultaneous = ChartStats.maxSimultaneous(s.playable),
            ),
        )
        draftStore.delete(gameId)
        session.markSaved()
        version++
        show(if (hasBestRecord) UiText(R.string.s8_notice_saved_best, UiText(R.string.common_chart_changed)) else UiText(R.string.s8_notice_saved), 3_000)
        return true
    }

    /** 左上的返回、系統返回鍵：有沒存的修改先問（S32） */
    fun requestExit() {
        when {
            panel != EditPanel.NONE -> closePanel()
            isDirty -> {
                pause()
                showExitDialog = true
            }
            else -> leave()
        }
    }

    fun dismissExitDialog() {
        showExitDialog = false
    }

    fun discardAndLeave() {
        draftStore.delete(gameId)
        leave()
    }

    fun saveAndLeave() {
        if (save()) leave()
    }

    private fun leave() {
        showExitDialog = false
        release()
        onLeave()
    }

    /** 切到背景：停止播放；沒存的修改另外存成草稿，不蓋過關卡（design S8〈存檔〉） */
    fun onHostStopped() {
        pause()
        stopPreview()
        cancelGesture()
        if (session.isDirty && !released) {
            val s = session.state
            draftStore.save(EditDraft(gameId, chartRev, s.rangeStartMs, s.rangeEndMs, s.chart, System.currentTimeMillis()))
        }
    }

    /** S33：接著改。復原紀錄不保留，算有沒存的修改 */
    fun resumeDraft() {
        val draft = pendingDraft ?: return
        session = EditSession(EditState(draft.chart, draft.rangeStartMs, draft.rangeEndMs), startDirty = true, baseDifficulty = session.openedDifficulty)
        pendingDraft = null
        timeMs = clampToVisible(draft.rangeStartMs)
        version++
        reloadAudioIfNeeded()
    }

    /** S33：丟掉，從存檔的關卡開始 */
    fun discardDraft() {
        draftStore.delete(gameId)
        pendingDraft = null
    }

    fun release() {
        if (released) return
        released = true
        loadJob?.cancel()
        extendJob?.cancel()
        releaseWhole()
        player.release()
        sound.stop()
    }

    // ───── S30 整首加減 ─────

    var densityMaxedOut: Boolean by mutableStateOf(false)
        private set
    var densityBeforeAuto: Int = 0
        private set
    var densityBeforeDifficulty: Int = 0
        private set

    fun openDensity() {
        pause()
        densityBeforeAuto = session.state.autoCount
        densityBeforeDifficulty = session.state.difficulty
        densityMaxedOut = false
        panel = EditPanel.DENSITY
    }

    /** 拖拉桿：遊玩區、點數、難度馬上變，放開才記一步 */
    fun densityChanged(value: Double) {
        val result = ChartEditing.applyDensity(session.state, value)
        preview = result.state
        densityMaxedOut = result.maxedOut
        reject = null
    }

    fun densityReleased() {
        val p = preview ?: return
        preview = null
        if (p.chart.density.value != session.state.chart.density.value || p.chart.notes != session.state.chart.notes) commit(p)
    }

    fun densityReset() {
        densityChanged(1.0)
        densityReleased()
    }

    fun closePanel() {
        densityReleased()
        extendJob?.cancel()
        releaseWhole()
        extendProgress = null
        panel = EditPanel.NONE
    }

    // ───── S31 的整首波形與試聽（沿用 S3 的範圍控制，UQ-02） ─────

    /** 整首的波形；讀完才有 */
    var wholeWaveform: FloatArray? by mutableStateOf(null)
        private set

    /** 讀整首的進度 0～1；沒在讀是 null */
    var wholeProgress: Float? by mutableStateOf(null)
        private set

    /** 歌太長，不讀整首：沒有波形也不能試聽 */
    var wholeTooLong: Boolean by mutableStateOf(false)
        private set

    var previewing: RangePreview? by mutableStateOf(null)
        private set

    /** 試聽的歌要整首在記憶體裡，讀完才能按 */
    val canPreview: Boolean get() = wholePcm != null && wholeWaveform != null

    private var wholePcm: DecodedPcm? = null
    private var wholeJob: Job? = null
    private var previewPlayer: MusicPlayer? = null
    private var previewStopMs = 0L

    private fun startWholeRead() {
        val source = songSource
        val duration = songDurationMs
        wholeTooLong = false
        if (songState == SongState.Missing || source == null || duration == null) return
        if (duration > WHOLE_READ_MAX_MS) {
            wholeTooLong = true
            return
        }
        wholeJob?.cancel()
        wholeProgress = 0f
        wholeJob = scope.launch {
            try {
                val decoded = withContext(Dispatchers.Default) {
                    AudioFileDecoder(context).decode(
                        source = source,
                        startUs = 0,
                        endUs = duration * 1000,
                        onProgress = { wholeProgress = it },
                        isCancelled = { !isActive },
                    )
                }
                wholePcm = decoded
                wholeWaveform = withContext(Dispatchers.Default) { Waveform.peaks(decoded, 0, duration, WHOLE_WAVEFORM_BUCKETS) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                wholeTooLong = true
            } catch (_: OutOfMemoryError) {
                wholeTooLong = true
            } finally {
                wholeProgress = null
            }
        }
    }

    /** 試聽：「開頭」從開始時間播到結束；「結尾」播結束前 5 秒（design S3）；再按一次停 */
    fun togglePreview(which: RangePreview) {
        if (previewing == which) {
            stopPreview()
            return
        }
        val decoded = wholePcm ?: return
        if (!takeSound()) return
        stopPreview()
        val from = if (which == RangePreview.START) draftStartMs else maxOf(draftStartMs, draftEndMs - PREVIEW_END_MS)
        previewStopMs = draftEndMs
        val player = MusicPlayer(decoded)
        previewPlayer = player
        previewing = which
        player.playFrom(from * 1000)
    }

    fun stopPreview() {
        previewPlayer?.release()
        previewPlayer = null
        previewing = null
    }

    private fun releaseWhole() {
        stopPreview()
        wholeJob?.cancel()
        wholeProgress = null
        wholePcm = null
        wholeWaveform = null
    }

    // ───── S31 改範圍 ─────

    var draftStartMs: Long by mutableLongStateOf(0)
    var draftEndMs: Long by mutableLongStateOf(0)
    var extendProgress: ExtendProgress? by mutableStateOf(null)
        private set
    var rangeMessage: UiText? by mutableStateOf(null)
        private set

    fun openRange() {
        pause()
        draftStartMs = state.rangeStartMs
        draftEndMs = state.rangeEndMs
        rangeMessage = null
        releaseWhole()
        startWholeRead()
        panel = EditPanel.RANGE
    }

    val rangePlan: RangePlan
        get() {
            val s = state
            return RangeRules.plan(s.chart, s.rangeStartMs, s.rangeEndMs, draftStartMs, draftEndMs, songState != SongState.Missing, songDurationMs)
        }

    fun applyRange() {
        val plan = rangePlan
        val old = session.state
        when (plan) {
            is RangePlan.Invalid, RangePlan.Unchanged, is RangePlan.NoMusic -> return
            is RangePlan.Immediate -> finishRange(ChartEditing.withRange(old, draftStartMs, draftEndMs))
            is RangePlan.NeedAnalysis -> {
                val source = songSource ?: return
                val start = draftStartMs
                val end = draftEndMs
                extendProgress = ExtendProgress(0, plan.missing.size, GenerationStage.DECODE, 0f)
                rangeMessage = null
                extendJob = scope.launch {
                    try {
                        val chart = RangeExtender(context).extend(old.chart, source, plan.missing, start, end) { extendProgress = it }
                        extendProgress = null
                        finishRange(EditState(chart, start, end))
                    } catch (e: CancellationException) {
                        extendProgress = null
                        throw e
                    } catch (_: NoRhythmException) {
                        failExtend(UiText(R.string.s31_fail_no_rhythm))
                    } catch (_: SongUnavailableException) {
                        failExtend(UiText(R.string.s31_fail_unavailable))
                    } catch (_: OutOfMemoryError) {
                        failExtend(UiText(R.string.s31_fail_memory))
                    } catch (e: Exception) {
                        failExtend(UiText(R.string.s31_fail_other, e.javaClass.simpleName))
                    }
                }
            }
        }
    }

    private fun failExtend(message: UiText) {
        extendProgress = null
        rangeMessage = message
    }

    /** 範圍套用完成：記一步，播放位置跳到範圍變動的地方（S31） */
    private fun finishRange(next: EditState) {
        val old = session.state
        commit(next)
        releaseWhole()
        panel = EditPanel.NONE
        timeMs = when {
            next.rangeStartMs < old.rangeStartMs -> next.rangeStartMs
            next.rangeEndMs > old.rangeEndMs -> old.rangeEndMs
            else -> timeMs.coerceIn(next.rangeStartMs, next.rangeEndMs - 1)
        }
        timeMs = clampToVisible(timeMs)
        reloadAudioIfNeeded()
    }

    /** 找不到音樂、S33 前歌對不上時的「重新指定」「換一首」：去 S2 重新指定 */
    fun requestReassign() {
        pause()
        onReassign()
    }

    /** S2 重新指定完成（資料庫已更新）：換成新的歌重新讀；S16 在 S2 已經處理過，S33 前的比對不用再做 */
    fun onSongReassigned(uri: String, tagTitle: String?, durationMs: Long) {
        songSource = SongSources.decode(uri)
        songDurationMs = durationMs
        recordedTagTitle = tagTitle
        songMismatch = null
        checkingSong = false
        releaseWhole()
        pcm = null
        songState = SongState.Loading(0f)
        loadSong()
    }

    // ───── 讀歌、波形 ─────

    private fun reloadAudioIfNeeded() {
        val p = pcm ?: return
        val s = state
        if (s.rangeStartMs * 1000 >= p.startUs && s.rangeEndMs * 1000 <= p.endUs) return
        loadSong()
    }

    private fun loadSong() {
        val source = songSource
        if (source == null) {
            songState = SongState.Missing
            return
        }
        loadJob?.cancel()
        val s = state
        loadJob = scope.launch {
            songState = SongState.Loading(0f)
            try {
                val decoded = withContext(Dispatchers.Default) {
                    AudioFileDecoder(context).decode(
                        source = source,
                        startUs = maxOf(0L, s.rangeStartMs - DECODE_LEAD_MS) * 1000,
                        endUs = (s.rangeEndMs + DECODE_TAIL_MS) * 1000,
                        onProgress = { songState = SongState.Loading(it) },
                        isCancelled = { !isActive },
                    )
                }
                installPcm(decoded)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                songState = SongState.Missing
            } catch (_: OutOfMemoryError) {
                songState = SongState.Missing
            }
        }
    }

    private fun installPcm(decoded: DecodedPcm) {
        val wasPlaying = playing
        if (wasPlaying) pause()
        player.release()
        pcm = decoded
        player = MusicPlayer(decoded)
        songState = SongState.Ready
        computeWaveform(decoded)
        if (wasPlaying) play()
    }

    private fun computeWaveform(decoded: DecodedPcm) {
        scope.launch(Dispatchers.Default) {
            val s = session.state
            waveform = Waveform.peaks(decoded, s.rangeStartMs, s.rangeEndMs, WAVEFORM_BUCKETS)
        }
    }

    // ───── 試玩 ─────

    /** 試玩一小段：從現在的播放位置（前面照遊玩的 T_pre 倒回）玩到範圍結束、1 倍速，走一般遊玩的路徑（design〈S5 試玩模式〉） */
    fun requestTrial() {
        if (songState is SongState.Loading) {
            show(UiText(R.string.s8_notice_loading_trial))
            return
        }
        pause()
        backFromEnd()
        val s = state
        val start = timeMs.coerceIn(s.rangeStartMs, s.rangeEndMs - 1)
        if (s.chart.playableNotes(start, s.rangeEndMs).isEmpty()) {
            show(UiText(R.string.s8_notice_trial_empty))
            return
        }
        onTrial(PlayableSong(title, artist, pcm, s.chart, start, s.rangeEndMs, s.difficulty))
    }

    /** 試玩回來，停在試玩結束的地方；還在前導就結束，停在試玩開始的地方 */
    fun onTrialFinished(endedMs: Double) {
        if (endedMs > timeMs) seekTo(endedMs.toLong())
    }

    companion object {
        const val LONG_PRESS_MS = 400L
        const val NOTICE_MS = 2_000L
        const val INTERRUPTED_NOTICE_MS = 4_000L
        const val REJECT_MS = 1_500L
        const val SLOP_DP = 10f
        const val JUDGE_LINE_DP = 16f
        const val MIN_HIT_DP = 48f
        const val DECODE_LEAD_MS = 8_000L
        const val DECODE_TAIL_MS = 1_500L
        const val WAVEFORM_BUCKETS = 800
        const val WHOLE_WAVEFORM_BUCKETS = 1000

        /** 整首讀進記憶體試聽，最長 10 分鐘（約 106 MB）；更長的歌不畫波形、不能試聽 */
        const val WHOLE_READ_MAX_MS = 600_000L
        const val PREVIEW_END_MS = 5_000L
    }
}
