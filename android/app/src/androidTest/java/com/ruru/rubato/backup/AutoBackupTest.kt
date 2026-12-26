package com.ruru.rubato.backup

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.db.DemoSongRef
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.settings.AutoBackupFile
import com.ruru.rubato.settings.DeviceStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The picked file is served by the app's own FileProvider, which reads and writes like a cloud drive's but keeps no lasting grants. */
@RunWith(AndroidJUnit4::class)
class AutoBackupTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "shared/auto-backup-test")
    private val device = DeviceStore(context)
    private val manager = BackupManager(context) {}
    private var now = 1_000L
    private var grants = true
    private lateinit var auto: AutoBackup

    private fun games() = GameRepository(RubatoDb.get(context))

    private fun addGame(n: Int) = games().create(
        SongRef("content://media/external/audio/media/$n", SongKind.MEDIA_STORE, "Song $n", "Artist", "s$n.mp3", 200_000),
        DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS, DemoChart.build(), 1,
    )

    private fun addDemo() = games().create(
        SongRef(DemoSongRef.URI, SongKind.ASSET, "Demo", "Artist", "demo.mp3", 200_000),
        DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS, DemoChart.build(), 1,
    )

    private fun place(name: String, content: String? = ""): File = File(dir, name).apply { if (content != null) writeText(content) }

    private fun File.uri(): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", this)

    private fun gamesIn(file: File): Int = manager.inspect(file.uri()).also(manager::discard).gameCount

    private fun <T> onMain(work: suspend () -> T): T = runBlocking { withContext(Dispatchers.Main) { work() } }

    private fun leaveApp() = onMain { auto.write() }

    @Before
    fun clean() {
        dir.deleteRecursively()
        dir.mkdirs()
        device.autoBackup = null
        games().list().forEach { games().delete(it.id) }
        auto = newProcess()
    }

    private fun newProcess() = AutoBackup(context, manager, device, { now }, { grants })

    @After
    fun cleanUp() {
        dir.deleteRecursively()
        device.autoBackup = null
    }

    @Test
    fun choosingAPlaceBacksUpAtOnceAndLeavingUpdatesTheSameFileOnlyAfterAChange() {
        val file = place("a.rubatobackup")
        addGame(1)
        assertEquals(AutoBackup.Status.OFF, auto.status)
        assertEquals(AutoBackup.Choice.STARTED, onMain { auto.choose(file.uri()) })
        assertEquals(AutoBackup.Status.SAVED, auto.status)
        assertEquals("a.rubatobackup", auto.fileName)
        assertEquals(1_000L, auto.savedAt)
        assertEquals(1, gamesIn(file))

        now = 2_000
        val before = file.readBytes()
        leaveApp()
        assertEquals("nothing changed, so nothing is uploaded", 1_000L, auto.savedAt)
        assertTrue(before.contentEquals(file.readBytes()))

        addGame(2)
        leaveApp()
        assertEquals(2_000L, auto.savedAt)
        assertEquals(2, gamesIn(file))

        auto = newProcess()
        assertEquals(AutoBackup.Status.SAVED, auto.status)
        assertEquals(2_000L, auto.savedAt)
        now = 3_000
        leaveApp()
        assertEquals("the change counts across launches", 2_000L, auto.savedAt)
    }

    @Test
    fun aBackupIsNotReplacedByAnEmptyPhone() {
        val file = place("a.rubatobackup")
        val game = addGame(1)
        onMain { auto.choose(file.uri()) }
        games().delete(game)
        addDemo()
        now = 2_000
        leaveApp()
        assertEquals(1_000L, auto.savedAt)
        assertEquals(1, gamesIn(file))
    }

    @Test
    fun aFileWithSomethingInItIsLeftAlone() {
        addGame(1)
        val old = place("old.rubatobackup", "an older backup")
        assertEquals(AutoBackup.Choice.HOLDS_A_BACKUP, onMain { auto.choose(old.uri()) })
        assertEquals("an older backup", old.readText())
        assertNull(device.autoBackup)
        assertEquals(AutoBackup.Status.OFF, auto.status)
    }

    @Test
    fun aPlaceWithoutLastingAccessIsRefusedAndTheOldOneStays() {
        addGame(1)
        val first = place("a.rubatobackup")
        onMain { auto.choose(first.uri()) }
        grants = false
        assertEquals(AutoBackup.Choice.NO_LASTING_ACCESS, onMain { auto.choose(place("b.rubatobackup").uri()) })
        assertEquals(first.uri(), device.autoBackup?.uri)
        assertEquals(AutoBackup.Status.SAVED, auto.status)
    }

    @Test
    fun aMissingFileIsReportedAndAnotherPlaceFixesIt() {
        addGame(1)
        onMain { auto.choose(place("a.rubatobackup").uri()) }
        dir.deleteRecursively()
        addGame(2)
        now = 2_000
        leaveApp()
        assertEquals(AutoBackup.Status.LOST, auto.status)
        assertEquals("the last good backup is not claimed to be newer", 1_000L, auto.savedAt)

        dir.mkdirs()
        val next = place("b.rubatobackup")
        onMain { auto.choose(next.uri()) }
        assertEquals(AutoBackup.Status.SAVED, auto.status)
        assertEquals(2, gamesIn(next))
    }

    @Test
    fun stoppingKeepsTheFileAndWritesNoMore() {
        val file = place("a.rubatobackup")
        addGame(1)
        onMain { auto.choose(file.uri()) }
        onMain { auto.stop() }
        addGame(2)
        leaveApp()
        assertEquals(AutoBackup.Status.OFF, auto.status)
        assertEquals(1, gamesIn(file))
        assertEquals(AutoBackup.Status.OFF, newProcess().status)
    }

    @Test
    fun restoringKeepsBackingUpToTheSameFile() {
        val file = place("a.rubatobackup")
        addGame(1)
        onMain { auto.choose(file.uri()) }
        val other = place("other.rubatobackup")
        addGame(2)
        manager.export(other.uri(), 5)
        addGame(3)
        now = 2_000
        leaveApp()
        assertEquals(3, gamesIn(file))
        manager.restore(manager.inspect(other.uri()))
        RestoreNotice.take(context)
        now = 3_000
        leaveApp()
        assertEquals(file.uri(), device.autoBackup?.uri)
        assertEquals(3_000L, auto.savedAt)
        assertEquals(2, gamesIn(file))
    }

    @Test
    fun theSuggestedNameIsSafeAsAFileName() {
        assertEquals("Rubato-Pixel 4.rubatobackup", AutoBackup.suggestedName("Pixel 4"))
        assertFalse('/' in AutoBackup.suggestedName("SM-A/B:C"))
    }

    @Test
    fun anUnfinishedFirstBackupIsNotShownAsDone() {
        device.autoBackup = AutoBackupFile(place("a.rubatobackup").uri(), null, null)
        assertEquals(AutoBackup.Status.FAILED, newProcess().status)
    }
}
