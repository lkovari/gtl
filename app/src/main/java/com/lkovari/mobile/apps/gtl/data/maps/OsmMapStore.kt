package com.lkovari.mobile.apps.gtl.data.maps

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.lkovari.mobile.apps.gtl.engine.MapDownloadFailure
import com.lkovari.mobile.apps.gtl.engine.OsmMapFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class OsmDownloadState(
    val regionId: String?,
    val running: Boolean,
    val progress: Int,
    val failed: Boolean,
    val totalBytes: Long = 0L,
    val failureReason: String? = null,
    val offerRecovery: Boolean = false
)

class OsmMapStore(private val context: Context) {
    private val workManager = WorkManager.getInstance(context.applicationContext)
    private val mapsDir = File(context.applicationContext.filesDir, "maps")
    private val _downloadedRevision = MutableStateFlow(0)
    val downloadedRevision: StateFlow<Int> = _downloadedRevision.asStateFlow()
    private val _regionSizes = MutableStateFlow<Map<String, Long>>(emptyMap())
    val regionSizes: StateFlow<Map<String, Long>> = _regionSizes.asStateFlow()
    private val _importFailures = MutableStateFlow<Map<String, String>>(emptyMap())
    val importFailures: StateFlow<Map<String, String>> = _importFailures.asStateFlow()
    private val _importing = MutableStateFlow<Set<String>>(emptySet())
    val importing: StateFlow<Set<String>> = _importing.asStateFlow()
    private val online = MutableStateFlow(MapDownloadNetwork.online(context.applicationContext))

    init {
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        manager?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    online.value = MapDownloadNetwork.online(context.applicationContext)
                }

