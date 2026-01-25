package com.tqd.streamnow.webrtc

import android.media.MediaCodec
import android.media.MediaCodec.BufferInfo
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer

/**
 * Encodes raw frames coming from WebRTC into H264 and forwards them to [VideoH264Bridge] (which forwards to [RtmpMuxer]).
 *
 * IMPORTANT:
 * - This class expects you to feed I420 frames via [onFrame].
 * - It uses a ByteBuffer (YUV) encoder path for simplicity.
 * - For production / lowest CPU, prefer Surface input encoder.
 */
class WebRtcVideoToRtmpStreamer(
    private val width: Int,
    private val height: Int,
    private val fps: Int = 30,
    private val bitrate: Int = 2_000_000,
) {

    private val TAG = "WEBRTC_RTMP_VIDEO"

    private var codec: MediaCodec? = null
    private var started = false

    @Volatile
    private var basePtsUs: Long = 0L

    @Volatile
    private var framesIn: Long = 0

    @Volatile
    private var framesOut: Long = 0

    private var lastStatMs: Long = 0

    fun start() {
        if (started) return

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) // 1s GOP for RTMP
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel3)
        }

        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start()

        codec = c
        started = true
        basePtsUs = 0L

        Log.d(TAG, "Started H264 encoder ${width}x$height fps=$fps br=$bitrate")
    }

    fun stop() {
        started = false
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        Log.d(TAG, "Stopped")
    }

    /**
     * Feed a single I420 frame.
     *
     * @param y plane Y
     * @param u plane U
     * @param v plane V
     */
    fun onFrame(
        y: ByteArray,
        u: ByteArray,
        v: ByteArray,
        strideY: Int,
        strideU: Int,
        strideV: Int,
        rotation: Int,
    ) {
        if (!started) return
        val c = codec ?: return

        if (basePtsUs == 0L) basePtsUs = SystemClock.elapsedRealtimeNanos() / 1000L
        val ptsUs = SystemClock.elapsedRealtimeNanos() / 1000L - basePtsUs

        val inIndex = c.dequeueInputBuffer(0)
        if (inIndex >= 0) {
            val inBuf = c.getInputBuffer(inIndex) ?: return
            inBuf.clear()

            // Convert I420 planes to a contiguous YUV420 buffer. MediaCodec will accept Flexible.
            // Layout: Y... then U... then V...
            writePlane(inBuf, y, strideY, width, height)
            writePlane(inBuf, u, strideU, width / 2, height / 2)
            writePlane(inBuf, v, strideV, width / 2, height / 2)

            c.queueInputBuffer(inIndex, 0, inBuf.position(), ptsUs, 0)
            framesIn++
        }

        drainEncoder(c)
        maybeLog()
    }

    private fun drainEncoder(c: MediaCodec) {
        val info = BufferInfo()
        while (true) {
            val outIndex = c.dequeueOutputBuffer(info, 0)
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) return

            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val newFormat = c.outputFormat
                val csd0 = newFormat.getByteBuffer("csd-0")
                val csd1 = newFormat.getByteBuffer("csd-1")

                val extracted = extractSpsPpsFromFormat(csd0, csd1)
                if (extracted != null) {
                    VideoH264Bridge.onSpsPps(extracted.first, extracted.second)
                    Log.d(TAG, "Output format changed: sent SPS/PPS")
                } else {
                    Log.w(TAG, "Output format changed but failed to extract SPS/PPS")
                }
                continue
            }

            if (outIndex >= 0) {
                val outBuf = c.getOutputBuffer(outIndex)
                if (outBuf != null && info.size > 0) {
                    val data = ByteArray(info.size)
                    outBuf.position(info.offset)
                    outBuf.limit(info.offset + info.size)
                    outBuf.get(data)

                    val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                    VideoH264Bridge.onH264Frame(data, info.presentationTimeUs, isKey)
                    framesOut++
                }
                c.releaseOutputBuffer(outIndex, false)
            }
        }
    }

    private fun maybeLog() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatMs < 2000) return
        lastStatMs = now
        Log.d(TAG, "framesIn=$framesIn framesOut=$framesOut")
    }

    private fun writePlane(dst: ByteBuffer, src: ByteArray, srcStride: Int, w: Int, h: Int) {
        if (srcStride == w) {
            dst.put(src, 0, w * h)
            return
        }
        var offset = 0
        repeat(h) {
            dst.put(src, offset, w)
            offset += srcStride
        }
    }

    private fun extractSpsPpsFromFormat(csd0: ByteBuffer?, csd1: ByteBuffer?): Pair<ByteArray, ByteArray>? {
        if (csd0 == null) return null

        fun ByteBuffer.toByteArrayCopy(): ByteArray {
            val dup = duplicate()
            dup.clear()
            val out = ByteArray(dup.remaining())
            dup.get(out)
            return out
        }

        // Many devices provide raw SPS in csd-0 and raw PPS in csd-1.
        if (csd1 != null) {
            val sps = csd0.toByteArrayCopy()
            val pps = csd1.toByteArrayCopy()
            if (sps.isNotEmpty() && pps.isNotEmpty()) return Pair(sps, pps)
        }

        // Some devices provide AVCDecoderConfigurationRecord (avcC) in csd-0 (starts with 0x01).
        val avcC = csd0.toByteArrayCopy()
        if (avcC.isNotEmpty() && avcC[0] == 0x01.toByte()) {
            return parseAvcC(avcC)
        }

        return null
    }

    /**
     * Parse AVCDecoderConfigurationRecord (avcC) to extract SPS/PPS.
     * Layout (ISO/IEC 14496-15):
     * [0]=1, [1]=profile, [2]=compat, [3]=level, [4]=lengthSizeMinusOne
     * then SPS/PPS arrays.
     */
    private fun parseAvcC(avcC: ByteArray): Pair<ByteArray, ByteArray>? {
        if (avcC.size < 7) return null
        var i = 0
        if (avcC[i++] != 0x01.toByte()) return null
        i += 3 // profile/compat/level
        i++ // lengthSizeMinusOne

        if (i >= avcC.size) return null
        val numSps = avcC[i++].toInt() and 0x1F
        if (numSps <= 0) return null

        var sps: ByteArray? = null
        loop@ for (n in 0 until numSps) {
            if (i + 2 > avcC.size) return null
            val spsLen = ((avcC[i].toInt() and 0xFF) shl 8) or (avcC[i + 1].toInt() and 0xFF)
            i += 2
            if (i + spsLen > avcC.size) return null
            if (sps == null) {
                sps = avcC.copyOfRange(i, i + spsLen)
            }
            i += spsLen
            if (sps != null) break@loop
        }

        if (sps == null) return null
        if (i >= avcC.size) return null

        val numPps = avcC[i++].toInt() and 0xFF
        if (numPps <= 0) return null

        if (i + 2 > avcC.size) return null
        val ppsLen = ((avcC[i].toInt() and 0xFF) shl 8) or (avcC[i + 1].toInt() and 0xFF)
        i += 2
        if (i + ppsLen > avcC.size) return null
        val pps = avcC.copyOfRange(i, i + ppsLen)

        return Pair(sps, pps)
    }
}
