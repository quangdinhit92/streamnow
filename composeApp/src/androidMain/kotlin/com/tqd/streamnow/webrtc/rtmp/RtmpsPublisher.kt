package com.tqd.streamnow.webrtc.rtmp

import android.os.SystemClock
import android.util.Log
import com.tqd.streamnow.webrtc.RtmpMuxer
import com.tqd.streamnow.webrtc.RtmpTransport
import com.tqd.streamnow.webrtc.RtmpUrl
import com.tqd.streamnow.webrtc.RtmpUrlParser
import com.tqd.streamnow.webrtc.amf.Amf0
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/**
 * Minimal RTMPS publisher for Facebook ingest.
 *
 * This is intentionally small: handshake + AMF0 connect/createStream/publish + sending audio/video.
 * It does not fully parse server messages; it just keeps reading to avoid socket backpressure.
 */
class RtmpsPublisher(private val url: String) {

    private val TAG = "RTMPS_PUBLISH"

    private val parsed: RtmpUrl = RtmpUrlParser.parse(url)

    @Volatile
    var isReadyToSend: Boolean = false
        private set

    // Throughput counters (helps you confirm tags are being sent)
    @Volatile
    private var sentAudioBytes: Long = 0

    @Volatile
    private var sentVideoBytes: Long = 0

    @Volatile
    private var sentAudioFrames: Long = 0

    @Volatile
    private var sentVideoFrames: Long = 0

    @Volatile
    private var lastStatsLogMs: Long = 0

    private var socket: SSLSocket? = null
    private var plainSocket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private var chunkWriter: RtmpChunkWriter? = null

    @Volatile
    private var streamId: Int = 1

    @Volatile
    private var running = false

    fun start(): RtmpTransport {
        Log.d(TAG, "Connecting to ${parsed.host}:${parsed.port} scheme=${parsed.scheme} app=${parsed.app}")

        when (parsed.scheme) {
            "rtmps" -> connectTls()
            "rtmp" -> connectTcp()
            else -> error("Unsupported scheme: ${parsed.scheme} (expected rtmp:// or rtmps://)")
        }

        doHandshake()

        val out = BufferedOutputStream(output ?: error("No output"))
        output = out
        chunkWriter = RtmpChunkWriter(out, chunkSize = 4096)

        // Send protocol control (set chunk size, ack window, peer bandwidth)
        sendSetChunkSize(4096)
        sendWindowAckSize(5_000_000)
        sendSetPeerBandwidth(5_000_000)

        // AMF0 connect -> createStream -> publish
        sendConnect()
        sendCreateStream()
        sendPublish()

        isReadyToSend = true
        Log.d(TAG, "READY: handshake+publish commands sent. Start sending A/V...")

        // Start a background reader to keep the socket drained
        running = true
        startReaderThread(input ?: error("No input"))

        return RtmpTransport { flvTagBytes ->
            val tag = RtmpMuxer.parseFlvTagBytes(flvTagBytes) ?: return@RtmpTransport

            // Map FLV tag -> RTMP media message.
            when (tag.tagType) {
                8 -> {
                    sendAudio(tag.payload, tag.timestampMs)
                    sentAudioFrames++
                    sentAudioBytes += tag.payload.size
                }

                9 -> {
                    sendVideo(tag.payload, tag.timestampMs)
                    sentVideoFrames++
                    sentVideoBytes += tag.payload.size
                }

                else -> Unit
            }

            maybeLogStats()
        }
    }

    fun stop() {
        isReadyToSend = false
        running = false
        runCatching { socket?.close() }
        runCatching { plainSocket?.close() }
        socket = null
        plainSocket = null
        input = null
        output = null
        chunkWriter = null
    }

