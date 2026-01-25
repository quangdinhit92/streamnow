package com.tqd.streamnow.webrtc


import android.util.Log

object VideoH264Bridge {

    private var sentConfig = false

    fun onSpsPps(
        sps: ByteArray,
        pps: ByteArray
    ) {
        Log.d("VIDEO", "send SPS/PPS")
        RtmpMuxer.sendVideoConfig(sps, pps)
        sentConfig = true
    }

    fun onH264Frame(
        nalu: ByteArray,
        ptsUs: Long,
        keyFrame: Boolean
    ) {
        if (!sentConfig) return

        Log.d(
            "VIDEO",
            "nalu=${nalu.size} key=$keyFrame pts=${ptsUs / 1000}"
        )

        RtmpMuxer.sendVideoFrame(
            nalu = nalu,
            ptsUs = ptsUs,
            keyFrame = keyFrame
        )
    }
}