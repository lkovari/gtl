package com.lkovari.mobile.apps.gtl.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lkovari.mobile.apps.gtl.R
import com.lkovari.mobile.apps.gtl.data.maps.OsmDownloadBudget
import com.lkovari.mobile.apps.gtl.engine.MapDownloadFailure

fun downloadFailureRes(reason: String?): Int {
    return when (reason) {
        OsmDownloadBudget.ReasonTooLarge -> R.string.osm_too_large
        OsmDownloadBudget.ReasonNoSpace -> R.string.osm_no_space
        MapDownloadFailure.ReasonTlsCert -> R.string.osm_tls_cert
        MapDownloadFailure.ReasonOffline -> R.string.osm_offline
        MapDownloadFailure.ReasonTimeout -> R.string.osm_timeout
        MapDownloadFailure.ReasonHttp -> R.string.osm_http
        MapDownloadFailure.ReasonInvalidMap -> R.string.osm_invalid_map
        else -> R.string.osm_failed
    }
}

fun openMapDownloadInBrowser(context: Context, url: String): Boolean {
    return try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

@Composable
fun MapDownloadFailureBlock(
    reason: String?,
    downloadUrl: String,
    offerRecovery: Boolean,
    pickEnabled: Boolean,
    onPickFile: () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            stringResource(downloadFailureRes(reason)),
            color = MaterialTheme.colorScheme.error
        )
        if (offerRecovery) {
            TextButton(onClick = { openMapDownloadInBrowser(context, downloadUrl) }) {
                Text(stringResource(R.string.osm_open_browser))
            }
            TextButton(onClick = onPickFile, enabled = pickEnabled) {
                Text(stringResource(R.string.osm_pick_file))
            }
        }
    }
}
