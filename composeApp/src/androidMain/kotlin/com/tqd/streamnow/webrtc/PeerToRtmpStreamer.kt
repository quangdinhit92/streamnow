package com.tqd.streamnow.webrtc


import android.content.Context
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.Session
import org.webrtc.AudioTrack
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.arthenica.ffmpegkit.FFmpegSession

class PeerToRtmpStreamer(
    private val context: Context,
    private val videoTrack: VideoTrack,
    private val audioTrack: AudioTrack,
    private val rtmpUrl: String
) {
    private val TAG = "PeerToRtmpStreamer"

    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null

    private var videoPipe: java.io.FileOutputStream? = null
    private var audioPipe: java.io.FileOutputStream? = null

    fun startStream(width: Int = 1280, height: Int = 720) {
        setupVideoEncoder(width, height)
        setupAudioEncoder()
        setupWebRTCTracks()
        startFFmpeg(context)
    }

    private fun setupVideoEncoder(width: Int, height: Int) {
        videoEncoder = MediaCodec.createEncoderByType("video/avc").apply {
            val format = MediaFormat.createVideoFormat("video/avc", width, height)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 2000_000)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        Log.d(TAG, "Video encoder started")
    }

    private fun setupAudioEncoder() {
        audioEncoder = MediaCodec.createEncoderByType("audio/mp4a-latm").apply {
            val format = MediaFormat.createAudioFormat("audio/mp4a-latm", 48000, 2)
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        Log.d(TAG, "Audio encoder started")
    }

    private fun setupWebRTCTracks() {
        videoTrack.addSink(object : VideoSink {
            override fun onFrame(frame: VideoFrame?) {
                frame?.let { encodeVideoFrame(it) }
            }
        })

        audioTrack.setEnabled(true)
        // AudioSink chưa có sẵn trong WebRTC Android, bạn cần dùng AudioRecord / AudioProcessing
        // để capture PCM, rồi gửi vào encodeAudioFrame()
    }

    private fun encodeVideoFrame(frame: VideoFrame) {
        val i420 = frame.buffer.toI420()
        val yuv = I420ToNV12(i420!!)
        i420.release()

        val ptsUs = frame.timestampNs / 1000

        val inputId = videoEncoder?.dequeueInputBuffer(0) ?: return
        if (inputId >= 0) {
            val buffer = videoEncoder!!.getInputBuffer(inputId)!!
            buffer.clear()
            buffer.put(yuv)
            videoEncoder!!.queueInputBuffer(inputId, 0, yuv.size, ptsUs, 0)
        }

        val bufferInfo = MediaCodec.BufferInfo()
        var outputId = videoEncoder!!.dequeueOutputBuffer(bufferInfo, 0)
        while (outputId >= 0) {
            val outputBuffer = videoEncoder!!.getOutputBuffer(outputId)!!
            val h264Data = ByteArray(bufferInfo.size)
            outputBuffer.get(h264Data)
            outputBuffer.clear()

            pushVideo(h264Data, bufferInfo.presentationTimeUs)

            videoEncoder!!.releaseOutputBuffer(outputId, false)
            outputId = videoEncoder!!.dequeueOutputBuffer(bufferInfo, 0)
        }
    }

    private fun encodeAudioFrame(pcm: ByteArray, ptsUs: Long) {
        val inputId = audioEncoder?.dequeueInputBuffer(0) ?: return
        if (inputId >= 0) {
            val buffer = audioEncoder!!.getInputBuffer(inputId)!!
            buffer.clear()
            buffer.put(pcm)
            audioEncoder!!.queueInputBuffer(inputId, 0, pcm.size, ptsUs, 0)
        }

        val bufferInfo = MediaCodec.BufferInfo()
        var outputId = audioEncoder!!.dequeueOutputBuffer(bufferInfo, 0)
        while (outputId >= 0) {
            val outputBuffer = audioEncoder!!.getOutputBuffer(outputId)!!
            val aacData = ByteArray(bufferInfo.size)
            outputBuffer.get(aacData)
            outputBuffer.clear()

            pushAudio(aacData, bufferInfo.presentationTimeUs)

            audioEncoder!!.releaseOutputBuffer(outputId, false)
            outputId = audioEncoder!!.dequeueOutputBuffer(bufferInfo, 0)
        }
    }

    private fun pushVideo(h264Data: ByteArray, ptsUs: Long) {
        videoPipe?.write(h264Data)
    }

    private fun pushAudio(aacData: ByteArray, ptsUs: Long) {
        audioPipe?.write(aacData)
    }

    private fun startFFmpeg(context: android.content.Context) {
        val videoPipePath = "/data/data/${context.packageName}/cache/video_pipe"
        val audioPipePath = "/data/data/${context.packageName}/cache/audio_pipe"
        try {
            Runtime.getRuntime().exec("mkfifo $videoPipePath")
            Runtime.getRuntime().exec("mkfifo $audioPipePath")
        } catch (e: Exception) {
            Log.e(TAG, "Cannot create pipe: ${e.message}")
        }
        videoPipe = java.io.FileOutputStream(videoPipePath)
        audioPipe = java.io.FileOutputStream(audioPipePath)
        val cmd = "-f rawvideo -pix_fmt nv12 -s 1280x720 -r 30 -i $videoPipePath " +
                "-f s16le -ar 48000 -ac 2 -i $audioPipePath " +
                "-c:v libx264 -preset ultrafast -tune zerolatency " +
                "-c:a aac -b:a 128k -f flv $rtmpUrl"
        FFmpegKit.executeAsync(cmd, object : FFmpegSessionCompleteCallback {
            override fun apply(session: FFmpegSession) {
                Log.d(TAG, "FFmpeg session completed. State: ${session.state}")
                Log.d(TAG, "FFmpeg return code: ${session.returnCode}")
                Log.d(TAG, "FFmpeg fail stack trace: ${session.failStackTrace}")
                Log.d(TAG, "FFmpeg output: ${session.output}")
                Log.d(TAG, "FFmpeg logs: ${session.allLogsAsString}")
            }
        })
        Log.d(TAG, "FFmpegKit started with pipe and callback")
    }

    private fun I420ToNV12(buffer: VideoFrame.I420Buffer): ByteArray {
        val ySize = buffer.width * buffer.height
        val uvSize = ySize / 2
        val nv12 = ByteArray(ySize + uvSize)
        buffer.dataY.get(nv12, 0, ySize)

        val u = ByteArray(buffer.width / 2 * buffer.height / 2)
        val v = ByteArray(buffer.width / 2 * buffer.height / 2)
        buffer.dataU.get(u)
        buffer.dataV.get(v)

        var uvIndex = ySize
        for (i in u.indices) {
            nv12[uvIndex++] = u[i]
            nv12[uvIndex++] = v[i]
        }
        return nv12
    }

    fun stopStream() {
        videoEncoder?.stop()
        videoEncoder?.release()
        audioEncoder?.stop()
        audioEncoder?.release()
    }
}
