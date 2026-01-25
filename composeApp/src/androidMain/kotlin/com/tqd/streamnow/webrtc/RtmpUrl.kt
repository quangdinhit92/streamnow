package com.tqd.streamnow.webrtc

import java.net.URI

data class RtmpUrl(
    val scheme: String,
    val host: String,
    val port: Int,
    val app: String,
    val streamKey: String,
    val tcUrl: String
)

object RtmpUrlParser {
    /**
     * Parses URLs like:
     * - rtmps://host:443/rtmp/<streamKey>
     * - rtmp://host:1935/app/<streamKey>
     */
    fun parse(url: String): RtmpUrl {
        val uri = URI(url)
        val scheme = uri.scheme ?: error("Missing scheme")
        val host = uri.host ?: error("Missing host")
        val port = if (uri.port != -1) uri.port else if (scheme == "rtmps") 443 else 1935

        val path = (uri.path ?: "").trimStart('/')
        val parts = if (path.isBlank()) emptyList() else path.split('/')
        require(parts.size >= 2) { "Invalid RTMP URL path: $path" }

        val app = parts.dropLast(1).joinToString("/")
        val streamKey = parts.last()
        val tcUrl = "$scheme://$host:$port/$app"

        return RtmpUrl(
            scheme = scheme,
            host = host,
            port = port,
            app = app,
            streamKey = streamKey,
            tcUrl = tcUrl
        )
    }
}
