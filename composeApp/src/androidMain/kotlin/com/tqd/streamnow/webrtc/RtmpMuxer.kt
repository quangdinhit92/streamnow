package com.tqd.streamnow.webrtc

import android.util.Log

object RtmpMuxer {

    /**
     * Set this from your app once you have an actual RTMP publisher (socket/JNI/lib).
     * RtmpMuxer will push complete FLV tags to it.
     */
    @Volatile
    var transport: RtmpTransport? = null

    // RTMP/FLV requires non-decreasing timestamps.
    @Volatile
    private var lastTimestampMs: Long = 0L

    @Volatile
    private var lastNullTransportLogMs: Long = 0L

    fun resetTimestamps() {
        lastTimestampMs = 0L
    }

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
        val payload = FlvVideoHelper.buildVideoFrame(nalu, keyFrame)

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
        val t = transport
        if (t == null) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastNullTransportLogMs > 1500) {
                lastNullTransportLogMs = now
                Log.w(
                    "RTMP",
                    "RtmpMuxer.transport is null. Drop FLV tags. (Is RTMPS publisher connected/published?)"
                )
            }
            return
        }

        // Clamp to monotonic increasing timestamps.
        val safeTsMs = if (timestampMs < lastTimestampMs) lastTimestampMs else timestampMs
        lastTimestampMs = safeTsMs

        // FLV tag header: 11 bytes
        // [0] TagType
        // [1..3] DataSize (UI24)
        // [4..6] Timestamp lower 24 bits
        // [7] Timestamp ext
        // [8..10] StreamID (0)
        val tagHeader = ByteArray(11)
        tagHeader[0] = type.toByte()
        writeU24(tagHeader, 1, payload.size)

        val ts = safeTsMs.toInt()
        writeU24(tagHeader, 4, ts and 0x00FF_FFFF)
        tagHeader[7] = ((ts ushr 24) and 0xFF).toByte()
        tagHeader[8] = 0x00
        tagHeader[9] = 0x00
        tagHeader[10] = 0x00

        // PreviousTagSize = header(11) + payload
        val prevTagSize = 11 + payload.size
        val prev = ByteArray(4)
        writeU32(prev, 0, prevTagSize)

        val out = ByteArray(tagHeader.size + payload.size + prev.size)
        var offset = 0
        System.arraycopy(tagHeader, 0, out, offset, tagHeader.size)
        offset += tagHeader.size
        System.arraycopy(payload, 0, out, offset, payload.size)
        offset += payload.size
        System.arraycopy(prev, 0, out, offset, prev.size)

        t.send(out)
    }

    private fun writeU24(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = (value and 0xFF).toByte()
    }

    private fun writeU32(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = ((value ushr 24) and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 3] = (value and 0xFF).toByte()
    }

    /**
     * Parses a complete FLV tag built by this muxer.
     *
     * Input format: 11-byte FLV tag header + payload + 4-byte PreviousTagSize.
     * Output payload is the FLV tag payload ONLY (no FLV header, no prevTagSize).
     */
    internal fun parseFlvTagBytes(flvTagBytes: ByteArray): ParsedFlvTag? {
        if (flvTagBytes.size < 11 + 4) return null

        val tagType = flvTagBytes[0].toInt() and 0xFF
        val dataSize =
            ((flvTagBytes[1].toInt() and 0xFF) shl 16) or
                ((flvTagBytes[2].toInt() and 0xFF) shl 8) or
                (flvTagBytes[3].toInt() and 0xFF)

        if (dataSize < 0) return null

        val tsLower24 =
            ((flvTagBytes[4].toInt() and 0xFF) shl 16) or
                ((flvTagBytes[5].toInt() and 0xFF) shl 8) or
                (flvTagBytes[6].toInt() and 0xFF)
        val tsExt = (flvTagBytes[7].toInt() and 0xFF) shl 24
        val timestampMs = tsExt or tsLower24

        val payloadOffset = 11
        val payloadEnd = payloadOffset + dataSize
        if (payloadEnd + 4 > flvTagBytes.size) return null

        val payload = flvTagBytes.copyOfRange(payloadOffset, payloadEnd)
        return ParsedFlvTag(tagType = tagType, timestampMs = timestampMs, payload = payload)
    }

    internal data class ParsedFlvTag(
        val tagType: Int, // 8 audio, 9 video
        val timestampMs: Int,
        val payload: ByteArray
    )
}