package com.ruru.rubato.play

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.unitCount
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.TPre
import com.ruru.rubato.core.geometry.headY
import com.ruru.rubato.core.geometry.y
import com.ruru.rubato.core.judge.Grade
import com.ruru.rubato.core.judge.JudgeConfig
import com.ruru.rubato.core.judge.JudgeEvent
import com.ruru.rubato.core.judge.JudgeSession
import com.ruru.rubato.core.judge.Judgment
import com.ruru.rubato.core.judge.NoteState
import com.ruru.rubato.core.judge.TouchEvent
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.core.score.ScoreTracker

/**
 * 一局遊玩的狀態（S5、S6）：判定（[JudgeSession]）、分數與連擊（[ScoreTracker]）、判定文字與特效。
 * 沒有 Android 相依，JVM 測試直接跑。
 *
 * 畫面上的判定文字、特效、分數、連擊，要等一個節奏點的判定單位全部定了才一起出現：
 * 長按在結束時、畫線在整條走完時（design〈節奏點從出現到消失〉）。打擊音效不等，照舊在定的當下響（UQ-22）。
 *
 * 成績（[summary]、[finish]）：分數、各判定次數照判定定下來的順序算；最大連擊照畫面顯示的順序算，
 * 和畫面上的連擊一致（長按、畫線結束才一起計入，中間的 Miss 照出現的時間歸零；PM 2026-12-22）。
 *
 * 兩條執行緒共用，全部方法都上同一把鎖：
 * - 主執行緒：觸控（[onTouch]）、暫停（[pause]）、繼續（[resume]）、重來、結束。
 * - 畫面執行緒：每格 [advance] 讓時間往前走（Miss、長按結束、畫線的點在這裡定），再 [snapshot] 拿這一格要畫的狀態。
 *
 * 時間有兩條：
 * - 歌曲時間（畫面用，D-21）。
 * - 判定時間 ＝ 歌曲時間 − [compensationMs]（延遲補償，data-model〈延遲校正怎麼套用〉）。觸控事件和 [advance] 都是判定時間。
 * 特效記歌曲時間，畫面才能照這一格的時間算動畫。
 */
