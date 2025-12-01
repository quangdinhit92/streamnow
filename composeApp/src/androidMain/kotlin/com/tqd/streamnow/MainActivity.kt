package com.tqd.streamnow

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresPermission
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.arthenica.ffmpegkit.FFmpegKit
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer


class MainActivity : ComponentActivity() {
    private val TAG = "WEBRTCLOG"
    private val REQ_PERMS = 1010
    private val previewSize = Size(1280, 720)
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var cameraHandler: Handler? = null
    private var cameraThread: HandlerThread? = null

    // video pipe
    private var ffmpegVideoReadPfd: ParcelFileDescriptor? = null
    private var ffmpegVideoWritePfd: ParcelFileDescriptor? = null
    private var ffmpegVideoOutputStream: FileOutputStream? = null

    // audio pipe
    private var ffmpegAudioReadPfd: ParcelFileDescriptor? = null
    private var ffmpegAudioWritePfd: ParcelFileDescriptor? = null
    private var ffmpegAudioOutputStream: FileOutputStream? = null

    private var ffmpegRunning = false

    // AudioRecord objects
    private var audioRecord: AudioRecord? = null
    private var audioThread: Thread? = null
    private var audioRecording = false

    // keep PeerConnectionFactory as a property so it's not reported unused as a local
    private lateinit var peerConnectionFactory: PeerConnectionFactory

