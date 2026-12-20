package com.lkovari.mobile.apps.gtl.engine

import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateExpiredException
import java.util.zip.ZipException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDownloadFailureTest {
    @Test
    fun expiredCertificateIsPermanentTlsFailure() {
        val handshake = SSLHandshakeException("Chain validation failed")
        handshake.initCause(CertificateExpiredException("NotAfter"))
        val classified = MapDownloadFailure.classify(handshake)
        assertEquals(MapDownloadFailure.ReasonTlsCert, classified.reason)
        assertFalse(classified.transient)
    }

    @Test
    fun handshakeWithoutCauseIsPermanentTlsFailure() {
        val classified = MapDownloadFailure.classify(SSLHandshakeException("Handshake failed"))
        assertEquals(MapDownloadFailure.ReasonTlsCert, classified.reason)
        assertFalse(classified.transient)
    }

    @Test
    fun certPathFailureIsPermanentTlsFailure() {
        val classified = MapDownloadFailure.classify(
            IOException("wrapped", CertPathValidatorException("timestamp check failed"))
        )
        assertEquals(MapDownloadFailure.ReasonTlsCert, classified.reason)
        assertFalse(classified.transient)
    }

    @Test
    fun unknownHostIsTransientOffline() {
        val classified = MapDownloadFailure.classify(UnknownHostException("maps.example"))
        assertEquals(MapDownloadFailure.ReasonOffline, classified.reason)
        assertTrue(classified.transient)
    }

    @Test
    fun sslConnectionResetIsNotACertificateFailure() {
        val classified = MapDownloadFailure.classify(
            SSLException("Read error: ssl=0x0: I/O error during system call, Connection reset by peer")
        )
        assertEquals(MapDownloadFailure.ReasonOther, classified.reason)
        assertTrue(classified.transient)
    }

    @Test
    fun handshakeWrappingTimeoutIsTransientTimeout() {
        val handshake = SSLHandshakeException("Handshake failed")
        handshake.initCause(SocketTimeoutException("timeout"))
        val classified = MapDownloadFailure.classify(handshake)
        assertEquals(MapDownloadFailure.ReasonTimeout, classified.reason)
        assertTrue(classified.transient)
    }

    @Test
    fun corruptZipIsPermanentInvalidMap() {
        val classified = MapDownloadFailure.classify(ZipException("invalid zip"))
        assertEquals(MapDownloadFailure.ReasonInvalidMap, classified.reason)
        assertFalse(classified.transient)
    }

    @Test
    fun connectionResetIsTransientOther() {
        val classified = MapDownloadFailure.classify(SocketException("Connection reset"))
        assertEquals(MapDownloadFailure.ReasonOther, classified.reason)
        assertTrue(classified.transient)
    }

    @Test
    fun connectFailureIsTransientOffline() {
        val classified = MapDownloadFailure.classify(ConnectException("Failed to connect"))
        assertEquals(MapDownloadFailure.ReasonOffline, classified.reason)
        assertTrue(classified.transient)
    }

    @Test
    fun socketTimeoutIsTransient() {
        val classified = MapDownloadFailure.classify(SocketTimeoutException("timeout"))
        assertEquals(MapDownloadFailure.ReasonTimeout, classified.reason)
        assertTrue(classified.transient)
    }

    @Test
    fun httpNotFoundIsPermanentHttpFailure() {
        val classified = MapDownloadFailure.fromHttpCode(404)
        assertEquals(MapDownloadFailure.ReasonHttp, classified.reason)
        assertFalse(classified.transient)
    }

    @Test
    fun httpUnavailableIsTransientHttpFailure() {
        val classified = MapDownloadFailure.fromHttpCode(503)
        assertEquals(MapDownloadFailure.ReasonHttp, classified.reason)
        assertTrue(classified.transient)
    }

    @Test
    fun invalidMapReasonIsPermanent() {
        val classified = MapDownloadFailure.permanent(MapDownloadFailure.ReasonInvalidMap)
        assertEquals(MapDownloadFailure.ReasonInvalidMap, classified.reason)
        assertFalse(classified.transient)
    }

    @Test
    fun retriesTransientFailuresUntilTheAttemptCap() {
        assertTrue(MapDownloadFailure.shouldRetry(transient = true, runAttemptCount = 0))
        assertTrue(MapDownloadFailure.shouldRetry(transient = true, runAttemptCount = 2))
        assertFalse(MapDownloadFailure.shouldRetry(transient = true, runAttemptCount = 3))
        assertFalse(MapDownloadFailure.shouldRetry(transient = false, runAttemptCount = 0))
    }
}
