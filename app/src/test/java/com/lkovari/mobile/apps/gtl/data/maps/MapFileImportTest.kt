package com.lkovari.mobile.apps.gtl.data.maps

import com.lkovari.mobile.apps.gtl.engine.MapDownloadFailure
import com.lkovari.mobile.apps.gtl.engine.OsmMapFile
import com.lkovari.mobile.apps.gtl.tuhu.TuhuCatalog
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapFileImportTest {
    @Test
    fun readableOsmMapInstallsToRegionFile() {
        val dir = kotlin.io.path.createTempDirectory("osm-import").toFile()
        try {
            val source = File(dir, "hungary.map")
            source.writeBytes(readableMapsforgeBytes())
            val mapsDir = File(dir, "maps")
            val result = MapFileImport.installOsm(source, mapsDir, "eu-hungary")
            assertEquals(null, result)
            assertTrue(OsmMapFile.isReadable(File(mapsDir, "eu-hungary.map")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun truncatedOsmMapDoesNotReplaceExistingFile() {
        val dir = kotlin.io.path.createTempDirectory("osm-import-bad").toFile()
        try {
            val mapsDir = File(dir, "maps")
            mapsDir.mkdirs()
            val existing = File(mapsDir, "eu-hungary.map")
            existing.writeBytes(readableMapsforgeBytes())
            val source = File(dir, "broken.map")
            source.writeBytes("mapsforge binary OSM".toByteArray())
            val result = MapFileImport.installOsm(source, mapsDir, "eu-hungary")
            assertEquals(MapDownloadFailure.ReasonInvalidMap, result)
            assertTrue(OsmMapFile.isReadable(existing))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun tuhuZipInstallsReadableMap() {
        val dir = kotlin.io.path.createTempDirectory("tuhu-import-zip").toFile()
        try {
            val zip = File(dir, "tuhu_mapsforge.zip")
            writeZip(zip, readableMapsforgeBytes())
            val mapsDir = File(dir, "maps")
            val themeDir = File(dir, "tuhu")
            val cacheDir = File(dir, "cache")
            val result = MapFileImport.installTuhu(zip, mapsDir, themeDir, cacheDir)
            assertEquals(null, result)
            assertTrue(OsmMapFile.isReadable(File(mapsDir, "${TuhuCatalog.REGION_ID}.map")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun tuhuRawMapInstallsWithoutZip() {
        val dir = kotlin.io.path.createTempDirectory("tuhu-import-map").toFile()
        try {
            val source = File(dir, "tuhu.map")
            source.writeBytes(readableMapsforgeBytes())
            val mapsDir = File(dir, "maps")
            val result = MapFileImport.installTuhu(source, mapsDir, File(dir, "tuhu"), File(dir, "cache"))
            assertEquals(null, result)
            assertTrue(OsmMapFile.isReadable(File(mapsDir, "${TuhuCatalog.REGION_ID}.map")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun halfCutTuhuZipIsInvalidMapAndKeepsExistingFile() {
        val dir = kotlin.io.path.createTempDirectory("tuhu-import-cut").toFile()
        try {
            val mapsDir = File(dir, "maps")
            mapsDir.mkdirs()
            val existing = File(mapsDir, "${TuhuCatalog.REGION_ID}.map")
            existing.writeBytes(readableMapsforgeBytes())
            val zip = File(dir, "tuhu_mapsforge.zip")
            writeZip(zip, readableMapsforgeBytes())
            val cut = zip.readBytes().copyOf(zip.readBytes().size / 2)
            zip.writeBytes(cut)
            val result = MapFileImport.installTuhu(zip, mapsDir, File(dir, "tuhu"), File(dir, "cache"))
            assertEquals(MapDownloadFailure.ReasonInvalidMap, result)
            assertTrue(OsmMapFile.isReadable(existing))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun truncatedTuhuZipDoesNotReplaceExistingFile() {
        val dir = kotlin.io.path.createTempDirectory("tuhu-import-bad").toFile()
        try {
            val mapsDir = File(dir, "maps")
            mapsDir.mkdirs()
            val existing = File(mapsDir, "${TuhuCatalog.REGION_ID}.map")
            existing.writeBytes(readableMapsforgeBytes())
            val themeDir = File(dir, "tuhu")
            themeDir.mkdirs()
            val theme = File(themeDir, "theme.xml")
            theme.writeText("<rendertheme/>")
            val zip = File(dir, "broken.zip")
            zip.writeBytes("not a zip".toByteArray())
            val result = MapFileImport.installTuhu(zip, mapsDir, themeDir, File(dir, "cache"))
            assertEquals(MapDownloadFailure.ReasonInvalidMap, result)
            assertTrue(OsmMapFile.isReadable(existing))
            assertEquals("<rendertheme/>", theme.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancelledPickerLeavesNoInstalledMap() {
        val dir = kotlin.io.path.createTempDirectory("osm-import-cancel").toFile()
        try {
            val mapsDir = File(dir, "maps")
            val result = MapFileImport.installOsm(null, mapsDir, "eu-hungary")
            assertEquals(null, result)
            assertFalse(File(mapsDir, "eu-hungary.map").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun readableMapsforgeBytes(): ByteArray {
        val magic = "mapsforge binary OSM".toByteArray(Charsets.US_ASCII)
        val bytes = ByteArray(4096)
        magic.copyInto(bytes)
        ByteBuffer.wrap(bytes, 28, 8).order(ByteOrder.BIG_ENDIAN).putLong(bytes.size.toLong())
        return bytes
    }

    private fun writeZip(zip: File, mapBytes: ByteArray) {
        ZipOutputStream(zip.outputStream()).use { output ->
            output.putNextEntry(ZipEntry("tuhu.map"))
            output.write(mapBytes)
            output.closeEntry()
        }
    }
}
