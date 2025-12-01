package com.tqd.streamnow.webrtc

import android.content.Context
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * CameraX publisher that analyzes frames and pushes I420 bytes into PeerToRtmpStreamer
 * Usage:
 *   val pub = CameraXRtmpPublisher(context, lifecycleOwner, streamer, width, height)
 *   pub.start()
 *   pub.stop()
 */
class CameraXRtmpPublisher(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val streamer: PeerToRtmpStreamer,
    private val width: Int = 1280,
    private val height: Int = 720,
    private val useFront: Boolean = false
) {
    private val TAG = "CAMX_RTMP"
    private var cameraExecutor: ExecutorService? = null
    private var analysis: ImageAnalysis? = null

    fun start() {
        cameraExecutor = Executors.newSingleThreadExecutor()
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                val cameraProvider = cameraProviderFuture.get()

                val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

                analysis = ImageAnalysis.Builder()
                    .setTargetResolution(android.util.Size(width, height))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                // Use explicit Analyzer to make types clear
                analysis?.setAnalyzer(cameraExecutor!!, ImageAnalysis.Analyzer { image: ImageProxy ->
                    try {
                        processImageProxy(image)
                    } catch (e: Exception) {
                        Log.e(TAG, "analyzer error: ${e.message}")
                    } finally {
                        try { image.close() } catch (_: Exception) {}
                    }
                })

                try {
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(lifecycleOwner, selector, analysis)
                    Log.d(TAG, "CameraX bound and analyzer started")
                } catch (e: Exception) {
                    Log.e(TAG, "Camera bind failed: ${e.message}")
                }

            }, ContextCompat.getMainExecutor(context)
        )
    }

    fun stop() {
        try {
            analysis?.clearAnalyzer()
            cameraExecutor?.shutdownNow()
            cameraExecutor = null
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            val cameraProvider = cameraProviderFuture.get()
            cameraProvider.unbindAll()
            Log.d(TAG, "CameraX stopped")
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping CameraX: ${e.message}")
        }
    }

    private fun processImageProxy(image: ImageProxy) {
        // Expect YUV_420_888
        val format = image.format
        if (format != android.graphics.ImageFormat.YUV_420_888) {
            Log.w(TAG, "Unsupported image format: $format")
            return
        }

        val width = image.width
        val height = image.height

        val yBuffer = image.planes[0].buffer
        val uBuffer = image.planes[1].buffer
        val vBuffer = image.planes[2].buffer
        val yRowStride = image.planes[0].rowStride
        val uRowStride = image.planes[1].rowStride
        val vRowStride = image.planes[2].rowStride
        val uPixelStride = image.planes[1].pixelStride
        val vPixelStride = image.planes[2].pixelStride

        // Convert to contiguous I420
        val ySize = width * height
        val chromaWidth = width / 2
        val chromaHeight = height / 2
        val chromaSize = chromaWidth * chromaHeight
        val out = ByteArray(ySize + chromaSize * 2)

        // Y
        bufferToByteArray(yBuffer, yRowStride, 1, width, height, out, 0)

        // U
        bufferToByteArray(uBuffer, uRowStride, uPixelStride, chromaWidth, chromaHeight, out, ySize)

        // V
        bufferToByteArray(vBuffer, vRowStride, vPixelStride, chromaWidth, chromaHeight, out, ySize + chromaSize)

        // push
        streamer.pushRawI420(out)
    }

    private fun bufferToByteArray(
        buffer: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        width: Int,
        height: Int,
        out: ByteArray,
        outOffset: Int
    ) {
        // Copy with consideration of pixelStride and rowStride
        val row = ByteArray(rowStride)
        var dst = outOffset
        for (r in 0 until height) {
            buffer.position(r * rowStride)
            buffer.get(row, 0, rowStride)
            var src = 0
            for (c in 0 until width) {
                out[dst++] = row[src]
                src += pixelStride
            }
        }
    }
}
