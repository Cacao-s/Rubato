package com.ruru.rubato.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruru.rubato.R
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.core.generator.SpeedLayout
import com.ruru.rubato.db.DbGameSettingsStore
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.library.RecordsModel
import com.ruru.rubato.prepare.PrepareAlert
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.settings.DeviceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeedAndRecordsTest {
    private val context = AppDriver.instrumentation.targetContext
    private val chart = ChartJson.decode(ChartJson.encode(DemoChart.build()))
    private val store = DbGameSettingsStore(RubatoDb.get(context))

    /** A silent game of [DemoChart]'s first ten seconds. */
    private fun withGame(body: AppDriver.(String) -> Unit) = AppDriver.run {
        val before = store.load()
        DeviceStore(context).tutorialSeen = true
        val id = vm.games.create(null, 0, RANGE_END_MS, chart, 1L)
        try {
            waitUntil("the new game") { vm.list.any { it.id == id } }
            body(id)
        } finally {
            onMain { vm.play?.let { it.quit(); vm.exitPlay() } }
            vm.games.delete(id)
            store.save(before)
        }
    }

    private fun AppDriver.play(id: String) {
        onMain { vm.openPrepare(id) }
        waitUntil("the song question") { vm.prepare?.alerts?.firstOrNull() == PrepareAlert.MissingMusic }
        onMain { vm.acceptMissingMusic() }
        onMain { if (vm.prepare?.alerts?.firstOrNull() is PrepareAlert.TouchLimit) vm.acceptTouchLimit() }
        waitUntil("the game started") { vm.play != null && vm.screen == Screen.PLAY }
    }

    private fun AppDriver.records(id: String, scope: RecordsModel.Scope = RecordsModel.Scope.GAME) = onMain {
        vm.openRecords(id)
        vm.records!!.also { it.scope = scope }
    }.let { model ->
        waitUntil("the records") { model.shown != null }
        onMain { model.shown!!.filter { it.gameId == id } }
    }

    @Test
    fun aGameIsPlayedAndRecordedAtItsOwnSpeed() = withGame { id ->
        onMain { vm.settingsState.setSpeed(PlaySpeed.FAST) }
        waitUntil("the default speed on S1") { vm.list.single { it.id == id }.speed == PlaySpeed.FAST }
        onMain { vm.setSpeed(id, PlaySpeed.DOUBLE) }
        waitUntil("the own speed on S1") { vm.list.single { it.id == id }.speed == PlaySpeed.DOUBLE }

        play(id)
        val song = onMain { vm.play!!.song }
        assertEquals(PlaySpeed.DOUBLE, song.speed)
        assertEquals(SpeedLayout.apply(chart, PlaySpeed.DOUBLE, 0, RANGE_END_MS).notes, song.chart.notes)
        assertNotEquals(chart.notes, song.chart.notes)
        waitUntil("the result", seconds = 40) { vm.screen == Screen.RESULT }
        waitFor(R.string.common_back_to_games)

        val result = onMain { vm.result!! }
        assertNull("the first record of this speed", result.best!!.previous)
        onMain { vm.go(Screen.GAMES) }
        val record = records(id).single()
        assertEquals(PlaySpeed.DOUBLE, record.speed)
        assertEquals(result.summary.score, record.summary.score)
        assertEquals(listOf(record), records(id, RecordsModel.Scope.ALL))
        onMain { vm.go(Screen.GAMES) }
        waitUntil("the best on S1") { vm.list.single { it.id == id }.bests.keys == setOf(PlaySpeed.DOUBLE) }

        onMain { vm.setSpeed(id, null) }
        waitUntil("back to the default") { vm.list.single { it.id == id }.speed == PlaySpeed.FAST }
        assertNull("a best belongs to one speed", onMain { vm.list.single { it.id == id }.best })
    }

    @Test
    fun leavingAGameRecordsNothing() = withGame { id ->
        play(id)
        Thread.sleep(500)
        onMain {
            vm.play!!.quit()
            vm.exitPlay()
        }
        assertTrue(records(id).isEmpty())
        waitFor(R.string.s18_empty_title)
        waitFor(R.string.common_start)
    }

    @Test
    fun aTrialStaysAtNormalSpeedAndRecordsNothing() = withGame { id ->
        onMain { vm.setSpeed(id, PlaySpeed.DOUBLE) }
        waitUntil("the own speed on S1") { vm.list.single { it.id == id }.speed == PlaySpeed.DOUBLE }
        onMain { vm.openEditor(id) }
        waitUntil("the editor") { vm.editor != null && vm.screen == Screen.EDIT }
        onMain { vm.editor!!.requestTrial() }
        waitUntil("the trial") { vm.play != null }
        val song = onMain { vm.play!!.song }
        assertEquals(PlaySpeed.NORMAL, song.speed)
        assertEquals(chart.notes, song.chart.notes)
        waitUntil("the end of the trial", seconds = 40) { vm.play == null }
        onMain { vm.editor!!.discardAndLeave() }
        waitUntil("S1") { vm.screen == Screen.GAMES }
        assertTrue(records(id).isEmpty())
    }

    private companion object {
        const val RANGE_END_MS = 10_000L
    }
}
