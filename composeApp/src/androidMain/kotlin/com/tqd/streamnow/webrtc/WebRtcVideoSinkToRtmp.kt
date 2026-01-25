package com.tqd.streamnow.webrtc

import android.util.Log
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

/**
 * Attaches to a WebRTC [VideoTrack] and forwards raw frames into [WebRtcVideoToRtmpStreamer].
 */
class WebRtcVideoSinkToRtmp(
    private val streamer: WebRtcVideoToRtmpStreamer
) : VideoSink {

    private val TAG = "WEBRTC_RTMP_SINK"

    @Volatile
    private var attachedTrack: VideoTrack? = null

    fun attach(track: VideoTrack) {
        if (attachedTrack === track) return
        detach()
        attachedTrack = track
        Log.d(TAG, "Attaching sink to track=${track.id()}")
        track.addSink(this)
    }

    fun detach() {
        val t = attachedTrack ?: return
        Log.d(TAG, "Detaching sink from track=${t.id()}")
        runCatching { t.removeSink(this) }
        attachedTrack = null
    }

    override fun onFrame(frame: VideoFrame) {
        val buffer = frame.buffer
        val i420 = buffer.toI420() ?: return
        try {
            val y = ByteArray(i420.dataY.remaining())
            i420.dataY.get(y)

            val u = ByteArray(i420.dataU.remaining())
            i420.dataU.get(u)

            val v = ByteArray(i420.dataV.remaining())
            i420.dataV.get(v)

            streamer.onFrame(
                y = y,
                u = u,
                v = v,
                strideY = i420.strideY,
                strideU = i420.strideU,
                strideV = i420.strideV,
                rotation = frame.rotation
            )
        } catch (t: Throwable) {
            Log.e(TAG, "onFrame failed", t)
        } finally {
            i420.release()
        }
    }
}
