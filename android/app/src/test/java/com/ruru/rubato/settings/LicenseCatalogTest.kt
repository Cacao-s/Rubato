package com.ruru.rubato.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseCatalogTest {
    @Test
    fun `清單只顯示名稱與版本`() {
        assertEquals("Guava 33.5.0-android", LicenseCatalog.shortTitle("Guava 33.5.0-android (com.google.guava:guava:33.5.0-android, pulled in by LiteRT)"))
        assertEquals("Basic Pitch", LicenseCatalog.shortTitle("Basic Pitch (spotify/basic-pitch), main branch commit fa59"))
        assertEquals("librosa 1.1.0", LicenseCatalog.shortTitle("librosa 1.1.0"))
    }

    @Test
    fun `shared licenses 每份授權檔前兩行是名稱和網址，而且列了該有的幾份`() {
        val dir = File("../../shared/licenses")
        val files = dir.listFiles { f -> f.extension == "txt" }.orEmpty().sortedBy { it.name }
        val names = files.map { it.name }
        for (expected in listOf("librosa", "basic-pitch", "yamnet", "litert", "guava", "outfit", "josefinsans")) {
            assertTrue("missing license for $expected in $names", names.any { it.startsWith(expected) })
        }
        for (f in files) {
            val head = f.useLines { it.take(2).toList() }
            assertTrue("${f.name} needs a title line", head.getOrNull(0).orEmpty().isNotBlank())
            assertTrue("${f.name} needs a source URL on line 2", head.getOrNull(1).orEmpty().contains("http"))
        }
    }
}
