package com.tqd.streamnow.webrtc

import android.os.Build
import android.util.Log
import com.tqd.streamnow.domain.Signal
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.webrtc.AddIceObserver
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer

class PeerConnectionClient(
    private val onGetRemoteStream: (Array<out MediaStream>) -> Unit,
    private val localMediaStream: MediaStream?,
    private val onExposeConnected : ((()-> Unit)-> Unit) ={ _ ->},
    private val onExposeClose : ((() -> Unit ) -> Unit) ={_ ->},
    private val onExposeDataChange:(((String)-> Unit)  -> Unit) ={},
    private val onSendData : (String,JsonObject)-> Unit,

    private val peerConnectionFactory: PeerConnectionFactory,
    private val roomName: String,
    private val userName: String,
    private val peerConnectionId:String

) {
    private val TAG: String = "PeerConnectionClient"

    private var peerJob: Job = Job()
    private val expectationHanlder = CoroutineExceptionHandler { _, exception ->
            Log.e(TAG, "Coroutine exception: ${exception.localizedMessage}")
    }
    private val webRTCScope = CoroutineScope(
        Dispatchers.Default.limitedParallelism(1) + peerJob + expectationHanlder
    )

    companion object {
        private const val ANSWER = "answer"
        private const val OFFER = "offer"
        private const val CANDIDATE = "candidate"
    }


    fun getJob(): Job {
        return peerJob
    }

    fun stop(){}
    val myIdentity = buildJsonObject {
        put("username", userName)
        put("room", roomName)
    }
    var isReady = false
    private var peerConnection: PeerConnection? = null
    private var channel: DataChannel? = null
    val iceServers: List<PeerConnection.IceServer> = listOf(
//        PeerConnection.IceServer.builder("turn:relay11.expressturn.com:3478")
//            .setUsername("efWHQU8DBSR5PQCAB6").setPassword("QAC1iNJtnUOtSE4C").createIceServer()
    )
    init {


        onExposeConnected({
            Log.d(TAG, "Socket connected")
            onSendData.invoke("join",myIdentity)
        })

        onExposeClose({
            Log.d(TAG, "Close---->")
        })

        onExposeDataChange(::onDataChangeListener)


        initializePeerConnection()

    }

    private fun onReceiveReady(readyData:String)
    {
        Log.d(TAG, "onReady----> ${readyData}")
            if (!isReady) {
                isReady = true

                val jsonData = JSONObject(readyData)
                val username = jsonData.optString("username", "")
                val master = if (jsonData.has("master")) jsonData.getString("master") else null
                if (master != null) {
                    val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"
                    if (deviceName ==master)
                        createOffer()
                    Log.d(TAG, "You are the master, waiting for offer")
                } else {
                    Log.d(TAG, "You are not the master, creating offer")
                }

            }
    }
    private fun onDataChangeListener(data: String) {
        val json = JSONObject(data)
        val userName:  String = json.getString("username")
        val room :String = json.getString("room")
        val jsonData = json.getJSONObject("data")

        if (userName != this.peerConnectionId)
            return
        Log.d("--JSONDATA--", "Received data: $jsonData")
        val type = jsonData.getString("type")
        when (type) {
            OFFER ->{
                Log.d(TAG, "nha offer ne")
                val sdp = jsonData.getString("sdp")
                val offer = SessionDescription(SessionDescription.Type.OFFER, sdp)
                peerConnection?.setRemoteDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        Log.d(TAG, "Remote offer set success")
                        // Sau khi set xong -> tạo answer
                        createAnswer()
                    }

                    override fun onSetFailure(error: String?) {
                        Log.e(TAG, "Set remote offer failed: $error")
                    }

                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onCreateFailure(p0: String?) {}
                }, offer)
            }
            ANSWER -> {
                 webRTCScope.launch {

                    val sessionDescription = SessionDescription(
                        SessionDescription.Type.ANSWER, jsonData.getString("sdp")
                    )
                    peerConnection?.setRemoteDescription(object : SdpObserver {
                        override fun onCreateSuccess(p0: SessionDescription?) {
                        }

                        override fun onSetSuccess() {
                        }

                        override fun onCreateFailure(p0: String?) {
                        }

                        override fun onSetFailure(p0: String?) {
                        }
                    }, sessionDescription)
                }

            }

            CANDIDATE -> webRTCScope.launch {
                val candidateJson = JSONObject(jsonData.getString("candidate"))
                val v1 = candidateJson.getString("sdpMid")
                val v2 = candidateJson.getInt("sdpMLineIndex")
                val v3 = candidateJson.getString("candidate")
                val candidate = IceCandidate(
                    v1, v2, v3
                )
                peerConnection?.addIceCandidate(candidate, object : AddIceObserver {
                    override fun onAddSuccess() {
                    //    Log.d(TAG, "addIce candidate success")
                    }

                    override fun onAddFailure(p0: String?) {
                      ///  Log.e(TAG, "addIce candidate failure" +p0)
                    }
                })
            }
        }
    }

    fun createAnswer() {
        val mediaConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }

        peerConnection?.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(answer: SessionDescription?) {
                Log.d(TAG, "Create answer success")

                // 4️⃣ Set Local Description
                peerConnection?.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        Log.d(TAG, "Set local description success")

                        // 5️⃣ Gửi Answer về peer tạo offer
                        val answerJson = buildJsonObject {
                            put("type", "answer")
                            put("sdp", answer?.description)
                        }

                        val data = buildJsonObject {
                            put("username", userName)
                            put("room", roomName)
                            put("data", answerJson)
                        }

                        onSendData("data",data)
                        Log.d(TAG, "Send answer to peer")
                    }

                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onCreateFailure(p0: String?) {}
                    override fun onSetFailure(p0: String?) {
                        Log.e(TAG, "Set local description failed: $p0")
                    }
                }, answer)
            }

            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {
                Log.e(TAG, "Create answer failed: $error")
            }
            override fun onSetFailure(p0: String?) {}
        }, mediaConstraints)
    }

    fun createOffer() {
        Log.d(TAG, "creating create offer")
        webRTCScope.launch {
            val sdpConstraint = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
            }
            try {
                peerConnection?.createOffer(object : SdpObserver {
                    override fun onCreateSuccess(p0: SessionDescription?) {
                        peerConnection?.setLocalDescription(object : SdpObserver {
                            override fun onCreateSuccess(p0: SessionDescription?) {
                                Log.d(TAG, "create SDP  success")
                            }

                            override fun onSetSuccess() {
                                val offer = buildJsonObject {
                                    put("type", "offer")
                                    put("sdp", p0?.description)
                                }
                                val data = buildJsonObject {
                                    put("username", userName)
                                    put("room", roomName)
                                    put("data", offer)
                                }
                                // Emit the offer to the remote peer
                                onSendData("data",data)

                            }
                            override fun onCreateFailure(p0: String?) {
                                Log.e(TAG, "create SDP failure")
                            }
                            override fun onSetFailure(p0: String?) {
                                Log.e(TAG, "set SDP failure" + p0)
                            }
                        }, p0)
                    }

                    override fun onSetSuccess() {
                        Log.d(TAG, "create SDP  success")
                    }

                    override fun onCreateFailure(p0: String?) {
                        Log.d(TAG, "create SDP  success")
                    }

                    override fun onSetFailure(p0: String?) {
                        Log.d(TAG, "create SDP  success")
                    }
                }, sdpConstraint)

            } catch (e: Exception) {
                Log.e(TAG, "create offer  error ${e.toString()}")
            }


        }
    }
    fun initializePeerConnection() {
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            this.iceTransportsType = PeerConnection.IceTransportsType.ALL
            this.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }

        peerConnection = peerConnectionFactory!!.createPeerConnection(rtcConfig,
            object : PeerConnection.Observer {
                override fun onSignalingChange(p0: PeerConnection.SignalingState?) {
                    Log.d(TAG, "onSignalingChange")
                }

                override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {
                    Log.d(TAG, "onIceConnectionChange ${p0?.toString()}")
                }

                override fun onIceConnectionReceivingChange(p0: Boolean) {
                    Log.d(TAG, "onIceConnectionReceivingChange")

                }

                override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {
                 //   Log.d(TAG, "onIceGatheringChange: " + p0.toString())

                }

                override fun onIceCandidate(candidate: IceCandidate?) {
                    //Log.d(TAG, " onIceCandidate " + candidate.toString())
                    candidate?.let {
                        val candidateJson = buildJsonObject {
                            put("sdpMid", candidate.sdpMid)
                            put("sdpMLineIndex", candidate.sdpMLineIndex)
                            put("candidate", candidate.sdp)
                        }

                        val myCandidateData = buildJsonObject {
                            put("type", "candidate")
                            put("candidate", candidateJson)
                        }

                        val data = buildJsonObject {
                            put("username", userName)
                            put("room", roomName)
                            put("data", myCandidateData)
                        }
                        onSendData("data",data)


                    }
                }

                override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {
                   // Log.d(TAG, "onIceCandidatesRemoved")

                }

                override fun onAddStream(p0: MediaStream?) {
                    Log.d(TAG, "onAddStream")

                }

                override fun onRemoveStream(p0: MediaStream?) {
                    Log.d(TAG, "onRemoveStream")

                }

                override fun onDataChannel(p0: DataChannel?) {
                    p0?.let {
                        channel = it
                    }

                    channel?.registerObserver(object : DataChannel.Observer {
                        override fun onBufferedAmountChange(p0: Long) {
                            Log.d(TAG, "onBufferedAmountChange---->")
                        }

                        override fun onStateChange() {
                           //` Log.d(TAG, "onStateChange---->")
                        }

                        override fun onMessage(buffer: DataChannel.Buffer?) {
                            buffer?.let {
                                val message = if (buffer.binary) {
                                    // Handle binary message
                                    String(buffer.data.array(), Charsets.UTF_8)
                                } else {
                                    try {
                                        val byteBuffer = buffer.data
                                        val bytes = ByteArray(byteBuffer.remaining())
                                        byteBuffer.get(bytes)
                                        val result = String(bytes, Charsets.UTF_8)

                                        Log.d(TAG, "onMessage---->" + result)
                                    } catch (e: Exception) {
                                        e.toString()
                                    }
                                }
                            }
                        }
                    })

                    Log.d(TAG, "onDataChannel " + p0.toString())
                }

                override fun onAddTrack(
                    receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?
                ) {

                    mediaStreams?.let { streams ->
//                        Log.d(TAG,"onGetRemoteStream size ${streams.size} ${streams.toString()}")
//                            for (stream in streams) {
//                                for (track in stream.videoTracks) {
//                                    Log.d("---STREAM---", "Video Track: ${track.id()}")
//                                }
//                                for (track in stream.audioTracks) {
//                                    Log.d("---STREAM---", "Audio Track: ${track.id()}")
//                                }
//                            }
                        Log.d("---STREAM---", "mediaStreams ${peerConnectionId}")
                        onGetRemoteStream.invoke(streams)
                    }
                }

                override fun onTrack(transceiver: RtpTransceiver?) {
                    val receiver = transceiver?.receiver
                    val track = receiver?.track()
                    if (track != null) {
                        if (track.kind() == MediaStreamTrack.VIDEO_TRACK_KIND) {
                            Log.d(TAG, "Video track added: ${track.id()}")
                        } else if (track.kind() == MediaStreamTrack.AUDIO_TRACK_KIND) {
                            Log.d(TAG, "Audio track added: ${track.id()}")
                        }
                    }
                }

                override fun onRenegotiationNeeded() {
                    Log.d(TAG, "onRenegotiationNeeded")
                }
            })!!

        val sender =localMediaStream?.let {
            peerConnection?.addTrack(it.videoTracks[0], listOf("stream"))
            peerConnection?.addTrack(it.audioTracks[0], listOf("stream"))

        }

        if (sender != null) {
            Log.d(TAG, "Video track added successfully: ${sender.id()}")
        } else {
            Log.e(TAG, "Failed to add video track")
        }
        val dataChannelInit = DataChannel.Init()
        dataChannelInit.ordered = true // Ensure the messages are sent in order
        dataChannelInit.maxRetransmits = -1 // Unlimited retransmissions
        channel = peerConnection?.createDataChannel("commands", dataChannelInit)
    }
    fun cleanupResource() {
        peerConnection?.close()
        channel?.close()
    }

    fun sendPayload(payload: String) {
        channel?.send(DataChannel.Buffer(ByteBuffer.wrap(payload.toByteArray()), false))
    }
}