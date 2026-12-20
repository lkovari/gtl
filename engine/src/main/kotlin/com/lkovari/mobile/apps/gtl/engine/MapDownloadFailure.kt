package com.lkovari.mobile.apps.gtl.engine

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathBuilderException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.util.zip.ZipException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

data class ClassifiedDownloadFailure(
    val reason: String,
    val transient: Boolean
)

object MapDownloadFailure {
    const val ReasonTlsCert = "tls_cert"
    const val ReasonOffline = "offline"
    const val ReasonTimeout = "timeout"
    const val ReasonHttp = "http"
    const val ReasonInvalidMap = "invalid_map"
    const val ReasonTooLarge = "too_large"
    const val ReasonNoSpace = "no_space"
    const val ReasonOther = "other"
    const val MaxTransientAttempts = 3

    fun classify(error: Throwable): ClassifiedDownloadFailure {
        val chain = causeChain(error)
        if (chain.any { isCertificateFailure(it) }) {
            return ClassifiedDownloadFailure(ReasonTlsCert, transient = false)
        }
        if (chain.any { it is ZipException }) {
            return ClassifiedDownloadFailure(ReasonInvalidMap, transient = false)
        }
        chain.firstNotNullOfOrNull { networkFailure(it) }?.let { return it }
        if (chain.any { it is SSLHandshakeException || it is SSLPeerUnverifiedException }) {
            return ClassifiedDownloadFailure(ReasonTlsCert, transient = false)
        }
        if (chain.any { it is SSLException }) {
            return ClassifiedDownloadFailure(ReasonOther, transient = true)
        }
        if (error is IOException) {
            return ClassifiedDownloadFailure(ReasonOther, transient = true)
        }
        return ClassifiedDownloadFailure(ReasonOther, transient = false)
    }

    fun fromHttpCode(code: Int): ClassifiedDownloadFailure {
        val transient = code == 408 || code == 429 || code in 500..599
        return ClassifiedDownloadFailure(ReasonHttp, transient)
    }

    fun permanent(reason: String): ClassifiedDownloadFailure {
        return ClassifiedDownloadFailure(reason, transient = false)
    }

    fun shouldRetry(transient: Boolean, runAttemptCount: Int): Boolean {
        return transient && runAttemptCount < MaxTransientAttempts
    }

    fun offersBrowserRecovery(reason: String?): Boolean {
        return reason == ReasonTlsCert
    }

    private fun causeChain(error: Throwable): List<Throwable> {
        val chain = ArrayList<Throwable>()
        val seen = HashSet<Throwable>()
        var current: Throwable? = error
        while (current != null && seen.add(current)) {
            chain.add(current)
            current = current.cause
        }
        return chain
    }

    private fun isCertificateFailure(error: Throwable): Boolean {
        return error is CertificateException ||
            error is CertPathValidatorException ||
            error is CertPathBuilderException
    }

    private fun networkFailure(error: Throwable): ClassifiedDownloadFailure? {
        if (error is SocketTimeoutException) {
            return ClassifiedDownloadFailure(ReasonTimeout, transient = true)
        }
        if (error is UnknownHostException) {
            return ClassifiedDownloadFailure(ReasonOffline, transient = true)
        }
        if (error is ConnectException || error is NoRouteToHostException) {
            return ClassifiedDownloadFailure(ReasonOffline, transient = true)
        }
        if (error is SocketException) {
            return ClassifiedDownloadFailure(ReasonOther, transient = true)
        }
        return null
    }
}
