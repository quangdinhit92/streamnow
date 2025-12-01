package com.tqd.streamnow

/**
 * Simple dispatcher to forward decoded WebRTC PCM samples from the JavaAudioDeviceModule
 * to whoever registers a handler (for example, PeerToRtmpStreamer::onWebRtcPcm).
 *
 * Usage:
 *  - In your ADM builder use .setAudioSamplesReadyCallback { samples ->
 *        AudioPcmDispatcher.callback?.invoke(samples.data, samples.samplesPerChannel * samples.channels)
 *    }
 *  - Later, when you construct your PeerToRtmpStreamer, set:
 *      AudioPcmDispatcher.callback = streamer::onWebRtcPcm
 */
object AudioPcmDispatcher {
    // callback receives (pcmBytes, sizeInBytes)
    @Volatile
    var callback: ((ByteArray, Int) -> Unit)? = null
}

