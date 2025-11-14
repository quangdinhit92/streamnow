package com.tqd.streamnow

import android.content.Context
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.squareup.moshi.Moshi
import com.tqd.streamnow.base.BaseOutput
import com.tqd.streamnow.base.BaseViewModel
import com.tqd.streamnow.datasource.SocketIoSignal
import com.tqd.streamnow.domain.RoboHeadTurnCommandPayload
import com.tqd.streamnow.domain.RoboMoveCommandPayload


import com.tqd.streamnow.domain.Signal
import com.tqd.streamnow.webrtc.PeerConnectionClient
import com.tqd.streamnow.webrtc.PeerConnectionManager

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.webrtc.Camera1Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.EglBase
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnectionFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack


sealed class ServerUserAction() {
    data class leftJoystickMove(val x: Float, val y: Float, val r: Float) : UserAction()
    data class rightJoystickMove(val phi: Int, val theta: Int) : UserAction()
    object onStopControl : UserAction()
}

interface ServerOutput : BaseOutput {
    val remoteStream: StateFlow<Array<MediaStream>>
    val localStream: StateFlow<Array<MediaStream>>


    val myRemoteStreams: StateFlow<Map<String, Array<MediaStream>>>
}


class ServerViewModel(
    private val context: Context, private val moshi: Moshi
) : BaseViewModel(), ServerOutput {

    override val output: ServerOutput
        get() = this


    private var _remoteStream = MutableStateFlow<Array<out MediaStream>>(emptyArray())
    override val remoteStream: StateFlow<Array<MediaStream>> = _remoteStream.map {
        it.filterNotNull().toTypedArray()
    }.stateIn(
        scope = viewModelScope, started = SharingStarted.Lazily, initialValue = emptyArray()
    )


    private var _localStream = MutableStateFlow<Array<out MediaStream>>(emptyArray())
    override val localStream: StateFlow<Array<MediaStream>> = _localStream.map {
        it.filterNotNull().toTypedArray()
    }.stateIn(
        scope = viewModelScope, started = SharingStarted.Lazily, initialValue = emptyArray()
    )

    private var _myRemoteStreams = MutableStateFlow<Map<String, Array<MediaStream>>>(emptyMap())
    override val myRemoteStreams: StateFlow<Map<String, Array<MediaStream>>> = _myRemoteStreams
        .stateIn(
            scope = viewModelScope, started = SharingStarted.Lazily, initialValue = emptyMap()
        )

    private var roomName = "123"
    private var userName = "AndroidDevice"

    fun setUserAndRoom(room: String, user: String) {
        roomName = room
        userName = user

    }

    private lateinit var signal: Signal

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var rootEglBase: EglBase? = null

    private val lock = Any()


    fun setupPeer(peerConnectionFactory: PeerConnectionFactory, rootEglBase: EglBase) {
        synchronized(lock) {
            if (null != this.peerConnectionFactory) return
            this.peerConnectionFactory = peerConnectionFactory
            this.rootEglBase = rootEglBase

        }


        val currentLocalMediaStream = createLocalStream();
        viewModelScope.launch {
            _localStream.value = currentLocalMediaStream?.let { arrayOf(it) } ?: emptyArray()
        }


        signal = SocketIoSignal().apply {
            this.initConnection()
            this.setOnListenReady {

//                PeerConnectionClient(
//                    onGetRemoteStream = {
//                        viewModelScope.launch {
//                            _remoteStream.value = it
//                        }
//                    },  currentLocalMediaStream,signal = this, peerConnectionFactory, roomName, userName
//                ).apply {
//                    PeerConnectionManager.addPeer(this)
//                }

            }
        }


    }


    private fun createCameraCapturer(enumerator: CameraEnumerator): VideoCapturer? {
        val deviceNames = enumerator.getDeviceNames();

        // Trying to find a front facing camera!
        for (deviceName in deviceNames) {
            if (enumerator.isFrontFacing(deviceName)) {
                val videoCapturer: VideoCapturer = enumerator.createCapturer(deviceName, null);

                if (videoCapturer != null) {
                    return videoCapturer;
                }
            }
        }

        // We were not able to find a front cam. Look for other cameras
        for (deviceName in deviceNames) {
            if (!enumerator.isFrontFacing(deviceName)) {
                val videoCapturer: VideoCapturer = enumerator.createCapturer(deviceName, null);
                if (videoCapturer != null) {
                    return videoCapturer;
                }
            }
        }

        return null;
    }




    private fun createLocalStream(): MediaStream? {
        val factory = peerConnectionFactory ?: return null

        // 🎙️ 1. Tạo audio source & track
        val audioConstraints = MediaConstraints().apply {
            optional.add(MediaConstraints.KeyValuePair("DtlsSrtpKeyAgreement", "true"))
        }
        val audioSource = factory.createAudioSource(audioConstraints)
        val localAudioTrack = factory.createAudioTrack("local_audio_track", audioSource)
        localAudioTrack.setEnabled(true)

        // 🎥 2. Tạo video source & track
        val videoCapturer = createCameraCapturer(Camera1Enumerator(false)) ?: return null
        val surfaceTextureHelper =
            SurfaceTextureHelper.create("CaptureThread", rootEglBase!!.eglBaseContext)
        val videoSource = factory.createVideoSource(videoCapturer.isScreencast)
        videoCapturer.initialize(surfaceTextureHelper, context, videoSource.capturerObserver)
        videoCapturer.startCapture(1280, 720, 30)

        val localVideoTrack = factory.createVideoTrack("local_video_track", videoSource)
        localVideoTrack.setEnabled(true)

        // 🌐 3. Gộp cả hai track vào MediaStream
        val localStream = factory.createLocalMediaStream("local_stream")
        localStream.addTrack(localAudioTrack)
        localStream.addTrack(localVideoTrack)

        // Nếu cần lưu lại cho PeerConnectionClient sử dụng
        //  peerConnectionClient?.setLocalTracks(localVideoTrack, localAudioTrack)

        return localStream
    }


}