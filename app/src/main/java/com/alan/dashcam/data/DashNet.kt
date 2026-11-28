package com.alan.dashcam.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 记录仪的 Wi-Fi 没有互联网，Android 默认会把流量走移动数据。
 * 这里主动请求 Wi-Fi 网络，并让 HTTP 请求直接从这条 Wi-Fi 发出，
 * 所以不用再手动关移动数据。
 */
object DashNet {
    @Volatile
    private var network: Network? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private val clients = ConcurrentHashMap<String, OkHttpClient>()

    val wifiAvailable = MutableStateFlow(false)

    @Synchronized
    fun start(context: Context) {
        if (callback != null) return
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) {
                network = n
                wifiAvailable.value = true
            }

            override fun onLost(n: Network) {
                if (network == n) {
                    network = null
                    wifiAvailable.value = false
                }
            }
        }
        try {
            cm.requestNetwork(request, cb)
            callback = cb
        } catch (e: Exception) {
            callback = null
        }
    }

    /** 直播预览(RTSP)用：让整个进程走 Wi-Fi 网络 */
    fun bind(context: Context, on: Boolean) {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        try {
            cm.bindProcessToNetwork(if (on) network else null)
        } catch (e: Exception) {
        }
    }

    fun client(readTimeoutSec: Long = 8): OkHttpClient {
        val n = network
        val key = "${n?.toString() ?: "default"}-$readTimeoutSec"
        return clients.getOrPut(key) {
            val b = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
            if (n != null) b.socketFactory(n.socketFactory)
            b.build()
        }
    }
}
