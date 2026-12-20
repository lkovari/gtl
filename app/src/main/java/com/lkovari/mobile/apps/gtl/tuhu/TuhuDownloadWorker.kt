package com.lkovari.mobile.apps.gtl.tuhu

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lkovari.mobile.apps.gtl.GtlApplication
import com.lkovari.mobile.apps.gtl.data.maps.MapDownloadLimits
import com.lkovari.mobile.apps.gtl.data.maps.MapDownloadNotice
import com.lkovari.mobile.apps.gtl.data.maps.MapDownloadStop
import com.lkovari.mobile.apps.gtl.data.maps.MapFileDownloader
import com.lkovari.mobile.apps.gtl.data.maps.MapFileImport
import com.lkovari.mobile.apps.gtl.data.maps.OsmDownloadBudget
import com.lkovari.mobile.apps.gtl.data.maps.OsmDownloadWorker
import com.lkovari.mobile.apps.gtl.diagnostics.AppErrorLog
import com.lkovari.mobile.apps.gtl.engine.ClassifiedDownloadFailure
import com.lkovari.mobile.apps.gtl.engine.MapDownloadFailure
import com.lkovari.mobile.apps.gtl.engine.MapDownloadWork
import java.io.EOFException
import java.io.File
import kotlinx.coroutines.CancellationException

class TuhuDownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val url = inputData.getString(OsmDownloadWorker.KEY_URL) ?: TuhuCatalog.ZIP_URL
        val mapsDir = File(applicationContext.filesDir, "maps")
        mapsDir.mkdirs()
        val zipPart = File(mapsDir, "${TuhuCatalog.REGION_ID}.zip.part")
        val extractDir = File(applicationContext.cacheDir, "tuhu-extract")
        val target = File(mapsDir, "${TuhuCatalog.REGION_ID}.map")
        val themeTarget = File(applicationContext.filesDir, "tuhu/theme.xml")
        val title = inputData.getString(OsmDownloadWorker.KEY_TITLE) ?: TuhuCatalog.REGION_ID
        return try {
            MapDownloadNotice.promote(this, TuhuCatalog.REGION_ID, title)
            MapFileDownloader.download(
                url = url,
                target = zipPart,
                fallbackUrl = null,
                limits = MapDownloadLimits(
                    maxBytes = TuhuDownloadPolicy.MaxDownloadBytes,
                    followRedirects = false,
                    maxRedirects = TuhuDownloadPolicy.MaxRedirects,
                    allowUrl = { candidate -> TuhuDownloadPolicy.isAllowedUrl(candidate) }
                ),
                onProgress = { copied, total ->
                    val progress = if (total > 0L) {
                        ((copied * 100L) / total).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    setProgress(
                        workDataOf(
                            OsmDownloadWorker.KEY_PROGRESS to progress,
                            OsmDownloadWorker.KEY_BYTES to copied,
                            OsmDownloadWorker.KEY_TOTAL to total
                        )
                    )
                }
            )
            extractDir.deleteRecursively()
            val extracted = try {
                TuhuZip.extract(zipPart, extractDir)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                throw extractStop(error, mapsDir)
            }
            val staging = File(mapsDir, "${TuhuCatalog.REGION_ID}.map.staging")
            extracted.mapFile.copyTo(staging, overwrite = true)
            val placed = MapFileImport.replaceKeepingPrevious(staging, target, mapsDir)
            if (placed != null) {
                throw MapDownloadStop(placed)
            }
            val theme = extracted.themeFile
            if (theme != null) {
                themeTarget.parentFile?.mkdirs()
                theme.copyTo(themeTarget, overwrite = true)
            }
            zipPart.delete()
            extractDir.deleteRecursively()
            (applicationContext as? GtlApplication)?.osmMapStore?.notifyMapsChanged()
            Result.success(workDataOf(OsmDownloadWorker.KEY_FILE to target.absolutePath))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (stop: MapDownloadStop) {
            AppErrorLog.record("tuhu.download", stop)
            settle(stop.reason, stop.transient, mapsDir)
        } catch (error: Exception) {
            AppErrorLog.record("tuhu.download", error)
            val classified = MapDownloadFailure.classify(error)
            settle(classified.reason, classified.transient, mapsDir)
        }
    }

    private fun extractStop(error: Exception, mapsDir: File): MapDownloadStop {
        val classified = MapDownloadFailure.classify(error)
        val space = mapsDir.usableSpace
        val reason = when {
            classified.reason == MapDownloadFailure.ReasonInvalidMap -> MapDownloadFailure.ReasonInvalidMap
            error is IllegalStateException -> MapDownloadFailure.ReasonInvalidMap
            error is EOFException -> MapDownloadFailure.ReasonInvalidMap
            space <= OsmDownloadBudget.ReserveBytes ->
                MapDownloadFailure.ReasonNoSpace
            else -> classified.reason
        }
        val transient = reason != MapDownloadFailure.ReasonInvalidMap &&
            reason != MapDownloadFailure.ReasonNoSpace &&
            classified.transient
        return MapDownloadStop(reason, transient, error)
    }

    private fun settle(reason: String, transient: Boolean, mapsDir: File): Result {
        val decision = MapDownloadWork.decide(
            ClassifiedDownloadFailure(reason, transient),
            runAttemptCount
        )
        if (decision.action == MapDownloadWork.ActionRetry) {
            return Result.retry()
        }
        TuhuDownloadCleanup.purgeFailedAttempt(mapsDir, applicationContext.cacheDir)
        return Result.failure(workDataOf(OsmDownloadWorker.KEY_REASON to decision.reason))
    }
}
