package com.tqd.streamnow.webrtc

class WebRtcAacEncoder {

    private var ptsUs = 0L
    private val sampleRate = 48_000

    fun queuePcm(
        pcm: ByteArray,
        numFrames: Int,
        sampleRate: Int,
        channels: Int
    ) {
        ptsUs += numFrames * 1_000_000L / sampleRate

        // 👉 Feed pcm vào MediaCodec AAC
        // 👉 Lấy AAC output
        // 👉 Đẩy sang RTMP muxer (JNI)
    }
}