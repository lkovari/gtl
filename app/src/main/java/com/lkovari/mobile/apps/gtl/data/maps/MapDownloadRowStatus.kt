package com.lkovari.mobile.apps.gtl.data.maps

import com.lkovari.mobile.apps.gtl.engine.MapDownloadFailure

object MapDownloadRowStatus {
    fun failed(
        workFailed: Boolean,
        importFailed: Boolean,
        importing: Boolean,
        installed: Boolean,
        waitingOffline: Boolean = false
    ): Boolean {
        return (workFailed || importFailed || waitingOffline) && !importing && !installed
    }

    fun waitingOffline(enqueued: Boolean, online: Boolean): Boolean {
        return enqueued && !online
    }

    fun offerRecovery(workReason: String?, installed: Boolean): Boolean {
        return !installed && MapDownloadFailure.offersBrowserRecovery(workReason)
    }
}