class PlayGame(
    val chart: Chart,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val judgeConfig: JudgeConfig,
    val tPre: TPre,
    @Volatile var compensationMs: Double,
) {
    val notes: List<Note> = chart.playableNotes(rangeStartMs, rangeEndMs)
    val sweep = chart.sweep
    val unitCount: Int = notes.unitCount()

    /** 這一局的起點：範圍開始前「T_pre ＋ 1 秒」（design S5〈狀態〉前導） */
    val leadStartMs: Double = rangeStartMs - tPre.passes * sweep.periodMs - LEAD_EXTRA_MS

    /** 範圍結束後音樂淡出 1 秒，接著結算 */
    val endMs: Double = rangeEndMs + FADE_OUT_MS

    val beatMs: Double = if (chart.timing.bpm > 0) 60_000.0 / chart.timing.bpm else 500.0

    /** 照判定時間排序的索引，畫面用二分搜尋找看得到的範圍 */
    val order: IntArray = notes.indices.sortedBy { notes[it].t }.toIntArray()
    val sortedTimes: LongArray = LongArray(order.size) { notes[order[it]].t }

    /** 最長的長按、畫線從開始到結束幾毫秒（畫面往回找還沒結束的點用） */
    val maxSpanMs: Long = notes.maxOfOrNull { it.endMs - it.t } ?: 0L

    private val lock = Any()
    private var session = JudgeSession(notes, sweep, judgeConfig)
    private var tracker = ScoreTracker(maxOf(1, unitCount))
    private var shown = ScoreTracker(maxOf(1, unitCount))
    private val unrevealed = HashMap<Int, ArrayList<Judgment>>()
    private val effects = ArrayList<Effect>()
    private var running = false
    private var countdownEndMs = Double.NEGATIVE_INFINITY
    private var offsetSum = 0.0
    private var offsetCount = 0

    /** 判定文字、爆開特效、Miss 的淡出（design〈節奏點從出現到消失〉） */
    class Effect(
        val noteIndex: Int,
        val x: Double,
        val y: Double,
        val grade: Grade,
        /** 歌曲時間 */
        val bornMs: Double,
        val showText: Boolean,
        val burst: Boolean,
        /** Miss 時原地淡出的灰圈半徑（高度單位），0 是不畫 */
        val fadeRadius: Double,
    )

    /** 這一批要響幾次打擊音效：一般（點擊、長按、線頭）和小聲的（畫線經過的點） */
    class HitCount {
        var normal = 0
        var soft = 0

        fun clear() {
            normal = 0
            soft = 0
        }
    }

    /** 畫面這一格要的狀態；畫面執行緒自己留一份重複用 */
    class Frame(noteCount: Int) {
        val states = arrayOfNulls<NoteState>(noteCount)
        val effects = ArrayList<Effect>()
        var score = 0L
        var combo = 0
        var running = false
        var countdownEndMs = Double.NEGATIVE_INFINITY
    }

    val isRunning: Boolean get() = synchronized(lock) { running }

    fun start() = synchronized(lock) { running = true }

    /** 主執行緒：一批觸控事件（判定時間），照順序餵 */
    fun onTouch(events: List<TouchEvent>, cues: HitCount) {
        synchronized(lock) {
            if (!running) return
            for (event in events) handle(session.onTouch(event), cues)
        }
    }

    /**
     * 畫面執行緒每格呼叫：時間走到 [judgeNow] 給的判定時間。
     * 時間在鎖裡面才讀，繼續（[resume]）前已經換好時鐘的話，這裡一定讀到新的時間。
     */
    fun advance(judgeNow: () -> Double, cues: HitCount) {
        synchronized(lock) {
            if (!running) return
            handle(session.advanceTo(judgeNow()), cues)
        }
    }

    /**
     * 暫停：停止判定、結束所有手指的追蹤（D-22、design S6），正在按的長按、畫線回到還沒判定。
     * 回傳那些點的開始時間，給 [ResumeRule] 算倒回到哪裡。
     */
    fun pause(): List<Long> = synchronized(lock) {
        running = false
        val activeStarts = notes.indices.filter { session.state(it) == NoteState.ACTIVE }.map { notes[it].t }
        handle(session.cancelAll(), HitCount())
        activeStarts
    }

    /** 繼續：判定時間倒回 [fromJudgeMs]，已判定完的點不再出現；倒數到 [countdownEndMs]（歌曲時間） */
    fun resume(fromJudgeMs: Double, countdownEndMs: Double) {
        synchronized(lock) {
            handle(session.advanceTo(fromJudgeMs), HitCount())
            effects.clear()
            this.countdownEndMs = countdownEndMs
            running = true
        }
    }

    /** 重來：整局從頭，成績清掉 */
    fun restart() {
        synchronized(lock) {
            session = JudgeSession(notes, sweep, judgeConfig)
            tracker = ScoreTracker(maxOf(1, unitCount))
            shown = ScoreTracker(maxOf(1, unitCount))
            unrevealed.clear()
            effects.clear()
            countdownEndMs = Double.NEGATIVE_INFINITY
            offsetSum = 0.0
            offsetCount = 0
            running = false
        }
    }

    /** 範圍結束：還沒判定的點都是 Miss，回傳成績 */
    fun finish(): ScoreSummary = synchronized(lock) {
        running = false
        handle(session.finish(), HitCount())
        result()
    }

    fun summary(): ScoreSummary = synchronized(lock) { result() }

    private fun result(): ScoreSummary = tracker.summary().copy(maxCombo = shown.maxCombo)

    /** 畫面上的連擊（S6 顯示用，和遊玩畫面上看到的一樣） */
    fun combo(): Int = synchronized(lock) { shown.combo }

    /**
     * 按下的平均偏差（判定時間 − 節奏點時間，毫秒）和次數：點擊、長按頭、線頭。
     * 正數是按得晚；調延遲補償用（試玩原型的量測）。還沒按到是 null。
     */
    fun meanOffset(): Pair<Double, Int>? = synchronized(lock) {
        if (offsetCount == 0) null else (offsetSum / offsetCount) to offsetCount
    }

    fun snapshot(out: Frame, displayMs: Double) {
        synchronized(lock) {
            for (i in notes.indices) out.states[i] = session.state(i)
            effects.removeAll { displayMs - it.bornMs > EFFECT_LIFETIME_MS }
            out.effects.clear()
            out.effects.addAll(effects)
            out.score = shown.score
            out.combo = shown.combo
            out.running = running
            out.countdownEndMs = countdownEndMs
        }
    }

    private fun handle(events: List<JudgeEvent>, cues: HitCount) {
        for (event in events) when (event) {
            is JudgeEvent.Judged -> {
                val j = event.judgment
                tracker.add(j.grade)
                val note = notes[j.noteIndex]
                val offset = j.offsetMs
                if (offset != null && j.pointIndex == 0 && note !is HoldNote) {
                    offsetSum += offset
                    offsetCount++
                }
                if (j.grade != Grade.MISS && note !is HoldNote) {
                    if (note is LineNote && j.pointIndex > 0) cues.soft++ else cues.normal++
                }
                if (note.unitCount == 1) {
                    reveal(note, listOf(j))
                } else {
                    val units = unrevealed.getOrPut(j.noteIndex) { ArrayList(note.unitCount) }
                    units += j
                    if (units.size == note.unitCount) {
                        unrevealed.remove(j.noteIndex)
                        reveal(note, units)
                    }
                }
            }
            is JudgeEvent.HoldPressed -> {
                offsetSum += event.offsetMs
                offsetCount++
                cues.normal++
            }
            is JudgeEvent.Voided -> {
                tracker = ScoreTracker.of(session.judgments.map { it.grade }, maxOf(1, unitCount))
                unrevealed.remove(event.noteIndex)
                effects.removeAll { it.noteIndex == event.noteIndex }
            }
        }
    }

    /**
     * 一個節奏點的判定單位都定了：畫面上的分數、連擊照順序一起加，出一個判定文字（design〈節奏點從出現到消失〉）。
     * - 都沒有 Miss：在最後一個單位的位置（長按是頭，畫線是最後一個點）爆開，出頭的判定。
     * - 有 Miss（沒按到、提早放開、畫線中途離開或跟丟）：Miss 的單位原地變灰淡出，第一個 Miss 的位置出「Miss」。
     */
    private fun reveal(note: Note, units: List<Judgment>) {
        for (unit in units) shown.add(unit.grade)
        val last = units.last()
        val born = last.timeMs + compensationMs
        val firstMiss = units.firstOrNull { it.grade == Grade.MISS }
        if (firstMiss == null) {
            val (x, y) = positionOf(note, last.pointIndex)
            effects += Effect(last.noteIndex, x, y, units.first().grade, born, true, true, 0.0)
            return
        }
        for (unit in units) {
            if (unit.grade != Grade.MISS) continue
            val (x, y) = positionOf(note, unit.pointIndex)
            val radius = if (unit.pointIndex > 0) Geometry.LINE_DOT_RADIUS else Geometry.NOTE_RADIUS
            effects += Effect(unit.noteIndex, x, y, Grade.MISS, born, unit === firstMiss, false, radius)
        }
    }

    private fun positionOf(note: Note, pointIndex: Int): Pair<Double, Double> {
        if (note is LineNote && pointIndex > 0) {
            val point = note.points[pointIndex - 1]
            return point.x to point.y(sweep)
        }
        return note.x to note.headY(sweep)
    }

    companion object {
        const val LEAD_EXTRA_MS = 1_000.0
        const val FADE_OUT_MS = 1_000.0
        const val EFFECT_LIFETIME_MS = 600.0
    }
}
