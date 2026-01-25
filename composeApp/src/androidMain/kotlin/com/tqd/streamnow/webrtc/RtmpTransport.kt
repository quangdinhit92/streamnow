package com.tqd.streamnow.webrtc

/**
 * Transport layer for [RtmpMuxer].
 *
 * RtmpMuxer builds FLV tags (audio/video) and hands the final bytes to this transport.
 * The transport is responsible for pushing bytes to your RTMP publisher implementation
 * (socket/JNI/library).
 */
fun interface RtmpTransport {
    /**
     * @param flvTagBytes Full FLV tag: 11-byte header + payload + 4-byte PreviousTagSize.
     */
    fun send(flvTagBytes: ByteArray)
}