    override fun onCreate(savedInstanceState: Bundle?) {
        // WebRTC EGL/PeerConnectionFactory init (kept from your original file)
        val rootEglBase: EglBase = EglBase.create()
        AudioUtils.setAudioToSpeaker(this, true)

        val options = PeerConnectionFactory.InitializationOptions.builder(applicationContext)
            .setEnableInternalTracer(true).setFieldTrials("WebRTC-H264HighProfile/Enabled/")
            .createInitializationOptions()
        PeerConnectionFactory.initialize(options)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(rootEglBase.eglBaseContext))
            .setVideoEncoderFactory(
                DefaultVideoEncoderFactory(
                    rootEglBase.eglBaseContext, true, true
                )
            ).setOptions(PeerConnectionFactory.Options().apply {
                disableEncryption = false
                disableNetworkMonitor = false
            }).createPeerConnectionFactory()

        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Text("RTMP camera streamer ready")
                }
            }
        }

        // Start a background thread for camera
        cameraThread = HandlerThread("CameraBackground").also { it.start() }
        cameraHandler = Handler(cameraThread!!.looper)

        // Request permissions and start if granted
        if (hasPermissions()) {
            startCameraAndStream()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
                REQ_PERMS
            )
        }
    }

    @Suppress("DEPRECATION")
    @Deprecated("Use the Activity Result API instead")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS) {
            val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (granted) startCameraAndStream() else Log.d(TAG, "Permissions denied - cannot start streaming")
        }
    }

    private fun hasPermissions(): Boolean {
        val cam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val audio = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        return cam && audio
    }

    private fun startCameraAndStream() {
        try {
            prepareImageReader()
            openBackCamera()
            // start FFmpeg only after pipes created (prepareImageReader will create pipes)
        } catch (e: Exception) {
            Log.e(TAG, "startCameraAndStream failed", e)
        }
    }

    private fun prepareImageReader() {
        // Create ImageReader for YUV_420_888 frames
        imageReader = ImageReader.newInstance(previewSize.width, previewSize.height, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val i420 = imageToI420(image)
                    // write to FFmpeg pipe if running
                    if (!ffmpegRunning) {
                        // ensure RECORD_AUDIO permission is present before starting pipes that include audio
                        val audioPerm = ActivityCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (!audioPerm) {
                            Log.e(TAG, "RECORD_AUDIO permission missing - cannot start FFmpeg audio pipe")
                        } else {
                            // create pipes and start ffmpeg lazily on first frame
                            createPipesAndStartFfmpeg()
                        }
                    }
                    writeVideoFrameToPipe(i420)
                } catch (t: Throwable) {
                    Log.e(TAG, "Error processing image", t)
                } finally {
                    image.close()
                }
            }, cameraHandler)
        }
    }

    private fun openBackCamera() {
        val manager = getSystemService(CameraManager::class.java)
        try {
            var backCameraId: String? = null
            for (id in manager.cameraIdList) {
                val characteristics = manager.getCameraCharacteristics(id)
                val lens = characteristics.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                if (lens != null && lens == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK) {
                    backCameraId = id
                    break
                }
            }
            if (backCameraId == null) {
                Log.e(TAG, "No back camera found")
                return
            }
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                Log.e(TAG, "Camera permission missing")
                return
            }
            manager.openCamera(backCameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    cameraDevice = device
                    startCaptureSession()
                }

                override fun onDisconnected(device: CameraDevice) {
                    Log.d(TAG, "Camera disconnected")
                    device.close()
                }

                override fun onError(device: CameraDevice, error: Int) {
                    Log.e(TAG, "Camera error: $error")
                    device.close()
                }
            }, cameraHandler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "openBackCamera failed", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun startCaptureSession() {
        val device = cameraDevice ?: return
        val reader = imageReader ?: return
        try {
            device.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(reader.surface)
                            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        }
                        session.setRepeatingRequest(request.build(), null, cameraHandler)
                        Log.d(TAG, "Camera capture session started")
                    } catch (e: CameraAccessException) {
                        Log.e(TAG, "startCaptureSession failed", e)
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    Log.e(TAG, "Camera configure failed")
                }
            }, cameraHandler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "startCaptureSession error", e)
        }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun createPipesAndStartFfmpeg() {
        if (ffmpegRunning) return
        try {
            // create video pipe
            val videoPipe = ParcelFileDescriptor.createPipe()
            ffmpegVideoReadPfd = videoPipe[0]
            ffmpegVideoWritePfd = videoPipe[1]
            ffmpegVideoOutputStream = FileOutputStream(ffmpegVideoWritePfd!!.fileDescriptor)

            // create audio pipe
            val audioPipe = ParcelFileDescriptor.createPipe()
            ffmpegAudioReadPfd = audioPipe[0]
            ffmpegAudioWritePfd = audioPipe[1]
            ffmpegAudioOutputStream = FileOutputStream(ffmpegAudioWritePfd!!.fileDescriptor)

            // start audio capture thread to write PCM to ffmpegAudioOutputStream
           // startAudioCapture()

            // Build ffmpeg command to read rawvideo yuv420p and s16le pcm audio from fds
            val videoFd = ffmpegVideoReadPfd?.fd
            val audioFd = ffmpegAudioReadPfd?.fd
            val rtmpUrl = "rtmps://live-api-s.facebook.com:443/rtmp/FB-24131485283194851-0-Ab19wyvaFQzgzXEQkLjUcrFo"
            val cmd = "-f rawvideo -pix_fmt yuv420p -video_size ${previewSize.width}x${previewSize.height} -framerate 30 -i /proc/self/fd/$videoFd " +
                    "-f s16le -ar 48000 -ac 2 -i /proc/self/fd/$audioFd " +
                    "-c:v libx264 -preset veryfast -tune zerolatency -b:v 2000k -c:a aac -b:a 128k -f flv $rtmpUrl"

            Log.d(TAG, "Starting FFmpeg with command: $cmd")
            FFmpegKit.executeAsync(cmd) { session ->
                Log.d(TAG, "FFmpeg session completed with state ${session.state} and return code ${session.returnCode}")
                // when ffmpeg finishes, release the write ends
                try {
                    ffmpegVideoOutputStream?.close()
                } catch (t: Throwable) {
                    Log.e(TAG, "Error closing ffmpegVideoOutputStream after session end", t)
                }
                try {
                    ffmpegAudioOutputStream?.close()
                } catch (t: Throwable) {
                    Log.e(TAG, "Error closing ffmpegAudioOutputStream after session end", t)
                }
                try {
                    ffmpegVideoWritePfd?.close()
                } catch (t: Throwable) {
                    Log.e(TAG, "Error closing ffmpegVideoWritePfd after session end", t)
                }
                try {
                    ffmpegAudioWritePfd?.close()
                } catch (t: Throwable) {
                    Log.e(TAG, "Error closing ffmpegAudioWritePfd after session end", t)
                }
                ffmpegRunning = false
            }
            ffmpegRunning = true
            Log.d(TAG, "FFmpeg started, video fd=${ffmpegVideoReadPfd?.fd} audio fd=${ffmpegAudioReadPfd?.fd}")
        } catch (e: IOException) {
            Log.e(TAG, "createPipesAndStartFfmpeg failed", e)
        }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun startAudioCapture() {
        // PCM 16-bit stereo 48k
        val sampleRate = 48000
        val channelConfig = AudioFormat.CHANNEL_IN_STEREO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        val bufferSize = if (minBuffer == AudioRecord.ERROR || minBuffer == AudioRecord.ERROR_BAD_VALUE) sampleRate * 2 else minBuffer

        try {
            // Defensive permission check to satisfy static analysis and avoid SecurityException
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Log.e(TAG, "RECORD_AUDIO permission missing, cannot start audio capture")
                return
            }
            audioRecord = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, channelConfig, audioFormat, bufferSize)
            if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord initialization failed")
                audioRecord?.release()
                audioRecord = null
                return
            }
            audioRecording = true
            audioRecord?.startRecording()
            audioThread = Thread {
                val readBuffer = ByteArray(2048)
                Log.d(TAG, "Audio capture started")
                while (audioRecording && audioRecord != null) {
                    val read = audioRecord!!.read(readBuffer, 0, readBuffer.size)
                    if (read > 0) {
                        try {
                            ffmpegAudioOutputStream?.write(readBuffer, 0, read)
                        } catch (t: Throwable) {
                            Log.e(TAG, "Error writing audio to pipe", t)
                            break
                        }
                    }
                }
                Log.d(TAG, "Audio capture thread ending")
            }
            audioThread?.start()
        } catch (t: Throwable) {
            Log.e(TAG, "startAudioCapture failed", t)
            try {
                audioRecord?.release()
            } catch (e: Throwable) {
                Log.e(TAG, "audioRecord.release() failed", e)
            }
            audioRecord = null
        }
    }

    private fun writeVideoFrameToPipe(frame: ByteArray) {
        val out = ffmpegVideoOutputStream ?: return
        try {
            out.write(frame)
            out.flush()
        } catch (e: Throwable) {
            Log.e(TAG, "writeVideoFrameToPipe failed", e)
        }
    }

    private fun imageToI420(image: Image): ByteArray {
        // Convert YUV_420_888 to I420 (yuv420p)
        val width = image.width
        val height = image.height
        val ySize = width * height
        val uvSize = ySize / 4
        val out = ByteArray(ySize + uvSize * 2)

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        // copy Y
        copyPlaneToBuffer(yPlane.buffer, out, 0, width, height, yPlane.pixelStride, yPlane.rowStride)
        // U and V need to be deinterleaved into planar I420 (U then V)
        // Many camera devices provide U then V or interleaved - handle common layouts
        val chromaWidth = width / 2
        val chromaHeight = height / 2
        val uDstOffset = ySize
        val vDstOffset = ySize + uvSize

        // read U plane
        copyPlaneToBuffer(uPlane.buffer, out, uDstOffset, chromaWidth, chromaHeight, uPlane.pixelStride, uPlane.rowStride)
        // read V plane
        copyPlaneToBuffer(vPlane.buffer, out, vDstOffset, chromaWidth, chromaHeight, vPlane.pixelStride, vPlane.rowStride)

        return out
    }

    private fun copyPlaneToBuffer(src: ByteBuffer, dst: ByteArray, dstOffset: Int, width: Int, height: Int, pixelStride: Int, rowStride: Int) {
        // We must respect pixel stride and row stride
        val row = ByteArray(rowStride)
        var dstPos = dstOffset
        src.rewind()
        if (pixelStride == 1 && rowStride == width) {
            // fast path - contiguous
            src.get(dst, dstPos, width * height)
            return
        }
        for (r in 0 until height) {
            val rowStart = r * rowStride
            src.position(rowStart)
            val toRead = Math.min(rowStride, src.remaining())
            src.get(row, 0, toRead)
            var srcIndex = 0
            // copy according to pixel stride
            for (c in 0 until width) {
                dst[dstPos + c] = row[srcIndex]
                srcIndex += pixelStride
                if (srcIndex >= toRead) break
            }
            dstPos += width
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            // stop audio capture
            audioRecording = false
            try {
                audioRecord?.stop()
            } catch (t: Throwable) {
                Log.w(TAG, "audioRecord.stop() failed", t)
            }
            try {
                audioRecord?.release()
            } catch (t: Throwable) {
                Log.w(TAG, "audioRecord.release() failed", t)
            }
            audioRecord = null
            audioThread?.join(500)

            captureSession?.close()
            cameraDevice?.close()
            imageReader?.close()
            cameraThread?.quitSafely()

            ffmpegVideoOutputStream?.close()
            ffmpegAudioOutputStream?.close()
            ffmpegVideoReadPfd?.close()
            ffmpegVideoWritePfd?.close()
            ffmpegAudioReadPfd?.close()
            ffmpegAudioWritePfd?.close()
        } catch (t: Throwable) {
            Log.e(TAG, "cleanup error", t)
        }
    }
}

@Composable
fun GreetingView(text: String) {
    Text(text = text)
}

@Preview
@Composable
fun DefaultPreview() {
    MyApplicationTheme {
        GreetingView("Hello, Android!")
    }
}