    private fun maybeLogStats() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastStatsLogMs < 2000) return
        lastStatsLogMs = now

        Log.d(
            TAG,
            "TX stats: audioFrames=$sentAudioFrames audioKB=${sentAudioBytes / 1024} " +
                "videoFrames=$sentVideoFrames videoKB=${sentVideoBytes / 1024}"
        )
    }

    private fun connectTls() {
        require(parsed.scheme == "rtmps") { "TLS connect requires rtmps://" }

        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val s = factory.createSocket() as SSLSocket
        s.soTimeout = 10_000
        s.connect(InetSocketAddress(parsed.host, parsed.port), 10_000)

        // Enable modern TLS
        s.enabledProtocols = s.supportedProtocols.filter { it.startsWith("TLS") }.toTypedArray()

        val params = s.sslParameters
        params.endpointIdentificationAlgorithm = "HTTPS"
        s.sslParameters = params

        s.startHandshake()

        socket = s
        input = BufferedInputStream(s.getInputStream())
        output = BufferedOutputStream(s.getOutputStream())

        Log.d(TAG, "TLS OK (${s.session.protocol} ${s.session.cipherSuite})")
    }

    private fun connectTcp() {
        require(parsed.scheme == "rtmp") { "TCP connect requires rtmp://" }

        val s = Socket()
        s.soTimeout = 10_000
        s.connect(InetSocketAddress(parsed.host, parsed.port), 10_000)

        plainSocket = s
        input = BufferedInputStream(s.getInputStream())
        output = BufferedOutputStream(s.getOutputStream())

        Log.d(TAG, "TCP OK")
    }

    private fun doHandshake() {
        val `in` = input ?: error("No input")
        val out = output ?: error("No output")

        // C0 + C1
        val c0c1 = ByteArray(1 + 1536)
        val rand = SecureRandom()
        rand.nextBytes(c0c1)
        c0c1[0] = 0x03
        out.write(c0c1)
        out.flush()

        // S0S1S2
        val s0 = readFully(`in`, 1)
        if (s0[0] != 0x03.toByte()) {
            Log.w(TAG, "Unexpected S0 version=${s0[0]}")
        }
        val s1 = readFully(`in`, 1536)
        readFully(`in`, 1536) // s2

        // C2 = S1
        out.write(s1)
        out.flush()

        Log.d(TAG, "RTMP handshake done")
    }

    private fun sendSetChunkSize(size: Int) {
        val payload = byteArrayOf(
            ((size ushr 24) and 0xFF).toByte(),
            ((size ushr 16) and 0xFF).toByte(),
            ((size ushr 8) and 0xFF).toByte(),
            (size and 0xFF).toByte(),
        )
        chunkWriter!!.writeMessage(csid = 2, typeId = 1, msgStreamId = 0, timestampMs = 0, payload = payload)
        chunkWriter!!.setChunkSize(size)
    }

    private fun sendWindowAckSize(size: Int) {
        val payload = byteArrayOf(
            ((size ushr 24) and 0xFF).toByte(),
            ((size ushr 16) and 0xFF).toByte(),
            ((size ushr 8) and 0xFF).toByte(),
            (size and 0xFF).toByte(),
        )
        chunkWriter!!.writeMessage(csid = 2, typeId = 5, msgStreamId = 0, timestampMs = 0, payload = payload)
    }

    private fun sendSetPeerBandwidth(size: Int) {
        val payload = byteArrayOf(
            ((size ushr 24) and 0xFF).toByte(),
            ((size ushr 16) and 0xFF).toByte(),
            ((size ushr 8) and 0xFF).toByte(),
            (size and 0xFF).toByte(),
            0x02 // dynamic
        )
        chunkWriter!!.writeMessage(csid = 2, typeId = 6, msgStreamId = 0, timestampMs = 0, payload = payload)
    }

    private fun sendConnect() {
        val tid = 1.0
        val props = Amf0.obj(
            mapOf(
                "app" to Amf0.string(parsed.app),
                "type" to Amf0.string("nonprivate"),
                "tcUrl" to Amf0.string(parsed.tcUrl),
                "fpad" to Amf0.bool(false),
                "capabilities" to Amf0.number(15.0),
                "audioCodecs" to Amf0.number(4071.0),
                "videoCodecs" to Amf0.number(252.0),
                "videoFunction" to Amf0.number(1.0),
                "flashVer" to Amf0.string("FMLE/3.0 (compatible; StreamNow)")
            )
        )

        val payload = buildByteArray {
            append(Amf0.string("connect"))
            append(Amf0.number(tid))
            append(props)
        }

        chunkWriter!!.writeMessage(csid = 3, typeId = 20, msgStreamId = 0, timestampMs = 0, payload = payload)
        Log.d(TAG, "Sent connect")
    }

    private fun sendCreateStream() {
        val tid = 2.0
        val payload = buildByteArray {
            append(Amf0.string("createStream"))
            append(Amf0.number(tid))
            append(Amf0.nullValue())
        }
        chunkWriter!!.writeMessage(csid = 3, typeId = 20, msgStreamId = 0, timestampMs = 0, payload = payload)
        Log.d(TAG, "Sent createStream")
        // streamId should come from server _result; use default 1 if not parsed.
        streamId = 1
    }

    private fun sendPublish() {
        val tid = 3.0
        val payload = buildByteArray {
            append(Amf0.string("publish"))
            append(Amf0.number(tid))
            append(Amf0.nullValue())
            append(Amf0.string(parsed.streamKey))
            append(Amf0.string("live"))
        }
        chunkWriter!!.writeMessage(csid = 3, typeId = 20, msgStreamId = streamId, timestampMs = 0, payload = payload)
        Log.d(TAG, "Sent publish streamKey=${parsed.streamKey}")
    }

    private fun sendAudio(payload: ByteArray, tsMs: Int) {
        if (!isReadyToSend) return
        chunkWriter?.writeMessage(csid = 4, typeId = 8, msgStreamId = streamId, timestampMs = tsMs, payload = payload)
    }

    private fun sendVideo(payload: ByteArray, tsMs: Int) {
        if (!isReadyToSend) return
        chunkWriter?.writeMessage(csid = 6, typeId = 9, msgStreamId = streamId, timestampMs = tsMs, payload = payload)
    }

    private fun startReaderThread(inputStream: InputStream) {
        thread(name = "rtmps-reader", isDaemon = true) {
            val buf = ByteArray(4096)
            while (running) {
                try {
                    val n = inputStream.read(buf)
                    if (n <= 0) break
                    // We intentionally ignore parsing here; for robustness, parse _result/onStatus.
                } catch (_: Throwable) {
                    break
                }
            }
            Log.w(TAG, "Reader thread ended")
        }
    }

    private fun readFully(`in`: InputStream, len: Int): ByteArray {
        val out = ByteArray(len)
        var off = 0
        while (off < len) {
            val r = `in`.read(out, off, len - off)
            if (r < 0) error("EOF")
            off += r
        }
        return out
    }

    private inline fun buildByteArray(builder: ByteArrayBuilder.() -> Unit): ByteArray {
        val b = ByteArrayBuilder()
        b.builder()
        return b.toByteArray()
    }

    private class ByteArrayBuilder {
        private val baos = java.io.ByteArrayOutputStream()
        fun append(bytes: ByteArray) {
            baos.write(bytes)
        }
        fun toByteArray(): ByteArray = baos.toByteArray()
    }
}
