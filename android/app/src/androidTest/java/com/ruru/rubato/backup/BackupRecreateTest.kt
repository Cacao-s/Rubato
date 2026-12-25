package com.ruru.rubato.backup

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.MainActivity
import com.ruru.rubato.ui.AppViewModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** 手機直拿時，系統的檔案畫面一關掉 Activity 就重建：選好的備份、匯出的結果不能跟著不見 */
@RunWith(AndroidJUnit4::class)
class BackupRecreateTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val file = File(instrumentation.targetContext.cacheDir, "recreate.rubatobackup")

    @Test
    fun fb20261226a_pickedBackupIsStillAskedAboutAfterActivityIsRecreated() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val backup = backupOf(scenario)
            instrumentation.runOnMainSync { backup.export(Uri.fromFile(file)) }
            scenario.recreate()
            waitUntil("匯出完成") { !backup.busy }
            assertNotNull("匯出的結果還在", backup.notice)

            instrumentation.runOnMainSync { backup.pick(Uri.fromFile(file)) }
            scenario.recreate()
            waitUntil("檢查完成") { !backup.busy }
            assertNotNull("要問的備份還在", backup.candidate)
            assertEquals("重建後是同一份狀態", backup, backupOf(scenario))

            instrumentation.runOnMainSync { backup.cancelRestore() }
            assertNull(backup.candidate)
        }
        file.delete()
    }

    private fun backupOf(scenario: ActivityScenario<MainActivity>): BackupModel {
        var backup: BackupModel? = null
        scenario.onActivity { backup = ViewModelProvider(it)[AppViewModel::class.java].backup }
        return backup!!
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadline) { "等不到：$what" }
            Thread.sleep(20)
        }
    }
}
