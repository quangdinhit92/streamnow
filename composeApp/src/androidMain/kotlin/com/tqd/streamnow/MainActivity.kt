package com.tqd.streamnow

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.tqd.streamnow.screen.HomeScreen
import com.tqd.streamnow.webrtc.AudioPcmBridge
import com.tqd.streamnow.webrtc.RtmpMuxer
import com.tqd.streamnow.webrtc.rtmp.RtmpsPublisher
import com.tqd.streamnow.webrtc.rtmp.RtmpUrlPreflight
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import org.webrtc.audio.JavaAudioDeviceModule


class MainActivity : ComponentActivity() {

    private var rtmpsPublisher: RtmpsPublisher? = null

    private companion object {
        // IMPORTANT:
        // - 0.0.0.0 is ONLY for server bind/listen, NOT for client connect.
        // Local RTMP (LAN) from your server: rtmp://192.168.2.8:1935/live + streamKey=demo
        private const val RTMPS_URL =
            "rtmp://192.168.2.8:1935/live/demo"
        private const val RTMPS_MAX_ATTEMPTS = 3
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val rootEglBase: EglBase = EglBase.create()
        AudioUtils.setAudioToSpeaker(this, true)

        val options = PeerConnectionFactory.InitializationOptions.builder(applicationContext)
            .setEnableInternalTracer(true).setFieldTrials("WebRTC-H264HighProfile/Enabled/")
            .createInitializationOptions()
        PeerConnectionFactory.initialize(options)

        val audioDeviceModule = JavaAudioDeviceModule.builder(this)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setSamplesReadyCallback { audioSamples ->
                val pcm = audioSamples.data
                val sampleRate = audioSamples.sampleRate
                val channels = audioSamples.channelCount
                val numSamples = pcm.size / (2 * channels) // 16-bit PCM

                AudioPcmBridge.onPcmData(pcm, sampleRate, channels, numSamples)
            }
            .createAudioDeviceModule()

        val peerConnectionFactory: PeerConnectionFactory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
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

        // Help you catch the #1 local RTMP mistake early.
        RtmpUrlPreflight.logCommonMistakes(this, RTMPS_URL)

        // Start RTMP(S) publisher AFTER initialization to reduce early failures.
        startRtmpsWithRetry()

        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    HomeScreen(
                        modifier = Modifier.padding(),
                        rootEglBase,
                        peerConnectionFactory = peerConnectionFactory,
                    )
                }
            }
        }
    }

    private fun startRtmpsWithRetry() {
        Thread {
            var attempt = 0
            while (attempt < RTMPS_MAX_ATTEMPTS && !isFinishing && !isDestroyed) {
                attempt++
                try {
                    Log.d("RTMPS_PUBLISH", "Starting publisher attempt=$attempt url=$RTMPS_URL")
                    val publisher = RtmpsPublisher(RTMPS_URL)

                    // Optional quick socket preflight for local RTMP.
                    // If this logs false, you're not reaching the server host/port at all.
                    runCatching {
                        val p = com.tqd.streamnow.webrtc.RtmpUrlParser.parse(RTMPS_URL)
                        val ok = RtmpUrlPreflight.canConnect(p.host, p.port)
                        Log.d("RTMP_PREFLIGHT", "TCP reachable host=${p.host} port=${p.port} ok=$ok")
                    }

                    val transport = publisher.start()

                    runOnUiThread {
                        RtmpMuxer.resetTimestamps()
                        RtmpMuxer.transport = transport
                        rtmpsPublisher = publisher
                    }

                    Log.d("RTMPS_PUBLISH", "Publisher started (attempt=$attempt)")
                    return@Thread
                } catch (t: Throwable) {
                    Log.e("RTMPS_PUBLISH", "Start publisher failed (attempt=$attempt)", t)
                    try {
                        Thread.sleep(1500L)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                }
            }
        }.start()
    }

    override fun onDestroy() {
        runCatching { RtmpMuxer.transport = null }
        runCatching { rtmpsPublisher?.stop() }
        rtmpsPublisher = null
        super.onDestroy()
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
