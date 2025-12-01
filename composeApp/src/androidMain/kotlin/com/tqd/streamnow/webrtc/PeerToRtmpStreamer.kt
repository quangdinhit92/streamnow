package com.tqd.streamnow.webrtc

import android.Manifest
import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.RequiresPermission
import com.arthenica.ffmpegkit.FFmpegKit
import org.webrtc.AudioTrack
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.LogCallback

import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.Statistics
import com.arthenica.ffmpegkit.StatisticsCallback
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Suppress("unused", "UNUSED_PARAMETER")
 class PeerToRtmpStreamer(
     private val context: Context,
     private val videoTrack: VideoTrack?,
     private val audioTrack: AudioTrack?, // keep nullable; not used for PCM source here
     private val rtmpUrl: String,
     private val onExposeWebRtcPcm: (((ByteArray, Int) -> Unit) -> Unit) = {},
     private val useExternalVideoSource: Boolean = false,
     ) {
    init {
        onExposeWebRtcPcm(::onWebRtcPcm)
    }

    private val TAG = "WEBRTCLOG"

    // Pipes: app writes to *_Write; FFmpeg reads from /proc/self/fd/<fd>
    private var videoWrite: BufferedOutputStream? = null
    private var audioWrite: BufferedOutputStream? = null
    private var videoReadFd: Int = -1
    private var audioReadFd: Int = -1

    // Keep ParcelFileDescriptor references so they can be closed if needed
    private var videoReadPfd: ParcelFileDescriptor? = null
    private var videoWritePfd: ParcelFileDescriptor? = null
    private var audioReadPfd: ParcelFileDescriptor? = null
    private var audioWritePfd: ParcelFileDescriptor? = null

    @Volatile
    private var streaming = false

    // Audio config expected from WebRTC (PCM) — WebRTC uses 48kHz
    private val SAMPLE_RATE = 48000
    private val CHANNELS = 2

    // Counters for logging
    private val videoFrameCounter = AtomicLong(0)
    private val videoBytesWritten = AtomicLong(0)
    private val audioWriteCount = AtomicInteger(0)
    private val audioBytesWritten = AtomicLong(0)

    /**
     * Parse rtmpUrl to host:port. Supports rtmp://host[:port]/... and rtmps://...
     * Returns Pair(host, port). Defaults port to 1935 if not present.
     */
    // Replace existing parseRtmpHostPort()
    private fun parseRtmpHostPort(): Pair<String, Int> {
        var url = rtmpUrl.trim()
        val isSecure = url.startsWith("rtmps://", ignoreCase = true)
        url = url.removePrefix("rtmp://").removePrefix("rtmps://")
        val slashIndex = url.indexOf('/')
        val hostPort = if (slashIndex >= 0) url.substring(0, slashIndex) else url
        val colonIndex = hostPort.lastIndexOf(':')
        val defaultPort = if (isSecure) 443 else 1935
        return if (colonIndex > 0 && colonIndex < hostPort.length - 1) {
            val host = hostPort.substring(0, colonIndex)
            val port = hostPort.substring(colonIndex + 1).toIntOrNull() ?: defaultPort
            Pair(host, port)
        } else {
            Pair(hostPort, defaultPort)
        }
    }


    /**
     * Asynchronously checks if the RTMP server is reachable (TCP connect).
     * callback invoked on background thread: (ok: Boolean, info: String?)
     */

    fun checkRtmpConnectionAsync(timeoutMs: Int = 3000, callback: (Boolean, String?) -> Unit) {
        thread {
            val (host, port) = parseRtmpHostPort()
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                callback(true, "connected $host:$port")
                Log.d(TAG, "RTMP connection test succeeded to $host:$port")
            } catch (e: Exception) {
                callback(false, e.message ?: "connection failed")
                Log.d(TAG, "RTMP connection test failed to $host:$port : ${e.message}")
            } finally {
                try {
                    socket.close()
                } catch (_: Exception) {
                }
                Log.d(TAG, " RTMP connection test finished for $host:$port")
            }
        }
    }

    // Start streaming: create pipes, start ffmpeg, register sinks

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun startStream(width: Int = 1280, height: Int = 720) {


        checkRtmpConnectionAsync(timeoutMs = 5000) { ok, info ->
            if (ok) {
                Log.d(TAG, "RTMP server reachable: $info")
            } else {
                Log.e(TAG, "RTMP server not reachable: $info")
            }
        }

        if (streaming) {
            Log.w(TAG, "Already streaming")
            return
        }
        streaming = true

        // Enable FFmpegKit realtime logging & statistics so we see ffmpeg output in logcat
        try {
            FFmpegKitConfig.enableLogCallback { log ->
                Log.d("WEBRTCLOG_FFMPEG", "FFMPEG: ${log.message}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "FFmpegKitConfig.enableLogCallback not available: ${e.message}")
        }
        try {
            FFmpegKitConfig.enableStatisticsCallback { stats ->
                Log.d("WEBRTCLOG_FFMPEG", "FFMPEG STATS: $stats")
            }
        } catch (e: Exception) {
            Log.w(TAG, "FFmpegKitConfig.enableStatisticsCallback not available: ${e.message}")
        }

        createPipes()

        startFFmpeg(rtmpUrl, width, height)

        // Video sink: convert I420 -> contiguous YUV420p buffer and write
        if (!useExternalVideoSource) {
            videoTrack?.addSink(videoSink)
            Log.d(TAG, "Video sink added, streaming started")
        } else {
            Log.d(TAG, "Using external video source -> video sink not attached to WebRTC track")
        }

        // NOTE: audio will come from WebRTC via onWebRtcPcm(...) which should be invoked by your ADM callback
    }

    // Stop streaming: stop threads, remove sink, close fds, cancel ffmpeg
    fun stopStream() {
        if (!streaming) return
        streaming = false

        try {
            videoTrack?.removeSink(videoSink)
        } catch (e: Exception) {
            Log.w(TAG, "removeSink error: ${e.message}")
        }

        // Flush & close writers
        try {
            videoWrite?.flush()
        } catch (_: Exception) {
        }
        try {
            audioWrite?.flush()
        } catch (_: Exception) {
        }

        try {
            videoWrite?.close()
        } catch (_: Exception) {
        }
        try {
            audioWrite?.close()
        } catch (_: Exception) {
        }

        // Close and release ParcelFileDescriptor if still held
        try {
            videoWritePfd?.close()
        } catch (_: Exception) {
        }
        try {
            audioWritePfd?.close()
        } catch (_: Exception) {
        }

        // Close detached fds
        try {
            if (videoReadFd >= 0) {
                try {
                    ParcelFileDescriptor.fromFd(videoReadFd).close()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to close videoReadFd via ParcelFileDescriptor: ${e.message}")
                }
                videoReadFd = -1
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to close videoReadFd: ${e.message}")
        }
        try {
            if (audioReadFd >= 0) {
                try {
                    ParcelFileDescriptor.fromFd(audioReadFd).close()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to close audioReadFd via ParcelFileDescriptor: ${e.message}")
                }
                audioReadFd = -1
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to close audioReadFd: ${e.message}")
        }

        // Cancel all FFmpeg sessions (this will stop the ffmpeg process)
        try {
            FFmpegKit.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "FFmpegKit.cancel() failed: ${e.message}")
        }

        Log.d(TAG, "Streaming stopped and resources closed")
    }

    // Create two pipes using ParcelFileDescriptor.createPipe()
    private fun createPipes() {
        Log.d(TAG, "Creating pipes for video and audio")
        // Video pipe
        val videoPipe = ParcelFileDescriptor.createPipe()
        videoReadPfd = videoPipe[0] // read end (for FFmpeg)
        videoWritePfd = videoPipe[1] // write end (for app)

        // Audio pipe
        val audioPipe = ParcelFileDescriptor.createPipe()
        audioReadPfd = audioPipe[0]
        audioWritePfd = audioPipe[1]

        // Detach fd ints for /proc/self/fd/<fd>
        videoReadFd = try {
            videoReadPfd?.detachFd() ?: -1
        } catch (e: Exception) {
            Log.e(TAG, "detachFd videoRead failed: ${e.message}")
            -1
        }
        // we've detached the underlying fd; drop the PFD reference to avoid accidental close
        videoReadPfd = null
        audioReadFd = try {
            audioReadPfd?.detachFd() ?: -1
        } catch (e: Exception) {
            Log.e(TAG, "detachFd audioRead failed: ${e.message}")
            -1
        }
        audioReadPfd = null

        // Create BufferedOutputStream for writing raw bytes into pipes
        videoWrite = videoWritePfd?.let {
            try {
                BufferedOutputStream(FileOutputStream(it.fileDescriptor))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create videoWrite stream: ${e.message}")
                null
            }
        }
        audioWrite = audioWritePfd?.let {
            try {
                BufferedOutputStream(FileOutputStream(it.fileDescriptor))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create audioWrite stream: ${e.message}")
                null
            }
        }

        if (videoWrite == null) Log.w(
            TAG,
            "videoWrite is null (videoWritePfd missing or failed to open)"
        )
        if (audioWrite == null) Log.w(
            TAG,
            "audioWrite is null (audioWritePfd missing or failed to open)"
        )

        Log.d(TAG, "Pipes created. videoReadFd=$videoReadFd audioReadFd=$audioReadFd")
    }

    // Video sink implementation: converts VideoFrame.I420Buffer -> contiguous yuv420p and writes to videoWrite
    private val videoSink = VideoSink { frame: VideoFrame? ->
        if (!streaming || frame == null) {
            // Do not call frame.release() here — sinks must not release the frame passed by the source.
            return@VideoSink
        }

        try {
            val i420 = frame.buffer.toI420() ?: return@VideoSink
            try {
                val width = i420.width
                val height = i420.height

                val ySize = width * height
                val uSize = (width / 2) * (height / 2)
                val vSize = uSize
                val yuv = ByteArray(ySize + uSize + vSize)

                // Copy Y with stride
                val yBuf = i420.dataY
                val strideY = i420.strideY
                var dstPos = 0
                val row = ByteArray(width)
                for (r in 0 until height) {
                    yBuf.position(r * strideY)
                    yBuf.get(row, 0, width)
                    System.arraycopy(row, 0, yuv, dstPos, width)
                    dstPos += width
                }

                // Copy U with stride
                val uBuf = i420.dataU
                val strideU = i420.strideU
                val uRow = ByteArray(width / 2)
                var uDst = ySize
                for (r in 0 until height / 2) {
                    uBuf.position(r * strideU)
                    uBuf.get(uRow, 0, width / 2)
                    System.arraycopy(uRow, 0, yuv, uDst, width / 2)
                    uDst += width / 2
                }

                // Copy V with stride
                val vBuf = i420.dataV
                val strideV = i420.strideV
                val vRow = ByteArray(width / 2)
                var vDst = ySize + uSize
                for (r in 0 until height / 2) {
                    vBuf.position(r * strideV)
                    vBuf.get(vRow, 0, width / 2)
                    System.arraycopy(vRow, 0, yuv, vDst, width / 2)
                    vDst += width / 2
                }

                // Write contiguous I420 (yuv420p) to pipe
                try {
                    videoWrite?.write(yuv)
                    val cnt = videoFrameCounter.incrementAndGet()
                    videoBytesWritten.addAndGet(yuv.size.toLong())
                    if (cnt % 30L == 0L) {
                        Log.d(
                            TAG,
                            "Wrote video frames=$cnt totalBytes=${videoBytesWritten.get()} lastFrameSize=${yuv.size}"
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "videoWrite error: ${e.message}")
                }
            } finally {
                try {
                    i420.release()
                } catch (_: Exception) {
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "videoSink processing error: ${e.message}")
        }
    }

    /**
     * This function should be called whenever you get decoded PCM from WebRTC.
     *
     * You must wire this to JavaAudioDeviceModule.AudioSamplesReadyCallback (in the place you build
     * PeerConnectionFactory) so WebRTC will call the callback with decoded PCM (16-bit little-endian).
     *
     * Example wiring (elsewhere in your code):
     *  val adm = JavaAudioDeviceModule.builder(context)
     *      .setAudioSamplesReadyCallback { samples -> streamer.onWebRtcPcm(samples.data, samples.samplesPerChannel * samples.channels) }
     *      .createAudioDeviceModule()
     *
     * Note: samples.data is PCM16LE signed bytes. size must be number of bytes.
     */
    fun onWebRtcPcm(pcm: ByteArray, size: Int) {
        if (!streaming) return
        try {
            audioWrite?.write(pcm, 0, size)
            val writes = audioWriteCount.incrementAndGet()
            audioBytesWritten.addAndGet(size.toLong())
            if (writes % 50 == 0) {
                Log.d(
                    TAG,
                    "audio writes=$writes totalBytes=${audioBytesWritten.get()} lastSize=$size"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "onWebRtcPcm write error: ${e.message}")
        }
    }

    // (removed AudioRecord-based startAudioCapture — audio must come from WebRTC)
    // If you still want to fallback to mic when ADM not available, you can add a fallback recorder.

    // Start FFmpeg reading from /proc/self/fd/<fd> for both video and audio pipes
    // Replace existing startFFmpeg(...) with this improved version
    private fun startFFmpeg(rtmpUrl: String, width: Int, height: Int) {
        if (videoReadFd < 0) {
            Log.e(TAG, "Invalid videoReadFd, cannot start ffmpeg")
            return
        }

        // Paths for ffmpeg to read
        val videoFdPath = "/proc/self/fd/$videoReadFd"
        val audioFdPath = if (audioReadFd >= 0) "/proc/self/fd/$audioReadFd" else null

        // Determine whether we should use an audio pipe or fallback to silent audio
        val useAudioPipe = audioFdPath != null

        // Prefer hardware encoder on Android, fallback to libx264 if needed
        val videoEncoder = "h264_mediacodec" // fast & hardware
        // If you know your FFmpeg build has libx264, you can switch to it.

        // Build command pieces (use list then join)
        val cmdList = mutableListOf<String>()

        // Input video
        cmdList += listOf("-thread_queue_size", "512")
        cmdList += listOf("-f", "rawvideo", "-pix_fmt", "yuv420p", "-video_size", "${width}x$height", "-framerate", "30", "-i", videoFdPath)

        // Input audio: either pipe PCM s16le from WebRTC or use anullsrc (silent) as fallback
        if (useAudioPipe) {
            cmdList += listOf("-thread_queue_size", "512")
            cmdList += listOf("-f", "s16le", "-ar", SAMPLE_RATE.toString(), "-ac", CHANNELS.toString(), "-i", audioFdPath!!)
        } else {
            // supply a silent audio source so target RTMP servers accept the stream
            cmdList += listOf("-thread_queue_size", "512")
            cmdList += listOf("-f", "lavfi", "-i", "anullsrc=channel_layout=stereo:sample_rate=${SAMPLE_RATE}")
        }

        // Low-latency & timing
        cmdList += listOf("-use_wallclock_as_timestamps", "1")
        cmdList += listOf("-vsync", "cfr")
        cmdList += listOf("-fflags", "nobuffer")
        cmdList += listOf("-flags", "low_delay")
        cmdList += listOf("-avioflags", "direct")
        cmdList += listOf("-flush_packets", "1")

        // Video encoding options
        // Keyframe interval: 2s for 30fps => g=60
        cmdList += listOf("-c:v", videoEncoder)
        // If using h264_mediacodec you cannot pass all libx264-only options.
        // Add generic profile/level that FFmpeg will try to honor (some options are no-ops for mediacodec)
        cmdList += listOf("-profile:v", "baseline", "-level", "3.1")
        cmdList += listOf("-g", "60", "-keyint_min", "60")
        cmdList += listOf("-preset", "ultrafast") // h264_mediacodec ignores but safe
        cmdList += listOf("-tune", "zerolatency")
        cmdList += listOf("-b:v", "2000k", "-maxrate", "2500k", "-bufsize", "4000k")

        // Audio encoding
        // We request AAC; if ffmpeg build lacks encoder this may fail at runtime — but using anullsrc will still require encoder
        cmdList += listOf("-c:a", "aac", "-b:a", "128k", "-ar", SAMPLE_RATE.toString(), "-ac", CHANNELS.toString())

        // Output format and url (must be rtmps for Facebook)
        cmdList += listOf("-f", "flv", rtmpUrl)

        val cmd = cmdList.joinToString(" ")
        Log.d(TAG, "FFmpeg command: $cmd")
        Log.d(TAG, "Starting FFmpeg with videoFd=$videoReadFd audioFd=${audioReadFd}")

        // Execute
        FFmpegKit.executeAsync(cmd,
            object : FFmpegSessionCompleteCallback {
                override fun apply(session: FFmpegSession?) {
                    val rc = session?.returnCode
                    Log.d(TAG, "FFmpeg session completed. state=${session?.state} rc=$rc")
                    if (ReturnCode.isSuccess(rc)) {
                        Log.i("RTMPLOG", "RTMP stream: success")
                    } else if (ReturnCode.isCancel(rc)) {
                        Log.w("RTMPLOG", "FFmpeg cancelled")
                    } else {
                        Log.e("RTMPLOG", "RTMP stream: failed. rc=$rc, stack=${session?.failStackTrace}")
                    }
                }
            },
            object : LogCallback {
                override fun apply(log: com.arthenica.ffmpegkit.Log?) {
                    // Print the message field (clean)
                    if (log != null) {
                        Log.d("RTMPLOG", "FFmpeg: ${log.level} ${log.message}")
                    }
                }
            },
            object : StatisticsCallback {
                override fun apply(statistics: Statistics?) {
                    if (statistics != null) {
                        Log.d("RTMPLOG", "FFmpeg stats: ${statistics}")
                    }
                }
            }
        )
    }

    fun pushRawI420(i420: ByteArray) {
        if (!streaming) {
            Log.w(TAG, "pushRawI420 called while not streaming")
            return
        }
        try {
            synchronized(this) {
                videoWrite?.write(i420)
                val cnt = videoFrameCounter.incrementAndGet()
                videoBytesWritten.addAndGet(i420.size.toLong())
                if (cnt % 30L == 0L) {
                    Log.d(TAG, "pushRawI420 wrote frames=$cnt totalBytes=${videoBytesWritten.get()} lastFrame=${i420.size}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "pushRawI420 write error: ${e.message}")
        }
    }

}
