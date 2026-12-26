package com.ruru.rubato.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.db.BackgroundStore
import com.ruru.rubato.db.DbGameSettingsStore
import com.ruru.rubato.db.RubatoDatabase
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.db.RubatoSchema
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.play.PlayGame
import com.ruru.rubato.play.PlayLayout
import com.ruru.rubato.play.PlayPhase
import com.ruru.rubato.play.PlayPicture
import com.ruru.rubato.play.PlayRenderer
import com.ruru.rubato.play.PlayScene
import com.ruru.rubato.prepare.PrepareAlert
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.prototype.PrototypeSettings
import com.ruru.rubato.ui.AppDriver
import com.ruru.rubato.ui.Screen
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundTest {
    private val context = AppDriver.instrumentation.targetContext

    /** Left half red, right half blue; [orientation] 3 is a photo taken upside down. */
    private fun photo(width: Int, height: Int, orientation: Int = 1): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, width / 2f, height.toFloat(), Paint().apply { color = Color.RED })
        }
        val file = File.createTempFile("photo", ".jpg", context.cacheDir)
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            if (orientation != 1) {
                android.media.ExifInterface(file.path).apply {
                    setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "$orientation")
                    saveAttributes()
                }
            }
            return file.readBytes()
        } finally {
            file.delete()
        }
    }

    private fun Bitmap.at(x: Double, y: Double): Int = getPixel((x * width).toInt(), (y * height).toInt())

    private fun assertColor(expected: Int, actual: Int) =
        assertTrue("expected ${Integer.toHexString(expected)}, was ${Integer.toHexString(actual)}", listOf(Color::red, Color::green, Color::blue).all { abs(it(expected) - it(actual)) < 25 })

    @Test
    fun aPhotoIsStoredUprightAndNoLargerThanNeeded() {
        val image = PictureCodec.image(PictureCodec.stored(photo(5120, 1440, orientation = 3))!!, 10_000)!!
        assertEquals(2560 to 720, image.width to image.height)
        assertColor(Color.BLUE, image.at(0.2, 0.5))
    }

    @Test
    fun beforeAndroid9EveryOrientationIsTurnedUpright() {
        val portrait = PictureCodec.decodedBeforePie(photo(1600, 900, orientation = 6), 800)!!
        assertEquals(450 to 800, portrait.width to portrait.height)
        assertColor(Color.RED, portrait.at(0.5, 0.2))
        for (orientation in 1..8) {
            val data = photo(800, 400, orientation)
            val expected = PictureCodec.image(data, 400)!!
            val image = PictureCodec.decodedBeforePie(data, 400)!!
            assertEquals("$orientation", expected.width to expected.height, image.width to image.height)
            for ((x, y) in listOf(0.2 to 0.2, 0.8 to 0.2, 0.2 to 0.8)) assertColor(expected.at(x, y), image.at(x, y))
        }
        assertNull(PictureCodec.decodedBeforePie("not a picture".toByteArray(), 800))
    }

    @Test
    fun somethingElseIsNotAPicture() {
        assertNull(PictureCodec.stored("not a picture".toByteArray()))
        assertNull(PictureCodec.stored(ByteArray(0)))
    }

    @Test
    fun blurSmoothsTheMiddleAndKeepsTheEdges() {
        val image = PictureCodec.image(photo(1600, 900), 1600)!!
        assertSame(image, PictureCodec.blurred(image, 0))
        for (percent in listOf(5, 20, 100)) {
            val blurred = PictureCodec.blurred(image, percent)
            assertEquals(16.0 / 9, blurred.width.toDouble() / blurred.height, 0.05)
            val sigma = percent / 100.0 * PlayPicture.MAX_BLUR
            val expected = mapOf(-sigma to 0.841, 0.0 to 0.5, sigma to 0.159)
            for ((away, share) in expected) assertEquals("$percent% at $away", share * 255, Color.red(blurred.at(0.5 + away, 0.5)).toDouble(), 30.0)
            assertColor(Color.RED, blurred.at(0.01, 0.01))
            assertColor(Color.BLUE, blurred.at(0.99, 0.99))
        }
    }

    /** A detailed photo is more than the 2 MB that one row of a query result can hold. */
    @Test
    fun aLargePictureComesBackFromTheDatabase() {
        val store = BackgroundStore(RubatoDatabase(AndroidSqliteDriver(RubatoSchema, context, name = null)))
        val noise = Bitmap.createBitmap(IntArray(2560 * 1920) { Random.nextInt() or (0xFF shl 24) }, 2560, 1920, Bitmap.Config.ARGB_8888)
        val photo = ByteArrayOutputStream().also { noise.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        val stored = PictureCodec.stored(photo)!!
        assertTrue("${stored.size}", stored.size > 2_200_000)
        store.save(stored)
        assertTrue(stored.contentEquals(store.load()))
    }

    @Test
    fun ownPictureReplacesTheBackgroundOfTheTheme() {
        val before = AppTheme.colors.id
        try {
            for (theme in AppTheme.all) {
                AppTheme.select(theme.id)
                fun middle(dim: Float): Int {
                    val picture = PlayPicture(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }, dim)
                    val rules = PrototypeSettings()
                    val game = PlayGame(DemoChart.build(), 0, 34_000, rules.judgeConfig(), rules.tPre, 0.0)
                    val scene = PlayScene(game, silent = false).apply { displayMs = 10.0 }
                    game.snapshot(scene.frame, scene.displayMs)
                    val screen = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
                    PlayRenderer(null, null, picture).draw(Canvas(screen), PlayLayout.fit(1920, 1080), scene)
                    return screen.at(0.1, 0.5)
                }
                assertEquals(Color.RED, middle(0f))
                val mixed = middle(0.5f)
                assertTrue("${theme.id} ${Integer.toHexString(mixed)}", Color.red(mixed) in 101..254 && Color.blue(mixed) > 5)
            }
        } finally {
            AppTheme.select(before)
        }
    }

    private fun withBackground(body: AppDriver.(BackgroundModel) -> Unit) {
        val db = RubatoDb.get(context)
        val settings = DbGameSettingsStore(db)
        val settingsBefore = settings.load()
        val pictureBefore = BackgroundStore(db).load()
        try {
            AppDriver.run { body(onMain { vm.settingsState.reload(); vm.background }) }
        } finally {
            settings.save(settingsBefore)
            BackgroundStore(db).run { if (pictureBefore == null) delete() else save(pictureBefore) }
        }
    }

    private fun AppDriver.choose(photo: ByteArray?) {
        val model = onMain { vm.background }
        val job = onMain { model.choose { photo } }
        waitUntil("the picture") { job.isCompleted }
    }

    @Test
    fun theChosenPictureIsUsedInEveryGameUntilItIsSwitchedOff() = withBackground { model ->
        DeviceStore(context).tutorialSeen = true
        val id = vm.games.create(null, 0, 10_000, ChartJson.decode(ChartJson.encode(DemoChart.build())), 1L)
        fun play() {
            onMain { vm.openPrepare(id) }
            waitUntil("the song question") { vm.prepare?.alerts?.firstOrNull() == PrepareAlert.MissingMusic }
            onMain { vm.acceptMissingMusic() }
            onMain { if (vm.prepare?.alerts?.firstOrNull() is PrepareAlert.TouchLimit) vm.acceptTouchLimit() }
            waitUntil("the game started") { vm.play?.phase == PlayPhase.Playing && vm.screen == Screen.PLAY }
            Thread.sleep(500)
        }

        /** The photo is red on the left and blue on the right; no theme is. */
        fun photoIsOnScreen(): Boolean {
            val screen = AppDriver.instrumentation.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
            val (left, right) = listOf(0.01, 0.99).map { screen.at(it, 0.5) }
            return Color.red(left) > Color.blue(left) + 60 && Color.blue(right) > Color.red(right) + 60
        }

        fun leave() = onMain {
            vm.play!!.quit()
            vm.exitPlay()
        }
        try {
            waitUntil("the new game") { vm.list.any { it.id == id } }
            choose(photo(1600, 900))
            assertTrue(onMain { !model.failed && model.preview != null && vm.settingsState.game.background.on })
            onMain { vm.settingsState.setBackground(vm.settingsState.game.background.copy(dim = 30)) }
            play()
            assertEquals(0.3f, onMain { model.picture!!.dim })
            assertTrue(photoIsOnScreen())
            leave()
            assertNull("both pictures are freed on S1", onMain { model.picture ?: model.preview })

            onMain { vm.openEditor(id) }
            waitUntil("the editor") { vm.editor != null && vm.screen == Screen.EDIT }
            assertNotNull("the trial shows it too", onMain { model.picture })
            onMain { vm.editor!!.discardAndLeave() }

            onMain { vm.settingsState.setBackground(vm.settingsState.game.background.copy(on = false)) }
            play()
            assertNull(onMain { model.picture })
            assertFalse(photoIsOnScreen())
            leave()
        } finally {
            vm.games.delete(id)
        }
    }

    @Test
    fun aBrokenFileKeepsTheOldPicture() = withBackground { model ->
        choose(photo(800, 600))
        choose(byteArrayOf(1, 2, 3))
        assertTrue(onMain { model.failed && model.preview != null })
        choose(null)
        assertTrue(onMain { model.failed })
        val removed = onMain { model.remove() }
        waitUntil("removed") { removed.isCompleted }
        assertTrue(onMain { !model.failed && model.preview == null && !vm.settingsState.game.background.on })
        val loaded = onMain { model.loadPreview() }
        waitUntil("looked") { loaded.isCompleted }
        assertTrue(onMain { model.loaded && model.preview == null })
        assertFalse(onMain { model.busy })
    }
}
