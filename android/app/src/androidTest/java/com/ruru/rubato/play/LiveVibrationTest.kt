package com.ruru.rubato.play

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveVibrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun played(): List<String> =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("dumpsys vibrator_manager"))
            .bufferedReader().readLines().filter { instrumentation.targetContext.packageName in it }

    @Test
    fun theSystemPlaysBothKinds() {
        val vibration = LiveVibration.ifSupported(instrumentation.targetContext)
        assumeNotNull(vibration)
        val before = played().size
        vibration!!.hit(soft = false)
        Thread.sleep(300)
        vibration.hit(soft = true)
        Thread.sleep(500)
        val lines = played()
        assertTrue("before $before, now:\n${lines.joinToString("\n")}", lines.size >= before + 2)
    }
}
