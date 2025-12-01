package com.tqd.streamnow

import android.util.Log
import org.webrtc.audio.JavaAudioDeviceModule

class WebRtcAudioCaptureCallback(
    private val onPcmData: (ByteArray, Int) -> Unit
) : JavaAudioDeviceModule.AudioRecordErrorCallback,
    JavaAudioDeviceModule.AudioRecordStateCallback {
    override fun onWebRtcAudioRecordInitError(p0: String?) {
        Log.d("ADM", "AudioRecord init error: $p0")
    }

    override fun onWebRtcAudioRecordStartError(
        p0: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
        p1: String?
    ) {
      Log.d("ADM", "AudioRecord start error: $p0, $p1")
    }

    override fun onWebRtcAudioRecordError(errorMessage: String?) {
        Log.e("ADM", "Audio record error: $errorMessage")
    }

    override fun onWebRtcAudioRecordStart() {
        Log.d("ADM", "AudioRecord start")
    }

    override fun onWebRtcAudioRecordStop() {
        Log.d("ADM", "AudioRecord stop")
    }

    fun onAudioFrame(data: ByteArray, size: Int) {
        onPcmData(data, size)
    }
}