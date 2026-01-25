package com.tqd.streamnow.webrtc

object AudioPcmBridge {
    private val aacEncoder = WebRtcAacEncoder()

    fun onPcmData(
        pcm: ByteArray,
        sampleRate: Int,
        channels: Int,
        numSamples: Int
    ) {
        aacEncoder.queuePcm(
            pcm,
            numSamples,
            sampleRate,
            channels
        )
    }
}