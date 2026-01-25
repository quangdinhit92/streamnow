package com.tqd.streamnow

import android.content.Context
import android.os.Build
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
import com.tqd.streamnow.webrtc.WebRtcVideoSinkToRtmp
import com.tqd.streamnow.webrtc.WebRtcVideoToRtmpStreamer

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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.webrtc.AudioTrack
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
import java.util.concurrent.ConcurrentHashMap


sealed class UserAction() {
    data class leftJoystickMove(val x: Float, val y: Float, val r: Float) : UserAction()
    data class rightJoystickMove(val phi: Int, val theta: Int) : UserAction()
    object onStopControl : UserAction()
}

interface Output : BaseOutput {
    val remoteStream: StateFlow<Array<MediaStream>>
    val localStream: StateFlow<Array<MediaStream>>
    val myPeerStreams : StateFlow<List<Pair<String, Array<out MediaStream>>>>
}


class MainViewModel(
    private val context: Context, private val moshi: Moshi
) : BaseViewModel(), Output {

    //    private var isReady = false
    override val output: Output
        get() = this


    private var _remoteStream = MutableStateFlow<Array<out MediaStream>>(emptyArray())
    override val remoteStream: StateFlow<Array<MediaStream>> = _remoteStream.map {
        it.filterNotNull().toTypedArray()
    }.stateIn(
        scope = viewModelScope, started = SharingStarted.Lazily, initialValue = emptyArray()
    )


    private val _myPeerStreams =
        MutableStateFlow<ConcurrentHashMap<String, Array<out MediaStream>>>(ConcurrentHashMap())

    override  val myPeerStreams : StateFlow<List<Pair<String, Array<out MediaStream>>>> = _myPeerStreams.map { item -> item.map { (peerId,stream) ->
        Pair(peerId,stream)
    } }.stateIn(scope = viewModelScope, started = SharingStarted.Lazily, initialValue = emptyList())



    private var _localStream = MutableStateFlow<Array<out MediaStream>>(emptyArray())
    override val localStream: StateFlow<Array<MediaStream>> = _localStream.map {
        it.filterNotNull().toTypedArray()
    }.stateIn(
        scope = viewModelScope, started = SharingStarted.Lazily, initialValue = emptyArray()
    )

    private val _rightAction: MutableSharedFlow<UserAction.rightJoystickMove> = MutableSharedFlow()
    private val rightAction = _rightAction

    private val _leftAction: MutableSharedFlow<UserAction.leftJoystickMove> = MutableSharedFlow()
    private val leftAction = _leftAction

    private val _localVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val localVideoTrack: StateFlow<VideoTrack?> = _localVideoTrack

    private val _localAudioTrack = MutableStateFlow<AudioTrack?>(null)
    val localAudioTrack: StateFlow<AudioTrack?> = _localAudioTrack

    private var rtmpVideoStreamer: WebRtcVideoToRtmpStreamer? = null
    private var rtmpVideoSink: WebRtcVideoSinkToRtmp? = null

    init {

        viewModelScope.launch(CoroutineExceptionHandler { coroutineContext, throwable ->
            showError("rightAction:" + throwable.toString())
        }) {
            rightAction.debounce(100).distinctUntilChanged().collectLatest {

                val payload = RoboHeadTurnCommandPayload(phi = it.phi, theta = it.theta)

                val jsonPayload =
                    moshi.adapter(RoboHeadTurnCommandPayload::class.java).toJson(payload)
                Log.d("JOYSTICK_3D", "${jsonPayload}")
                //  peerConnectionClient?.sendPayload(jsonPayload)

            }
        }

        viewModelScope.launch(CoroutineExceptionHandler { coroutineContext, throwable ->
            showError("leftAction:" + throwable.toString())
        }) {
            leftAction.debounce(50).collectLatest {
                val payload = RoboMoveCommandPayload(
                    "LEFT", it.x, it.y, it.r
                )
                val jsonPayload = moshi.adapter(RoboMoveCommandPayload::class.java).toJson(payload)
                // peerConnectionClient?.sendPayload(jsonPayload)

            }
        }
    }

    private var roomName = "123"
    private var userName = "AndroidDevice"

    fun setUserAndRoom(room: String, user: String) {
        roomName = room
        userName = user

    }

    private var signal: Signal? = null

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var rootEglBase: EglBase? = null

    private val lock = Any()
    private var externalData: ((String) -> Unit)? = null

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

            this.setOnListenReady { readyData ->


                Log.d("PeerConnectionClient", "Receive signal ready from $readyData")

                val jsonData = JSONObject(readyData)
                val peerUsername = jsonData.optString("username", "")

                if (null == PeerConnectionManager.getPeer(peerUsername)) {

                    val myIdentity = buildJsonObject {
                        put("username", userName)
                        put("room", roomName)
                    }
                    this.emit("join", myIdentity)

                    PeerConnectionClient(
                        onGetRemoteStream = {

                            //   _remoteStream.value = it

                            setPeerStreams(peerUsername, it)

                        },
                        currentLocalMediaStream,
                        onExposeConnected = {},
                        onExposeClose = {},
                        onExposeDataChange = { handler ->
                            externalData = handler
                        },
                        onSendData = { event, payload -> this.emit(event, payload) },
                        peerConnectionFactory, roomName, userName,
                        peerConnectionId = peerUsername
                    ).also { client ->
                        val master =
                            if (jsonData.has("master")) jsonData.getString("master") else null
                        if (master != null) {
                            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"
                            if (deviceName == master) {
                                Log.d("WEBRTC_ANDROID", "You are the master, creating offer")
                                client.createOffer()
                            }
                        } else {
                            Log.d("WEBRTC_ANDROID", "You are not the master, creating offer")
                        }
                        PeerConnectionManager.addPeer(peerUsername, client)

                    }
                }

            }
            this.setOnListenConnected {
                Log.d("WEBRTC_ANDROID", "SocketIoSignal onConnected called")
                val myIdentity = buildJsonObject {
                    put("username", userName)
                    put("room", roomName)
                }
                this.emit("join", myIdentity)
            }
            this.setOnListenData { data ->
                Log.d("PeerConnectionClient", " Receive signal data: $data")
                externalData?.invoke(data)
            }

            this.initConnection()
        }


    }

    fun setPeerStreams(peerId: String, streams: Array<out MediaStream>) {
        val newMap = ConcurrentHashMap(_myPeerStreams.value)

        // Xóa peer cũ
        newMap.remove(peerId)

        // Thêm peer mới (copy array để tránh reference problem)
        if (streams.isNotEmpty()) {
            newMap[peerId] = streams.copyOf()
        }

        _myPeerStreams.value = newMap
    }


    fun removePeerStreams(peerId: String) {
        val newMap = ConcurrentHashMap(_myPeerStreams.value)

        // Xóa peerId khỏi map
        newMap.remove(peerId)

        // Emit StateFlow mới
        _myPeerStreams.value = newMap
    }

    /**
     * Xóa tất cả MediaStream của peer
     */
    fun removeAllPeerStreams(peerId: String) {
        val currentMap = _myPeerStreams.value
        currentMap.remove(peerId)
        _myPeerStreams.value = ConcurrentHashMap(currentMap)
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

    fun handleAction(userAction: UserAction) {
        when (userAction) {
            is UserAction.leftJoystickMove -> {
                updateLeftJoyStick(action = userAction)
            }

            is UserAction.rightJoystickMove -> {
                updateRightJoyStick(action = userAction)
            }

            UserAction.onStopControl -> {
                //peerConnectionClient?.cleanupResource()
            }

            is ServerUserAction.leftJoystickMove -> TODO()
            ServerUserAction.onStopControl -> TODO()
            is ServerUserAction.rightJoystickMove -> TODO()
        }
    }

    fun updateRightJoyStick(action: UserAction.rightJoystickMove) {
        viewModelScope.launch {
            _rightAction.emit(action)
        }
    }

    fun updateLeftJoyStick(action: UserAction.leftJoystickMove) {
        viewModelScope.launch {
            _leftAction.emit(action)
        }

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

        // Expose tracks for downstream streaming (RTMP)
        _localVideoTrack.value = localVideoTrack
        _localAudioTrack.value = localAudioTrack

        // Start RTMP video pipeline (WebRTC raw -> H264 -> VideoH264Bridge -> RtmpMuxer)
        try {
            if (rtmpVideoStreamer == null) {
                rtmpVideoStreamer = WebRtcVideoToRtmpStreamer(width = 1280, height = 720, fps = 30).also { it.start() }
                rtmpVideoSink = WebRtcVideoSinkToRtmp(rtmpVideoStreamer!!)
            }
            rtmpVideoSink?.attach(localVideoTrack)
        } catch (t: Throwable) {
            Log.e("WEBRTC_RTMP_VIDEO", "Failed to start RTMP video pipeline", t)
        }

        // 🌐 3. Gộp cả hai track vào MediaStream
        val localStream = factory.createLocalMediaStream("local_stream")
        localStream.addTrack(localAudioTrack)
        localStream.addTrack(localVideoTrack)

        return localStream
    }

    override fun onCleared() {
        runCatching { rtmpVideoSink?.detach() }
        runCatching { rtmpVideoStreamer?.stop() }
        rtmpVideoSink = null
        rtmpVideoStreamer = null
        super.onCleared()
    }

}