package com.ruru.rubato.ui

import android.graphics.Rect
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruru.rubato.R
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.play.PlayLayout
import com.ruru.rubato.play.PlayPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PauseButtonTest {
    @Test
    fun thePauseButtonFillsTheCornerDownToTheFirstNotes() = AppDriver.run {
        onMain { vm.beginPlay(AppDriver.silentSong(), gameId = null, songUri = null, hasMusic = true) }
        waitUntil("the game started") { vm.play?.phase == PlayPhase.Playing }
        val button = Rect().also(waitFor(R.string.s5_pause)::getBoundsInScreen)
        val dp = AppDriver.instrumentation.targetContext.resources.displayMetrics.density
        var firstNotes = 0f
        scenario.onActivity {
            val screen = it.window.decorView
            firstNotes = PlayLayout.fit(screen.width, screen.height).screenY(Geometry.Y_TOP - Geometry.NOTE_RADIUS)
        }
        assertTrue("$button", button.top == 0 && button.right < 200 * dp)

        tap(button.centerX(), firstNotes + 2 * dp)
        assertEquals("a tap on the first notes is not a pause", PlayPhase.Playing, onMain { vm.play!!.phase })
        tap(button.centerX(), minOf(firstNotes, 48 * dp) - 2 * dp)
        waitUntil("paused") { vm.play?.phase is PlayPhase.Paused }
    }

    private fun tap(x: Int, y: Float) {
        val command = AppDriver.instrumentation.uiAutomation.executeShellCommand("input tap $x ${y.toInt()}")
        ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
        Thread.sleep(300)
    }
}
