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

        val cleanSps = stripAnnexBStartCode(sps)
        val cleanPps = stripAnnexBStartCode(pps)

        require(cleanSps.isNotEmpty()) { "SPS is empty" }
        require(cleanPps.isNotEmpty()) { "PPS is empty" }

        // We expect raw NAL units. If we accidentally pass avcC here (starts with 0x01 and contains arrays),
        // it's NOT a valid SPS.
        require(cleanSps[0].toInt() and 0x1F == 7) {
            "Invalid SPS NAL type=${cleanSps[0].toInt() and 0x1F} (expected 7). Are you passing avcC instead of raw SPS?"
        }
        require(cleanPps[0].toInt() and 0x1F == 8) {
            "Invalid PPS NAL type=${cleanPps[0].toInt() and 0x1F} (expected 8)."
        }

        // SPS should include at least NAL header + profile/compat/level bytes.
        require(cleanSps.size >= 4) { "SPS too short (${cleanSps.size})" }

        val profile = cleanSps[1].toInt() and 0xFF
        val compat = cleanSps[2].toInt() and 0xFF
        val level = cleanSps[3].toInt() and 0xFF

        val out = java.io.ByteArrayOutputStream(5 + 64 + cleanSps.size + cleanPps.size)

        out.write(0x17) // keyframe + AVC
        out.write(0x00) // AVC packet type: sequence header
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)

        out.write(0x01) // configurationVersion
        out.write(profile)
        out.write(compat)
        out.write(level)
        out.write(0xFF) // lengthSizeMinusOne

        // SPS
        out.write(0xE1) // 1 SPS
        out.write((cleanSps.size ushr 8) and 0xFF)
        out.write(cleanSps.size and 0xFF)
        out.write(cleanSps)

        // PPS
        out.write(0x01) // 1 PPS
        out.write((cleanPps.size ushr 8) and 0xFF)
        out.write(cleanPps.size and 0xFF)
        out.write(cleanPps)

        return out.toByteArray()
    }

    /**
     * Build FLV video frame (H264 NALU)
     *
     * IMPORTANT: For FLV/RTMP AVC, the payload must be AVCC format:
     * - One or more NAL units, each prefixed with 4-byte big-endian length.
     * - NOT Annex-B (00 00 00 01 start codes).
     */
    fun buildVideoFrame(
        nalu: ByteArray,
        keyFrame: Boolean
    ): ByteArray {

        val avccPayload = annexBToAvcc(nalu)

        val size = 5 + avccPayload.size
        val data = ByteArray(size)
        var i = 0

        // FrameType + CodecID
        data[i++] = if (keyFrame) 0x17.toByte() else 0x27.toByte()

        // AVC packet type: 1 = NALU
        data[i++] = 0x01

        // CompositionTime (PTS-DTS), set 0
        data[i++] = 0x00
        data[i++] = 0x00
        data[i++] = 0x00

        // NALU data (AVCC: [len][nal][len][nal]...)
        System.arraycopy(avccPayload, 0, data, i, avccPayload.size)

        return data
    }

    private fun annexBToAvcc(input: ByteArray): ByteArray {
        // If it's already AVCC (doesn't look like Annex-B), keep it as a single NAL.
        if (!looksLikeAnnexB(input)) {
            val out = ByteArray(4 + input.size)
            writeU32(out, 0, input.size)
            System.arraycopy(input, 0, out, 4, input.size)
            return out
        }

        val out = java.io.ByteArrayOutputStream(input.size + 16)

        var pos = 0
        while (true) {
            val start = findStartCode(input, pos)
            if (start < 0) break
            val startLen = if (input[start + 2] == 1.toByte()) 3 else 4
            val nalStart = start + startLen
            val next = findStartCode(input, nalStart)
            val nalEnd = if (next >= 0) next else input.size

            if (nalStart < nalEnd) {
                val nalSize = nalEnd - nalStart
                val len = ByteArray(4)
                writeU32(len, 0, nalSize)
                out.write(len)
                out.write(input, nalStart, nalSize)
            }

            pos = nalEnd
            if (pos >= input.size) break
        }

        return out.toByteArray()
    }

    private fun looksLikeAnnexB(b: ByteArray): Boolean {
        if (b.size < 4) return false
        // 00 00 00 01 or 00 00 01
        return (b[0] == 0.toByte() && b[1] == 0.toByte() &&
            ((b[2] == 0.toByte() && b[3] == 1.toByte()) || b[2] == 1.toByte()))
    }

    private fun findStartCode(data: ByteArray, from: Int): Int {
        var i = from
        while (i + 3 < data.size) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                if (data[i + 2] == 1.toByte()) return i
                if (data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) return i
            }
            i++
        }
        return -1
    }

    private fun stripAnnexBStartCode(nal: ByteArray): ByteArray {
        if (nal.size >= 4 && nal[0] == 0.toByte() && nal[1] == 0.toByte() && nal[2] == 0.toByte() && nal[3] == 1.toByte()) {
            return nal.copyOfRange(4, nal.size)
        }
        if (nal.size >= 3 && nal[0] == 0.toByte() && nal[1] == 0.toByte() && nal[2] == 1.toByte()) {
            return nal.copyOfRange(3, nal.size)
        }
        return nal
    }

    private fun writeU32(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = ((value ushr 24) and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 3] = (value and 0xFF).toByte()
    }
}