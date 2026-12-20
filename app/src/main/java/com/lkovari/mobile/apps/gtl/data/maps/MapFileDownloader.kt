package com.lkovari.mobile.apps.gtl.data.maps

import com.lkovari.mobile.apps.gtl.engine.DownloadBodyMode
import com.lkovari.mobile.apps.gtl.engine.DownloadResume
import com.lkovari.mobile.apps.gtl.engine.MapDownloadFailure
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class MapDownloadStop(
    val reason: String,
    val transient: Boolean = false,
    cause: Throwable? = null
) : Exception(reason, cause)

data class MapDownloadLimits(
    val maxBytes: Long = OsmDownloadBudget.MaxBytes,
    val followRedirects: Boolean = true,
    val maxRedirects: Int = 5,
    val allowUrl: ((URL) -> Boolean)? = null
)

object MapFileDownloader {
    const val USER_AGENT = "GPS Track Logger"

    suspend fun download(
        url: String,
        target: File,
        fallbackUrl: String?,
        onProgress: suspend (copied: Long, total: Long) -> Unit,
        limits: MapDownloadLimits = MapDownloadLimits()
    ) {
        try {
            transfer(url, target, onProgress, limits)
        } catch (stop: MapDownloadStop) {
            if (fallbackUrl != null && canFallback(stop.reason)) {
                if (target.exists()) {
                    target.delete()
                }
                try {
                    transfer(fallbackUrl, target, onProgress, limits)
                } catch (fallbackStop: MapDownloadStop) {
                    if (stop.reason == MapDownloadFailure.ReasonTlsCert) {
                        throw stop
                    }
                    throw fallbackStop
                }
            } else {
                throw stop
            }
        }
    }

    private fun canFallback(reason: String): Boolean {
        return reason != OsmDownloadBudget.ReasonTooLarge &&
            reason != OsmDownloadBudget.ReasonNoSpace &&
            reason != MapDownloadFailure.ReasonInvalidMap
    }

    private suspend fun transfer(
        url: String,
        target: File,
        onProgress: suspend (copied: Long, total: Long) -> Unit,
        limits: MapDownloadLimits
    ) {
        try {
            if (limits.followRedirects) {
                fetch(URL(url), target, onProgress, limits, followRedirects = true)
            } else {
                fetchFollowingPolicy(url, target, onProgress, limits)
            }
        } catch (stop: MapDownloadStop) {
            throw stop
        } catch (error: IOException) {
            val classified = MapDownloadFailure.classify(error)
            throw MapDownloadStop(classified.reason, classified.transient, error)
        }
    }

    private suspend fun fetchFollowingPolicy(
        url: String,
        target: File,
        onProgress: suspend (copied: Long, total: Long) -> Unit,
        limits: MapDownloadLimits
    ) {
        var current = URL(url)
        var hops = 0
        while (hops <= limits.maxRedirects) {
            if (limits.allowUrl != null && !limits.allowUrl.invoke(current)) {
                throw MapDownloadStop(MapDownloadFailure.ReasonOther)
            }
            val redirect = fetch(current, target, onProgress, limits, followRedirects = false)
            if (redirect == null) {
                return
            }
            current = URL(current, redirect)
            hops += 1
        }
        throw MapDownloadStop(MapDownloadFailure.ReasonHttp)
    }

    private suspend fun fetch(
        url: URL,
        target: File,
        onProgress: suspend (copied: Long, total: Long) -> Unit,
        limits: MapDownloadLimits,
        followRedirects: Boolean
    ): String? {
        if (limits.allowUrl != null && !limits.allowUrl.invoke(url)) {
            throw MapDownloadStop(MapDownloadFailure.ReasonOther)
        }
        val existing = if (target.isFile) target.length() else 0L
        val opened = url.openConnection()
        if (opened !is HttpURLConnection) {
            throw MapDownloadStop(MapDownloadFailure.ReasonOther)
        }
        val connection = opened
        connection.setRequestProperty("User-Agent", USER_AGENT)
        DownloadResume.rangeHeader(existing)?.let { range ->
            connection.setRequestProperty("Range", range)
        }
        connection.connectTimeout = 60_000
        connection.readTimeout = 120_000
        connection.instanceFollowRedirects = followRedirects
        try {
            connection.connect()
            val code = connection.responseCode
            if (!followRedirects && code in 300..399) {
                val location = connection.getHeaderField("Location")
                if (location.isNullOrBlank()) {
                    throw MapDownloadStop(MapDownloadFailure.ReasonHttp)
                }
                return location
            }
            if (code !in 200..299) {
                val classified = MapDownloadFailure.fromHttpCode(code)
                throw MapDownloadStop(classified.reason, classified.transient)
            }
            val append = DownloadResume.bodyMode(code, existing) == DownloadBodyMode.Append
            val total = DownloadResume.fullSize(
                existingBytes = existing,
                responseCode = code,
                contentLength = connection.contentLengthLong,
                contentRangeTotal = DownloadResume.contentRangeTotal(
                    connection.getHeaderField("Content-Range")
                )
            )
            if (total > limits.maxBytes) {
                throw MapDownloadStop(OsmDownloadBudget.ReasonTooLarge)
            }
            val usable = target.parentFile?.usableSpace ?: 0L
            OsmDownloadBudget.rejection(total, usable, existing)?.let { reason ->
                throw MapDownloadStop(reason)
            }
            var copied = if (append) existing else 0L
            var lastSpaceCheck = 0L
            connection.inputStream.use { input ->
                FileOutputStream(target, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read = input.read(buffer)
                    while (read >= 0) {
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied > limits.maxBytes || !OsmDownloadBudget.copiedAllowed(copied)) {
                            throw MapDownloadStop(OsmDownloadBudget.ReasonTooLarge)
                        }
                        if (OsmDownloadBudget.shouldRecheckSpace(copied, lastSpaceCheck)) {
                            lastSpaceCheck = copied
                            val space = target.parentFile?.usableSpace ?: 0L
                            if (!OsmDownloadBudget.spaceAllowsMore(space)) {
                                throw MapDownloadStop(OsmDownloadBudget.ReasonNoSpace)
                            }
                        }
                        onProgress(copied, total)
                        read = input.read(buffer)
                    }
                }
            }
            return null
        } finally {
            connection.disconnect()
        }
    }

    fun headLength(url: String): Long? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "HEAD"
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.connectTimeout = 20_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = true
        return try {
            connection.connect()
            val length = connection.contentLengthLong
            if (connection.responseCode in 200..299 && length >= 0L) length else null
        } catch (error: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
