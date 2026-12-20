package com.lkovari.mobile.apps.gtl.data.maps

import com.lkovari.mobile.apps.gtl.engine.MapDownloadFailure
import com.lkovari.mobile.apps.gtl.engine.OsmMapFile
import com.lkovari.mobile.apps.gtl.tuhu.TuhuCatalog
import com.lkovari.mobile.apps.gtl.tuhu.TuhuDownloadCleanup
import com.lkovari.mobile.apps.gtl.tuhu.TuhuDownloadPolicy
import com.lkovari.mobile.apps.gtl.tuhu.TuhuZip
import java.io.EOFException
import java.io.File
import java.io.InputStream

object MapFileImport {
    fun installOsm(source: File?, mapsDir: File, regionId: String): String? {
        if (source == null) {
            return null
        }
        mapsDir.mkdirs()
        return try {
            replaceKeepingPrevious(source, File(mapsDir, "$regionId.map"), mapsDir)
        } catch (error: Exception) {
            classifyCopy(error, mapsDir)
        }
    }

    fun installTuhu(source: File?, mapsDir: File, themeDir: File, cacheDir: File): String? {
        if (source == null) {
            return null
        }
        mapsDir.mkdirs()
        val target = File(mapsDir, "${TuhuCatalog.REGION_ID}.map")
        val staging = File(mapsDir, "${TuhuCatalog.REGION_ID}.map.staging")
        return try {
            if (OsmMapFile.isReadable(source)) {
                return replaceKeepingPrevious(source, target, mapsDir)
            }
            val extractDir = File(cacheDir, "tuhu-extract")
            val extracted = TuhuZip.extract(source, extractDir)
            extracted.mapFile.copyTo(staging, overwrite = true)
            val placed = replaceKeepingPrevious(staging, target, mapsDir)
            if (placed != null) {
                extractDir.deleteRecursively()
                return placed
            }
            val theme = extracted.themeFile
            if (theme != null) {
                themeDir.mkdirs()
                theme.copyTo(File(themeDir, "theme.xml"), overwrite = true)
            }
            extractDir.deleteRecursively()
            null
        } catch (error: Exception) {
            TuhuDownloadCleanup.purgeFailedAttempt(mapsDir, cacheDir)
            staging.delete()
            classifyCopy(error, mapsDir)
        }
    }

    fun copyUri(input: InputStream, target: File, maxBytes: Long): String? {
        target.parentFile?.mkdirs()
        return try {
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                var read = input.read(buffer)
                while (read >= 0) {
                    copied += read
                    if (copied > maxBytes) {
                        target.delete()
                        return MapDownloadFailure.ReasonTooLarge
                    }
                    val space = target.parentFile?.usableSpace ?: 0L
                    if (space <= OsmDownloadBudget.ReserveBytes) {
                        target.delete()
                        return MapDownloadFailure.ReasonNoSpace
                    }
                    output.write(buffer, 0, read)
                    read = input.read(buffer)
                }
            }
            null
        } catch (error: Exception) {
            target.delete()
            classifyCopy(error, target.parentFile ?: target)
        }
    }

    fun osmMaxBytes(): Long = OsmDownloadBudget.MaxBytes

    fun tuhuMaxBytes(): Long = TuhuDownloadPolicy.MaxDownloadBytes

    internal fun replaceKeepingPrevious(staging: File, target: File, mapsDir: File): String? {
        if (!OsmMapFile.isReadable(staging)) {
            staging.delete()
            return MapDownloadFailure.ReasonInvalidMap
        }
        val backup = File(mapsDir, "${target.name}.bak")
        backup.delete()
        val hadTarget = target.isFile
        if (hadTarget && !target.renameTo(backup)) {
            staging.delete()
            return MapDownloadFailure.ReasonOther
        }
        val placed = if (staging.renameTo(target)) {
            true
        } else {
            try {
                staging.copyTo(target, overwrite = true)
                staging.delete()
                true
            } catch (error: Exception) {
                target.delete()
                if (hadTarget) {
                    backup.renameTo(target)
                }
                staging.delete()
                return classifyCopy(error, mapsDir)
            }
        }
        if (!placed || !OsmMapFile.isReadable(target)) {
            target.delete()
            if (hadTarget) {
                backup.renameTo(target)
            }
            staging.delete()
            return MapDownloadFailure.ReasonInvalidMap
        }
        backup.delete()
        return null
    }

    private fun classifyCopy(error: Exception, dir: File): String {
        val space = dir.usableSpace
        if (space <= OsmDownloadBudget.ReserveBytes) {
            return MapDownloadFailure.ReasonNoSpace
        }
        if (error is IllegalStateException || error is EOFException) {
            return MapDownloadFailure.ReasonInvalidMap
        }
        return MapDownloadFailure.classify(error).reason
    }
}
