package com.lkovari.mobile.apps.gtl.data.maps

import com.lkovari.mobile.apps.gtl.engine.MapDownloadFailure
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDownloadRowStatusTest {
    @Test
    fun installedMapHidesFailedDownloadAndRecovery() {
        assertFalse(
            MapDownloadRowStatus.failed(
                workFailed = true,
                importFailed = false,
                importing = false,
                installed = true
            )
        )
        assertFalse(
            MapDownloadRowStatus.offerRecovery(
                workReason = MapDownloadFailure.ReasonTlsCert,
                installed = true
            )
        )
    }

    @Test
    fun tlsFailureOffersRecoveryUntilTheMapIsInstalled() {
        assertTrue(
            MapDownloadRowStatus.failed(
                workFailed = true,
                importFailed = false,
                importing = false,
                installed = false
            )
        )
        assertTrue(
            MapDownloadRowStatus.offerRecovery(
                workReason = MapDownloadFailure.ReasonTlsCert,
                installed = false
            )
        )
    }

    @Test
    fun enqueuedDownloadWithoutNetworkShowsOffline() {
        assertTrue(MapDownloadRowStatus.waitingOffline(enqueued = true, online = false))
        assertTrue(
            MapDownloadRowStatus.failed(
                workFailed = false,
                importFailed = false,
                importing = false,
                installed = false,
                waitingOffline = true
            )
        )
        assertFalse(MapDownloadRowStatus.waitingOffline(enqueued = true, online = true))
    }
}
