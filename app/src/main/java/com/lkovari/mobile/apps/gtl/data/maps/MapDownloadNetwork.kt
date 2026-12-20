package com.lkovari.mobile.apps.gtl.data.maps

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

object MapDownloadNetwork {
    fun online(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
