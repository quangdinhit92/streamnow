package com.tqd.streamnow.webrtc

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log

class WebRtcAacEncoder {


    private val sampleRate = 48_000
    private val channels = 2
    private val bitrate = 128_000


    private var ptsUs = 0L
    private var sentConfig = false


    private val codec: MediaCodec =
        MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)


    init {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            sampleRate,
            channels
        )
        format.setInteger(
            MediaFormat.KEY_AAC_PROFILE,
            MediaCodecInfo.CodecProfileLevel.AACObjectLC
        )
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096)


        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }


    fun queuePcm(
        pcm: ByteArray,
        numSamples: Int,
        sampleRate: Int,
        channels: Int
    ) {
        ptsUs += numSamples * 1_000_000L / sampleRate


        val inIndex = codec.dequeueInputBuffer(10_000)
        if (inIndex >= 0) {
            val inBuf = codec.getInputBuffer(inIndex)!!
            inBuf.clear()
            inBuf.put(pcm)
            codec.queueInputBuffer(
                inIndex,
                0,
                pcm.size,
                ptsUs,
                0
            )
        }


        drainOutput()
    }


    private fun drainOutput() {
        val info = MediaCodec.BufferInfo()


        while (true) {
            val outIndex = codec.dequeueOutputBuffer(info, 0)
            if (outIndex < 0) break


            val outBuf = codec.getOutputBuffer(outIndex)!!
            val aac = ByteArray(info.size)
            outBuf.get(aac)
            outBuf.clear()


            if (!sentConfig) {
                val asc = buildAacAsc()
                RtmpMuxer.sendAacSequenceHeader(asc)
                sentConfig = true
            }


            Log.d("AAC", "aac=${aac.size} pts=${info.presentationTimeUs}")


            RtmpMuxer.sendAacFrame(aac, info.presentationTimeUs)
            codec.releaseOutputBuffer(outIndex, false)
        }
    }


    private fun buildAacAsc(): ByteArray {
        val audioObjectType = 2 // AAC LC
        val samplingIndex = 3 // 48kHz
        val channelConfig = channels


        val asc = ByteArray(2)
        asc[0] = ((audioObjectType shl 3) or (samplingIndex shr 1)).toByte()
        asc[1] = (((samplingIndex and 1) shl 7) or (channelConfig shl 3)).toByte()
        return asc
    }
}