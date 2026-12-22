package com.ruru.rubato.edit

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.audio.MusicPlayer
import com.ruru.rubato.audio.SilentSongPlayer
import com.ruru.rubato.audio.SongPlayer
import com.ruru.rubato.audio.SongUnavailableException
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.difficulty.Difficulty
import com.ruru.rubato.core.edit.AddResult
import com.ruru.rubato.core.edit.ChartEditing
import com.ruru.rubato.core.edit.EditSession
import com.ruru.rubato.core.edit.EditState
import com.ruru.rubato.core.edit.GestureBuilder
import com.ruru.rubato.core.edit.LineRecorder
import com.ruru.rubato.core.edit.NoteHitTest
import com.ruru.rubato.core.edit.PassPage
import com.ruru.rubato.core.edit.RangePlan
import com.ruru.rubato.core.edit.RangeRules
import com.ruru.rubato.core.edit.SnapDivision
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.generator.NoRhythmException
import com.ruru.rubato.play.PlayableSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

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
class RejectMark(val note: Note, val blockers: List<Note>, val message: String, val untilNanos: Long)

/** 改範圍套用到一半的進度（要分析新段落時） */
data class ExtendProgress(val segment: Int, val total: Int, val fraction: Float)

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
    private val nanoClock: () -> Long = System::nanoTime,
    private val onTrial: (PlayableSong, trialStartMs: Long) -> Unit,
    private val onLeave: () -> Unit,
) {
    val gameId: String = game.gameId
    val title: String = game.title
    val artist: String? = game.artist
    val displayTitle: String get() = if (artist.isNullOrBlank()) title else "$title - $artist"
    private var songSource: AudioSource? = game.songUri?.let(SongSources::decode)
    private val songDurationMs: Long? = game.songDurationMs
    private var chartRev: Int = game.chartRev

    private var session = EditSession(EditState(game.chart, game.rangeStartMs, game.rangeEndMs))

    /** 還沒決定要不要接著改的草稿（S33）；有值時畫面先出對話框 */
    var pendingDraft: EditDraft? by mutableStateOf(draft?.takeIf { it.baseChartRev == chartRev })
        private set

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
    var snap: SnapDivision by mutableStateOf(SnapDivision.DEFAULT)
    var speed: Float by mutableFloatStateOf(1f)
        private set
    var panel: EditPanel by mutableStateOf(EditPanel.NONE)
        private set
    var showExitDialog: Boolean by mutableStateOf(false)
        private set

    /** 這台手機測到的手指數（還沒測就是 null）；超過的點照樣加，但提示一次（D-67） */
    var maxFingers: Int? = null

    /** 播放位置（歌曲毫秒）；播放中由 [tick] 每格更新 */
    var timeMs: Long by mutableLongStateOf(game.rangeStartMs)
        private set
    var playing: Boolean by mutableStateOf(false)
        private set

    var songState: SongState by mutableStateOf(if (initialPcm != null) SongState.Ready else if (game.songUri == null) SongState.Missing else SongState.Loading(0f))
        private set
    var waveform: FloatArray? by mutableStateOf(null)
        private set

    var notice: String? by mutableStateOf(null)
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
    }

    // ───── 播放與時間軸 ─────

    val page: PassPage get() = PassPage.at(state.chart.sweep, timeMs)

    fun togglePlay() {
        if (playing) pause() else play()
    }

    fun play() {
        if (songState is SongState.Loading) {
            show("歌還在讀取，讀完才能播放")
            return
        }
        val s = state
        if (timeMs >= s.rangeEndMs) timeMs = s.rangeStartMs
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
        timeMs = ms.coerceIn(s.rangeStartMs, s.rangeEndMs - 1)
        if (playing) player.playFrom(timeMs * 1000)
        cancelGesture()
    }

    fun previousPass() = seekTo(page.startMs - state.chart.sweep.periodMs)
    fun nextPass() = seekTo(page.endMs)
    fun stepBack() = seekTo(builder.prevGrid(timeMs))
    fun stepForward() = seekTo(builder.nextGrid(timeMs))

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
        if (notice != null && now >= noticeUntil) notice = null
        reject?.let { if (now >= it.untilNanos) reject = null }
    }

    private fun show(text: String, millis: Long = NOTICE_MS) {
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
        gesture = Pending(x, y, nanoClock(), currentMs())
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
        val page = downPage ?: page
        val lining = Lining(recorder, page.endMs, x)
        gesture = lining
        if (playing) updatePlayingLine(lining) else {
            recorder.update(pageTime(page, y), x)
            gesturePreview = recorder.preview() ?: builder.tap(recorder.head.first, recorder.head.second)
        }
    }

    /** 播放時畫線：手指跟著判定線走，每到一條格線記一個點；碰到轉折點切成兩條 */
    private fun updatePlayingLine(g: Lining) {
        val now = currentMs()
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
            commitAdd(builder.holdPlaying(g.headMs, currentMs(), g.x))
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
                if (result.exceedsFingers) show("這台手機測到 ${maxFingers} 根手指，超過的點按不到，會算 Miss", 3_000)
            }
            is AddResult.Rejected -> {
                reject = RejectMark(result.note, result.blockers, result.reason.message, nanoClock() + REJECT_MS * 1_000_000)
                show(result.reason.message, NOTICE_MS)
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
            show("至少要有 1 個節奏點")
            return false
        }
        if (!session.isDirty) {
            show("沒有需要存的修改")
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
        show("已存檔" + if (hasBestRecord) "。${ChartChanged.SAVE_NOTICE_SUFFIX}" else "", 3_000)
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
        cancelGesture()
        if (session.isDirty && !released) {
            val s = session.state
            draftStore.save(EditDraft(gameId, chartRev, s.rangeStartMs, s.rangeEndMs, s.chart, System.currentTimeMillis()))
        }
    }

    /** S33：接著改。復原紀錄不保留，算有沒存的修改 */
    fun resumeDraft() {
        val draft = pendingDraft ?: return
        session = EditSession(EditState(draft.chart, draft.rangeStartMs, draft.rangeEndMs), startDirty = true)
        pendingDraft = null
        timeMs = draft.rangeStartMs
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
        player.release()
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
        extendProgress = null
        panel = EditPanel.NONE
    }

    // ───── S31 改範圍 ─────

    var draftStartMs: Long by mutableLongStateOf(0)
    var draftEndMs: Long by mutableLongStateOf(0)
    var extendProgress: ExtendProgress? by mutableStateOf(null)
        private set
    var rangeMessage: String? by mutableStateOf(null)
        private set

    fun openRange() {
        pause()
        draftStartMs = state.rangeStartMs
        draftEndMs = state.rangeEndMs
        rangeMessage = null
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
                extendProgress = ExtendProgress(0, plan.missing.size, 0f)
                rangeMessage = null
                extendJob = scope.launch {
                    try {
                        val chart = RangeExtender(context).extend(old.chart, source, plan.missing, start, end) { segment, total, fraction ->
                            extendProgress = ExtendProgress(segment, total, fraction)
                        }
                        extendProgress = null
                        finishRange(EditState(chart, start, end))
                    } catch (e: CancellationException) {
                        extendProgress = null
                        throw e
                    } catch (_: NoRhythmException) {
                        failExtend("這段抓不到節奏，範圍沒有變")
                    } catch (_: SongUnavailableException) {
                        failExtend("讀不到這首歌，範圍沒有變")
                    } catch (_: OutOfMemoryError) {
                        failExtend("記憶體不夠，範圍沒有變")
                    } catch (e: Exception) {
                        failExtend("放寬失敗（${e.javaClass.simpleName}），範圍沒有變")
                    }
                }
            }
        }
    }

    private fun failExtend(message: String) {
        extendProgress = null
        rangeMessage = message
    }

    /** 範圍套用完成：記一步，播放位置跳到範圍變動的地方（S31） */
    private fun finishRange(next: EditState) {
        val old = session.state
        commit(next)
        panel = EditPanel.NONE
        timeMs = when {
            next.rangeStartMs < old.rangeStartMs -> next.rangeStartMs
            next.rangeEndMs > old.rangeEndMs -> old.rangeEndMs
            else -> timeMs.coerceIn(next.rangeStartMs, next.rangeEndMs - 1)
        }
        reloadAudioIfNeeded()
    }

    /** 找不到音樂時，S31、S8 上方的「重新指定」：換成新的檔案，重新讀 */
    fun reassignSong(uri: Uri) {
        songSource = AudioSource.ContentUri(uri)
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
                    )
                }
                installPcm(decoded)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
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
            val buckets = WAVEFORM_BUCKETS
            val peaks = FloatArray(buckets)
            val samples = decoded.samples.duplicate()
            val from = s.rangeStartMs * decoded.sampleRate / 1000 - decoded.startFrame
            val total = (s.rangeEndMs - s.rangeStartMs) * decoded.sampleRate / 1000
            for (b in 0 until buckets) {
                val first = from + total * b / buckets
                val last = from + total * (b + 1) / buckets
                var peak = 0
                var f = first.coerceAtLeast(0)
                while (f < last && f < decoded.frameCount) {
                    val v = abs(samples.get((f * DecodedPcm.CHANNELS).toInt()).toInt())
                    if (v > peak) peak = v
                    f += WAVEFORM_STRIDE
                }
                peaks[b] = peak / 32768f
            }
            waveform = peaks
        }
    }

    // ───── 試玩 ─────

    /** 試玩一小段：從現在這一趟的開頭（前面照遊玩的 T_pre 倒回）、1 倍速，走一般遊玩的路徑（design S8） */
    fun requestTrial() {
        if (songState is SongState.Loading) {
            show("歌還在讀取，讀完才能試玩")
            return
        }
        pause()
        val s = state
        val period = s.chart.sweep.periodMs
        val start = page.startMs.coerceIn(s.rangeStartMs, s.rangeEndMs - 1)
        val end = minOf(s.rangeEndMs, start + maxOf(TRIAL_PASSES * period, TRIAL_MIN_MS))
        val notes = s.chart.playableNotes(start, end)
        if (notes.isEmpty()) {
            show("這一段沒有節奏點可以試玩")
            return
        }
        onTrial(
            PlayableSong(title, artist, pcm, s.chart, start, end, Difficulty.of(notes, start, end)),
            start,
        )
    }

    /** 試玩回來，停在試玩開始的地方 */
    fun onTrialFinished(startMs: Long) {
        timeMs = startMs.coerceIn(state.rangeStartMs, state.rangeEndMs - 1)
    }

    companion object {
        const val LONG_PRESS_MS = 400L
        const val NOTICE_MS = 2_000L
        const val REJECT_MS = 1_500L
        const val SLOP_DP = 10f
        const val JUDGE_LINE_DP = 16f
        const val MIN_HIT_DP = 48f
        const val DECODE_LEAD_MS = 8_000L
        const val DECODE_TAIL_MS = 1_500L
        const val WAVEFORM_BUCKETS = 800
        const val WAVEFORM_STRIDE = 32
        const val TRIAL_PASSES = 4
        const val TRIAL_MIN_MS = 8_000L
    }
}
