package com.tqd.streamnow.webrtc

object FlvVideoHelper {

    /**
     * Build AVC sequence header (SPS + PPS)
     * FLV VideoTag payload (KHÔNG gồm FLV tag header)
     */
    fun buildAvcSequenceHeader(
        sps: ByteArray,
        pps: ByteArray
    ): ByteArray {

        // AVCDecoderConfigurationRecord
        val size =
            5 +                 // fixed header
                    1 + 2 + sps.size +  // SPS
                    1 + 2 + pps.size    // PPS

        val data = ByteArray(size)
        var i = 0

        // FrameType(1) + CodecID(7) = 0x17 (keyframe + AVC)
        data[i++] = 0x17.toByte()
        // AVC packet type: 0 = sequence header
        data[i++] = 0x00
        // CompositionTime (3 bytes)
        data[i++] = 0x00
        data[i++] = 0x00
        data[i++] = 0x00

        // AVCDecoderConfigurationRecord
        data[i++] = 0x01              // configurationVersion
        data[i++] = sps[1]            // AVCProfileIndication
        data[i++] = sps[2]            // profile_compatibility
        data[i++] = sps[3]            // AVCLevelIndication
        data[i++] = 0xFF.toByte()     // lengthSizeMinusOne (4 bytes NALU length)

        // SPS
        data[i++] = 0xE1.toByte()     // numOfSequenceParameterSets = 1
        data[i++] = (sps.size shr 8).toByte()
        data[i++] = sps.size.toByte()
        System.arraycopy(sps, 0, data, i, sps.size)
        i += sps.size

        // PPS
        data[i++] = 0x01              // numOfPictureParameterSets = 1
        data[i++] = (pps.size shr 8).toByte()
        data[i++] = pps.size.toByte()
        System.arraycopy(pps, 0, data, i, pps.size)

        return data
    }

    /**
     * Build FLV video frame (H264 NALU)
     */
    fun buildVideoFrame(
        nalu: ByteArray,
        keyFrame: Boolean
    ): ByteArray {

        val size = 5 + 4 + nalu.size
        val data = ByteArray(size)
        var i = 0

        // FrameType + CodecID
        data[i++] =
            if (keyFrame) 0x17.toByte() else 0x27.toByte()

        // AVC packet type: 1 = NALU
        data[i++] = 0x01

        // CompositionTime (PTS-DTS), set 0
        data[i++] = 0x00
        data[i++] = 0x00
        data[i++] = 0x00

        // NALU length (4 bytes)
        data[i++] = (nalu.size shr 24).toByte()
        data[i++] = (nalu.size shr 16).toByte()
        data[i++] = (nalu.size shr 8).toByte()
        data[i++] = nalu.size.toByte()

        // NALU data
        System.arraycopy(nalu, 0, data, i, nalu.size)

        return data
    }
}