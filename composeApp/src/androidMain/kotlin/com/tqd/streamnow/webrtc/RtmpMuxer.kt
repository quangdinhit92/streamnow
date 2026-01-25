package com.tqd.streamnow.webrtc

import android.util.Log

object RtmpMuxer {

    fun sendAacSequenceHeader(asc: ByteArray) {
        Log.d("RTMP", "send AAC sequence header")
        val payload = ByteArray(2 + asc.size)
        payload[0] = 0xAF.toByte()
        payload[1] = 0x00
        System.arraycopy(asc, 0, payload, 2, asc.size)

        sendFlvTag(type = 8, timestampMs = 0, payload = payload)
    }

    fun sendAacFrame(aac: ByteArray, ptsUs: Long) {
        val payload = ByteArray(2 + aac.size)
        payload[0] = 0xAF.toByte()
        payload[1] = 0x01
        System.arraycopy(aac, 0, payload, 2, aac.size)

        sendFlvTag(
            type = 8,
            timestampMs = ptsUs / 1000,
            payload = payload
        )
    }

    fun sendVideoConfig(sps: ByteArray, pps: ByteArray) {
        val config = FlvVideoHelper.buildAvcSequenceHeader(sps, pps)
        sendFlvTag(type = 9, timestampMs = 0, payload = config)
    }

    fun sendVideoFrame(
        nalu: ByteArray,
        ptsUs: Long,
        keyFrame: Boolean
    ) {
        val payload =
            FlvVideoHelper.buildVideoFrame(nalu, keyFrame)

        sendFlvTag(
            type = 9,
            timestampMs = ptsUs / 1000,
            payload = payload
        )
    }

    private fun sendFlvTag(
        type: Int,            // 8=audio, 9=video
        timestampMs: Long,
        payload: ByteArray
    ) {
        // TODO:
        // - Build FLV tag header (11 bytes)
        // - Write payload
        // - Write previousTagSize
        // - Send via RTMP socket / JNI
    }
}