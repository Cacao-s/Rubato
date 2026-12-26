package com.ruru.rubato.ui

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruru.rubato.R
import com.ruru.rubato.backup.AutoBackup
import com.ruru.rubato.backup.BackupManager
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.settings.DeviceStore
import com.ruru.rubato.settings.SettingsPage
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The whole way through the system's save screen: pick a place, leave the app, find the change in the picked file. */
@RunWith(AndroidJUnit4::class)
class AutoBackupFlowTest {
    private val context = AppDriver.instrumentation.targetContext
    private val automation = AppDriver.instrumentation.uiAutomation
    private val device = DeviceStore(context)
    private val manager = BackupManager(context) {}
    private val shots = File(context.getExternalFilesDir(null), "auto-backup").apply { mkdirs() }

    private fun games() = GameRepository(RubatoDb.get(context))

    private fun addGame(n: Int) = games().create(
        SongRef("content://media/external/audio/media/$n", SongKind.MEDIA_STORE, "Song $n", "Artist", "s$n.mp3", 200_000),
        DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS, DemoChart.build(), 1,
    )

    private fun gamesIn(uri: Uri): Int = manager.inspect(uri).also(manager::discard).gameCount

    private fun shot(name: String) {
        Thread.sleep(600)
        File(shots, "$name.png").outputStream().use { automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun systemButton(id: String): AccessibilityNodeInfo {
        val deadline = System.nanoTime() + 20_000_000_000L
        while (true) {
            automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull { it.isEnabled }?.let { return it }
            check(System.nanoTime() < deadline) { "no $id in ${automation.rootInActiveWindow?.packageName}" }
            Thread.sleep(200)
        }
    }

    @Before
    fun prepare() {
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        device.autoBackup = null
        games().list().forEach { games().delete(it.id) }
        addGame(1)
    }

    @After
    fun cleanUp() {
        device.autoBackup?.uri?.let { DocumentsContract.deleteDocument(context.contentResolver, it) }
        device.autoBackup = null
    }

    @Test
    fun aPlacePickedOnceIsUpdatedWheneverTheAppIsLeft() = AppDriver.run {
        onMain { vm.openSettings(SettingsPage.BACKUP) }
        waitFor(R.string.s13_auto_choose)
        shot("1-off")
        click(R.string.s13_auto_choose)
        val save = systemButton("android:id/button1")
        shot("2-system")
        assertTrue(save.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        waitUntil("first backup") { vm.backup.auto.status == AutoBackup.Status.SAVED && vm.backup.auto.fileName != null }
        waitFor(R.string.s13_auto_stop)
        shot("3-on")

        val uri = device.autoBackup!!.uri
        val granted = context.contentResolver.persistedUriPermissions.single { it.uri == uri }
        assertTrue(granted.isReadPermission && granted.isWritePermission)
        assertEquals(1, gamesIn(uri))

        addGame(2)
        automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        val deadline = System.nanoTime() + 20_000_000_000L
        while (gamesIn(uri) != 2) {
            check(System.nanoTime() < deadline) { "leaving the app did not update the file" }
            Thread.sleep(200)
        }
    }
}
