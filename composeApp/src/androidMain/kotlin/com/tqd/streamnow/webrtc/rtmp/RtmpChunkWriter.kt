
package com.tqd.streamnow.webrtc.rtmp

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal RTMP chunk writer (fmt0 + continuation fmt3) for sending commands/audio/video.
 * Not a full RTMP stack, but enough to publish to typical ingest servers when paired with handshake + AMF0.
 */
class RtmpChunkWriter(
    private val out: OutputStream,
    private var chunkSize: Int = 128
) {

    fun setChunkSize(newSize: Int) {
        chunkSize = newSize
    }

    /**
     * Writes one RTMP message split into chunks.
     *
     * @param csid chunk stream id (e.g., 3 for commands, 4 for audio, 6 for video)
     * @param typeId RTMP message type (20 AMF0 command, 8 audio, 9 video, 1 set chunk size, 5 window ack, 6 peer bandwidth)
     * @param msgStreamId message stream id (0 for protocol control / connect, 1 for media)
     * @param timestampMs message timestamp in ms
     */
    fun writeMessage(
        csid: Int,
        typeId: Int,
        msgStreamId: Int,
        timestampMs: Int,
        payload: ByteArray
    ) {
        var offset = 0
        var fmt = 0

        val messageLength = payload.size
        var ts = timestampMs
        val useExtended = ts >= 0xFFFFFF

        // First chunk header (fmt0)
        val basicHeader = basicHeader(fmt = 0, csid = csid)
        out.write(basicHeader)

        // Message header (11 bytes)
        val mh = ByteArray(11)
        // Timestamp (3)
        writeU24(mh, 0, if (useExtended) 0xFFFFFF else ts)
        // Message length (3)
        writeU24(mh, 3, messageLength)
        // Type id (1)
        mh[6] = (typeId and 0xFF).toByte()
        // Message stream id (4) little-endian
        writeU32LE(mh, 7, msgStreamId)
        out.write(mh)

        if (useExtended) {
            out.write(intToU32BE(ts))
        }

        // Chunk payload
        val firstSize = minOf(chunkSize, messageLength)
        out.write(payload, 0, firstSize)
        offset += firstSize

        // Continuation chunks (fmt3)
        while (offset < messageLength) {
            out.write(basicHeader(fmt = 3, csid = csid))
            if (useExtended) {
                out.write(intToU32BE(ts))
            }
            val size = minOf(chunkSize, messageLength - offset)
            out.write(payload, offset, size)
            offset += size
        }

        out.flush()
    }

    private fun basicHeader(fmt: Int, csid: Int): ByteArray {
        require(csid in 2..63) { "This minimal writer supports csid 2..63" }
        val b = ((fmt shl 6) or (csid and 0x3F)).toByte()
        return byteArrayOf(b)
    }

    private fun writeU24(dst: ByteArray, off: Int, v: Int) {
        dst[off] = ((v ushr 16) and 0xFF).toByte()
        dst[off + 1] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 2] = (v and 0xFF).toByte()
    }

    private fun writeU32LE(dst: ByteArray, off: Int, v: Int) {
        dst[off] = (v and 0xFF).toByte()
        dst[off + 1] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 2] = ((v ushr 16) and 0xFF).toByte()
        dst[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun intToU32BE(v: Int): ByteArray {
        val bb = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(v)
        return bb.array()
    }
}