                override fun onLost(network: Network) {
                    online.value = MapDownloadNetwork.online(context.applicationContext)
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    online.value = MapDownloadNetwork.online(context.applicationContext)
                }
            }
        )
    }

    fun downloadedFile(regionId: String): File? {
        val file = File(mapsDir, "$regionId.map")
        return file.takeIf { OsmMapFile.isReadable(it) }
    }

    fun listDownloaded(): List<File> {
        if (!mapsDir.exists()) {
            return emptyList()
        }
        return mapsDir.listFiles { file -> file.extension == "map" }
            ?.filter { OsmMapFile.isReadable(it) }
            .orEmpty()
    }

    fun hasDownloadedMap(): Boolean {
        return listDownloaded().isNotEmpty()
    }

    fun observeHasDownloadedMap(): Flow<Boolean> {
        return combine(
            downloadedRevision,
            workManager.getWorkInfosByTagFlow(WORK_TAG)
        ) { _, _ ->
            hasDownloadedMap()
        }
    }

    fun clearImportFailure(regionId: String) {
        _importFailures.value = _importFailures.value - regionId
    }

    fun setImportFailure(regionId: String, reason: String) {
        _importFailures.value = _importFailures.value + (regionId to reason)
    }

    suspend fun importPickedFile(regionId: String, uri: Uri, tuhu: Boolean): String? {
        if (regionId in _importing.value) {
            return null
        }
        _importing.value = _importing.value + regionId
        return try {
            withContext(Dispatchers.IO) {
            mapsDir.mkdirs()
            val incoming = File(mapsDir, "$regionId.import.part")
            val maxBytes = if (tuhu) MapFileImport.tuhuMaxBytes() else MapFileImport.osmMaxBytes()
            val copied = try {
                val input = context.contentResolver.openInputStream(uri)
                if (input == null) {
                    MapDownloadFailure.ReasonInvalidMap
                } else {
                    input.use { stream ->
                        MapFileImport.copyUri(stream, incoming, maxBytes)
                    }
                }
            } catch (error: Exception) {
                MapDownloadFailure.classify(error).reason
            }
            if (copied != null) {
                incoming.delete()
                setImportFailure(regionId, copied)
                return@withContext copied
            }
            val reason = if (tuhu) {
                MapFileImport.installTuhu(
                    incoming,
                    mapsDir,
                    File(context.filesDir, "tuhu"),
                    context.cacheDir
                )
            } else {
                MapFileImport.installOsm(incoming, mapsDir, regionId)
            }
            incoming.delete()
            if (reason == null) {
                clearImportFailure(regionId)
                workManager.cancelUniqueWork(workName(regionId))
                notifyMapsChanged()
            } else {
                setImportFailure(regionId, reason)
            }
            reason
            }
        } finally {
            _importing.value = _importing.value - regionId
        }
    }

    fun enqueue(region: OsmRegion, title: String) {
        clearImportFailure(region.id)
        val request = OneTimeWorkRequestBuilder<OsmDownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInputData(
                workDataOf(
                    OsmDownloadWorker.KEY_REGION_ID to region.id,
                    OsmDownloadWorker.KEY_URL to region.url,
                    OsmDownloadWorker.KEY_TITLE to title
                )
            )
            .addTag(WORK_TAG)
            .build()
        workManager.enqueueUniqueWork(workName(region.id), ExistingWorkPolicy.REPLACE, request)
    }

    suspend fun probeSizes(regions: List<OsmRegion>) {
        val gate = Semaphore(4)
        val found = coroutineScope {
            regions.map { region ->
                async {
                    gate.withPermit {
                        withContext(Dispatchers.IO) {
                            region.id to MapFileDownloader.headLength(region.url)
                        }
                    }
                }
            }.awaitAll().mapNotNull { (id, length) ->
                if (length == null) null else id to length
            }.toMap()
        }
        if (found.isNotEmpty()) {
            _regionSizes.value = _regionSizes.value + found
        }
    }

    fun delete(regionId: String) {
        workManager.cancelUniqueWork(workName(regionId))
        File(mapsDir, "$regionId.map.part").delete()
        File(mapsDir, "$regionId.map").delete()
        File(mapsDir, "$regionId.import.part").delete()
        File(mapsDir, "$regionId.map.import").delete()
        File(mapsDir, "$regionId.map.bak").delete()
        clearImportFailure(regionId)
        notifyMapsChanged()
    }

    fun notifyMapsChanged() {
        _downloadedRevision.value = _downloadedRevision.value + 1
    }

    fun observe(regionId: String): Flow<OsmDownloadState> {
        return combine(
            workManager.getWorkInfosForUniqueWorkFlow(workName(regionId)),
            importFailures,
            importing,
            downloadedRevision,
            online
        ) { infos, failures, importingIds, _, onlineNow ->
            val info = infos.firstOrNull()
            val progress = info?.progress?.getInt(OsmDownloadWorker.KEY_PROGRESS, 0) ?: 0
            val totalBytes = info?.progress?.getLong(OsmDownloadWorker.KEY_TOTAL, 0L) ?: 0L
            val workFailed = info?.state == WorkInfo.State.FAILED
            val workReason = if (workFailed) {
                info.outputData.getString(OsmDownloadWorker.KEY_REASON)
            } else {
                null
            }
            val importReason = failures[regionId]
            val importingNow = regionId in importingIds
            val installed = downloadedFile(regionId) != null
            val waitingOffline = MapDownloadRowStatus.waitingOffline(
                enqueued = info?.state == WorkInfo.State.ENQUEUED,
                online = onlineNow
            )
            OsmDownloadState(
                regionId = regionId,
                running = info?.state == WorkInfo.State.RUNNING ||
                    (info?.state == WorkInfo.State.ENQUEUED && onlineNow) ||
                    importingNow,
                progress = progress,
                failed = MapDownloadRowStatus.failed(
                    workFailed = workFailed,
                    importFailed = importReason != null,
                    importing = importingNow,
                    installed = installed,
                    waitingOffline = waitingOffline
                ),
                totalBytes = totalBytes,
                failureReason = importReason ?: workReason
                    ?: if (waitingOffline) MapDownloadFailure.ReasonOffline else null,
                offerRecovery = MapDownloadRowStatus.offerRecovery(workReason, installed)
            )
        }
    }

    private fun workName(regionId: String): String = "osm-download-$regionId"

    companion object {
        const val WORK_TAG = "osm-download"
    }
}
