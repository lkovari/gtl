package com.lkovari.mobile.apps.gtl.engine

data class MapDownloadWorkDecision(
    val action: String,
    val reason: String
)

object MapDownloadWork {
    const val ActionRetry = "retry"
    const val ActionFail = "fail"

    fun decide(error: Throwable, runAttemptCount: Int): MapDownloadWorkDecision {
        return decide(MapDownloadFailure.classify(error), runAttemptCount)
    }

    fun decide(classified: ClassifiedDownloadFailure, runAttemptCount: Int): MapDownloadWorkDecision {
        if (MapDownloadFailure.shouldRetry(classified.transient, runAttemptCount)) {
            return MapDownloadWorkDecision(ActionRetry, classified.reason)
        }
        return MapDownloadWorkDecision(ActionFail, classified.reason)
    }
}
