package com.tqd.streamnow.webrtc.rtmp

import android.content.Context
import android.net.wifi.WifiManager
import android.text.format.Formatter
import android.util.Log
import java.net.InetSocketAddress
import java.net.Socket

object RtmpUrlPreflight {

    private const val TAG = "RTMP_PREFLIGHT"

    /**
     * Best-effort helpers. These logs are meant to avoid the common mistake:
     * using 0.0.0.0 / localhost from an Android device when your RTMP server is on your PC.
     */
    fun logCommonMistakes(context: Context, url: String) {
        val lower = url.lowercase()
        if (lower.contains("rtmp://0.0.0.0") || lower.contains("rtmp://127.0.0.1") || lower.contains("rtmp://localhost")) {
            Log.w(
                TAG,
                "You're connecting to a local-only address in the URL: $url. " +
                    "On Android, 127.0.0.1/localhost means the PHONE itself. " +
                    "If your RTMP server is on your PC, use its LAN IP (e.g. rtmp://192.168.x.y:1935/app/stream)."
            )
            val ip = getLocalWifiIp(context)
            if (ip != null) {
                Log.w(TAG, "Device Wi‑Fi IP: $ip (this is NOT the server IP; it helps you confirm same LAN)")
            }
        }
    }

    /** Quick TCP connectivity check (does not validate RTMP protocol). */
    fun canConnect(host: String, port: Int, timeoutMs: Int = 800): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun getLocalWifiIp(context: Context): String? {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val ipInt = wm.connectionInfo?.ipAddress ?: return null
            if (ipInt == 0) return null
            Formatter.formatIpAddress(ipInt)
        } catch (_: Throwable) {
            null
        }
    }
}
