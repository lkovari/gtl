package com.lkovari.mobile.apps.gtl.engine

import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDownloadWorkTest {
    @Test
    fun certificateFailureStopsWithoutRetry() {
        val decision = MapDownloadWork.decide(SSLHandshakeException("expired"), runAttemptCount = 0)
        assertEquals(MapDownloadWork.ActionFail, decision.action)
        assertEquals(MapDownloadFailure.ReasonTlsCert, decision.reason)
    }

    @Test
    fun timeoutRetriesUntilTheAttemptCap() {
        val timeout = java.net.SocketTimeoutException("timeout")
        val first = MapDownloadWork.decide(timeout, runAttemptCount = 0)
        assertEquals(MapDownloadWork.ActionRetry, first.action)
        val last = MapDownloadWork.decide(timeout, runAttemptCount = 3)
        assertEquals(MapDownloadWork.ActionFail, last.action)
        assertEquals(MapDownloadFailure.ReasonTimeout, last.reason)
    }

    @Test
    fun permanentHttpFailureDoesNotRetry() {
        val classified = MapDownloadFailure.fromHttpCode(404)
        val decision = MapDownloadWork.decide(classified, runAttemptCount = 0)
        assertEquals(MapDownloadWork.ActionFail, decision.action)
        assertEquals(MapDownloadFailure.ReasonHttp, decision.reason)
        assertFalse(classified.transient)
    }

    @Test
    fun transientHttpFailureRetries() {
        val classified = MapDownloadFailure.fromHttpCode(503)
        val decision = MapDownloadWork.decide(classified, runAttemptCount = 1)
        assertEquals(MapDownloadWork.ActionRetry, decision.action)
        assertTrue(classified.transient)
    }
}
