package com.tqd.streamnow.webrtc


import android.util.Log

object VideoH264Bridge {

    private const val TAG = "VIDEO"

    @Volatile
    private var sentConfig = false

    @Volatile
    private var lastDropLogMs: Long = 0L

    @Volatile
    private var framesSent: Long = 0

    @Volatile
    private var lastStatsMs: Long = 0L

    fun onSpsPps(
        sps: ByteArray,
        pps: ByteArray
    ) {
        Log.d(TAG, "send SPS/PPS sps=${sps.size} pps=${pps.size}")
        RtmpMuxer.sendVideoConfig(sps, pps)
        sentConfig = true
    }

    /**
     * Accepts a raw H264 access unit.
     * Supported formats:
     * - Annex-B (0x00000001 / 0x000001 start codes)
     * - Single NAL unit (assumed)
     */
    fun onH264Frame(
        nalu: ByteArray,
        ptsUs: Long,
        keyFrame: Boolean
    ) {
        // Many WebRTC / camera pipelines output Annex-B. If the app never calls onSpsPps,
        // we can still extract SPS/PPS from the stream.
        if (!sentConfig) {
            val extracted = extractSpsPpsAnnexB(nalu)
            if (extracted != null) {
                onSpsPps(extracted.first, extracted.second)
            } else {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastDropLogMs > 2000) {
                    lastDropLogMs = now
                    Log.w(TAG, "Drop video: missing SPS/PPS (call onSpsPps or provide Annex-B with SPS/PPS)")
                }
                return
            }
        }

        Log.d(
            TAG,
            "h264=${nalu.size} key=$keyFrame ptsMs=${ptsUs / 1000}"
        )

        RtmpMuxer.sendVideoFrame(
            // Pass through; FlvVideoHelper will convert Annex-B -> AVCC if needed.
            nalu = nalu,
            ptsUs = ptsUs,
            keyFrame = keyFrame
        )

        framesSent++
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastStatsMs > 2000) {
            lastStatsMs = now
            Log.d(TAG, "rtmpVideoFramesSent=$framesSent sentConfig=$sentConfig")
        }
    }

    /**
     * Very small Annex-B parser to grab SPS (type 7) and PPS (type 8).
     * Returns Pair(sps, pps) if found.
     */
    private fun extractSpsPpsAnnexB(data: ByteArray): Pair<ByteArray, ByteArray>? {
        var i = 0
        var sps: ByteArray? = null
        var pps: ByteArray? = null

        fun findStartCode(from: Int): Int {
            var j = from
            while (j + 3 < data.size) {
                if (data[j] == 0.toByte() && data[j + 1] == 0.toByte()) {
                    if (data[j + 2] == 1.toByte()) return j
                    if (j + 3 < data.size && data[j + 2] == 0.toByte() && data[j + 3] == 1.toByte()) return j
                }
                j++
            }
            return -1
        }

        while (true) {
            val start = findStartCode(i)
            if (start < 0) break

            val startCodeLen = if (data[start + 2] == 1.toByte()) 3 else 4
            val nalStart = start + startCodeLen
            val next = findStartCode(nalStart)
            val nalEnd = if (next >= 0) next else data.size

            if (nalStart < nalEnd) {
                val nalType = data[nalStart].toInt() and 0x1F
                when (nalType) {
                    7 -> sps = data.copyOfRange(nalStart, nalEnd)
                    8 -> pps = data.copyOfRange(nalStart, nalEnd)
                }
                if (sps != null && pps != null) {
                    return Pair(sps!!, pps!!)
                }
            }

            i = nalEnd
            if (i >= data.size) break
        }

        return null
    }
}