//
//  CallViewModel.swift
//  iosApp
//
//  Created by dinh on 8/11/25.
//

import Foundation
import Combine
import SocketIO
import WebRTC
import Dispatch
import UIKit

@MainActor
class CallViewModel :NSObject, ObservableObject,RTCPeerConnectionDelegate
{
    
    
//    func peerConnection(_ peerConnection: RTCPeerConnection,
//                        didAdd rtpReceiver: RTCRtpReceiver,
//                        streams: [RTCMediaStream]) {
//        for stream in streams {
//            if let videoTrack = stream.videoTracks.first {
//                DispatchQueue.main.async {
//                    self.remoteVideoTrack = videoTrack
//                    print("Remote video track received: \(videoTrack)")
//                }
//            }
//
//            if let audioTrack = stream.audioTracks.first {
//                print("Remote audio track received: \(audioTrack)")
//            }
//        }
//    }
    
   
    
    @Published var isConnected=false
    @Published var statusMessage = " Not connected"
//    @Published var localSDP: String = ""
//    @Published var remoteSDP: String = ""
    
    @Published var remoteVideoTrack: RTCVideoTrack?
    
    @Published var localVideoTrack: RTCVideoTrack?
    
    // simple renderer you can replace with a UIView-backed RTCVideoRenderer
    //private let remoteRenderer = FrameRenderer()
    //private let localRenderer = FrameRenderer()
    // For production rendering use SwiftUI VideoView (VideoView.swift) which creates a RTCMTLVideoView.
    // The FrameRenderer class remains below only for debug if you need raw frames; we won't attach it by default.

    var isReady  = false
    
    private var username = "ioos"
    private var roomname = "123"
    private var manager :SocketManager
    private var socket:SocketIOClient
    //private var webRTCManager
    private var cancellables = Set<AnyCancellable>()
    
    
    private var factory: RTCPeerConnectionFactory
    private var peerConnection: RTCPeerConnection?
    public var localStream: RTCMediaStream?
    private var capturer: RTCCameraVideoCapturer?
   
    override init() {
  
       
     
        username = UIDevice.current.name
        print("Device name: \(username)")
        
        manager = SocketManager(
            socketURL: URL(string: "http://192.168.2.6:5006")!,
            config :[.log(true),.compress]
        )
        socket = manager.defaultSocket
        self.factory = RTCPeerConnectionFactory()
        super.init()
        
        RTCInitializeSSL()
     
        createPeerConnection()
        createLocalStream()
        
        
        setupWebsocket()
        // create peerconnection
        // create localstream
        connenct()
    }
    
   
    
    func connenct()
    {
        socket.connect()
    }
    func disconnect()
    {
        socket.disconnect()
        isConnected = false
        statusMessage = "disconnected"
    }
    
    func sendJoinRoom()
    {
        let json: [String: Any] = [
            "username": username,
            "room": roomname,
        ]
        socket.emit("join", json)
    }
    
    func sendReady()
    {
       
        let json: [String: Any] = [
            "username": username,
            "room": roomname,
        ]
        socket.emit("ready", json)
    }
    
    func setupWebsocket()
    {
        
        socket
            .on(
                clientEvent: SocketClientEvent.connect,
                callback: {
                    [weak self] _,
                    _ in
                    self?.isConnected = true
                    self?.statusMessage = "connected"
                    self?.sendJoinRoom()
           
                    print("Socket conencted")
                })
        
        socket
            .on(
                clientEvent: SocketClientEvent.disconnect,
                callback: {
                    [weak self] _,
                    _ in
            
                    print("Socket disconnect")
                })
        
        
        socket
            .on(
                clientEvent: SocketClientEvent.error,
                callback: {
                    [weak self] _,
                    _ in
            
                    print("Socket error")
                })
        socket.on("ready") {  data,ack in
            if (!self.isReady )
            {
                self.isReady = true
                self.sendReady()
                
                // tolerate different payload shapes
                guard let dict = data.first as? [String: Any] else { return }
                // Some servers include nested data or stringified JSON; be tolerant in parsing
                let payload = self.extractPayload(from: dict)
                // If 'master' exists and equals our device name, create offer
                if let master = payload?["master"] as? String {
                    let deviceName = UIDevice.current.name
                    if deviceName == master {
                        print("Device is master -> createOffer")
                     //   self.createOffer()
                    } else {
                        print("Not master, wait for offer")
                    }
                } else {
                    // no master info - default to creating offer (or change policy as needed)
                    print("No master info - creating offer by default")
               //     self.createOffer()
                }
            }
        }
        
        socket.on("data", callback: { [weak self] data,ack in
            guard let self = self else { return }

            guard let dict = data.first as? [String: Any] else {
                print("❌ data.first không phải dictionary")
                return
            }

            guard let payload = self.extractPayload(from: dict) else {
                print("❌ Không có payload trong key 'data'")
                return
            }

            guard let type = payload["type"] as? String else {
                print("❌ payload không có key 'type'")
                return
            }
            switch type {
            case "offer":
                print("Received remote offer")
                if let sdpString = payload["sdp"] as? String {
                    let offerSDP = RTCSessionDescription(type: .offer, sdp: sdpString)
                    self.peerConnection?.setRemoteDescription(offerSDP, completionHandler: { error in
                        if let error = error {
                            print("Set remote offer failed: \(error.localizedDescription)")
                            return
                        }
                        print("Remote offer set success")
                        // log remote description and set published var
                        if let remote = self.peerConnection?.remoteDescription {
                            
                        //    self.remoteSDP = remote.sdp
                            
                           
                        } else {
                            print("peerConnection.remoteDescription is nil after setRemoteDescription")
                        }
                        // Sau khi set xong -> tạo answer
                        print("Try to create answer")
                        self.createAnswer()
                    })
                }

            case "answer":
                print("Received remote answer")
                if let sdpString = payload["sdp"] as? String {
                    let answerSDP = RTCSessionDescription(type: .answer, sdp: sdpString)
                    self.peerConnection?.setRemoteDescription(answerSDP, completionHandler: { error in
                        if let error = error {
                            print("Set remote answer failed: \(error.localizedDescription)")
                        } else {
                            print("Remote answer set success")
                            if let remote = self.peerConnection?.remoteDescription {
                             //   self.remoteSDP = remote.sdp
                                print("RemoteDescription SDP length: \(remote.sdp.count) chars")
                            }
                        }
                    })
                }

            case "candidate":
                print("Received remote ICE candidate")
                if let candidateObj = payload["candidate"] {
                    // candidate could be [String:Any] or a JSON string
                    var candidateDict: [String: Any]? = nil
                    if let d = candidateObj as? [String: Any] {
                        candidateDict = d
                    } else if let s = candidateObj as? String,
                              let data = s.data(using: .utf8) {
                        candidateDict = (try? JSONSerialization.jsonObject(with: data, options: [])) as? [String: Any]
                    }

                    if let c = candidateDict,
                       let sdp = c["candidate"] as? String,
                       let sdpMid = c["sdpMid"] as? String {
                        // sdpMLineIndex may be Int or String; try to parse
                        var sdpMLineIndexInt32: Int32 = -1
                        if let idx = c["sdpMLineIndex"] as? Int {
                            sdpMLineIndexInt32 = Int32(idx)
                        } else if let idx = c["sdpMLineIndex"] as? Int32 {
                            sdpMLineIndexInt32 = idx
                        } else if let idxStr = c["sdpMLineIndex"] as? String, let idx = Int32(idxStr) {
                            sdpMLineIndexInt32 = idx
                        }

                        if sdpMLineIndexInt32 >= 0 {
                            let candidate = RTCIceCandidate(sdp: sdp, sdpMLineIndex: sdpMLineIndexInt32, sdpMid: sdpMid)
                            self.peerConnection?.add(candidate)
                            print("Added ICE candidate")
                        } else {
                            print("Invalid sdpMLineIndex for candidate: \(String(describing: c["sdpMLineIndex"]))")
                        }
                    }
                }

            default:
                print("Unknown type: \(type)")
            }

        })
        
    }

    private func extractPayload(from dict: [String: Any]) -> [String: Any]? {
        // If dict contains "data" as dict or string, return that; otherwise return dict itself
        if let dataObj = dict["data"] {
            if let dataDict = dataObj as? [String: Any] {
                return dataDict
            } else if let dataStr = dataObj as? String, let d = dataStr.data(using: .utf8) {
                return (try? JSONSerialization.jsonObject(with: d, options: [])) as? [String: Any]
            }
        }
        return dict
    }

    private func emitCandidate(_ candidate: RTCIceCandidate) {
        // Match Android signal shape: { username, room, data: { type: "candidate", candidate: { sdpMid, sdpMLineIndex, candidate }}}
        let candidateDict: [String: Any] = [
            "sdpMid": candidate.sdpMid ?? "",
            "sdpMLineIndex": Int(candidate.sdpMLineIndex),
            "candidate": candidate.sdp ?? ""
        ]
        let myCandidateData: [String: Any] = [
            "type": "candidate",
            "candidate": candidateDict
        ]
        let data: [String: Any] = [
            "username": self.username,
            "room": self.roomname,
            "data": myCandidateData
        ]
        self.socket.emit("data", data)
    }
    
    private func createPeerConnection() {
        let config = RTCConfiguration()
           config.iceServers = [
              // RTCIceServer(urlStrings: ["stun:stun.l.google.com:19302"])
           ]

           let constraints = RTCMediaConstraints(
               mandatoryConstraints: nil,
               optionalConstraints: ["DtlsSrtpKeyAgreement": "true"]
           )

           peerConnection = factory.peerConnection(
               with: config,
               constraints: constraints,
               delegate: self
           )
    }
        
    // MARK: - Local Media
     func createLocalStream() {
         // create audio
         let audioSource = factory.audioSource(with: nil)
         let audioTrack = factory.audioTrack(with: audioSource, trackId: "audio0")
         peerConnection?.add(audioTrack, streamIds: ["stream0"]) // keep for legacy compatibility

         // Video track
         let videoSource = factory.videoSource()
         capturer = RTCCameraVideoCapturer(delegate: videoSource)
         let videoTrack = factory.videoTrack(with: videoSource, trackId: "video0")
         // Prefer addTrack to be consistent with modern APIs
         if let sender = peerConnection?.add(videoTrack, streamIds: ["stream0"]) {
             print("Added local video sender: \(sender.senderId ?? "unknown")")
         } else {
             // fallback - still call add for older API compat
             peerConnection?.add(videoTrack, streamIds: ["stream0"])
         }

         // Start capture: choose front camera and first supported format
         if let device = RTCCameraVideoCapturer.captureDevices().first(where: { $0.position == .front }) {
             if let format = RTCCameraVideoCapturer.supportedFormats(for: device).first,
                let fps = format.videoSupportedFrameRateRanges.first?.maxFrameRate {
                 capturer?.startCapture(with: device, format: format, fps: Int(fps))
             }
         }

         self.localVideoTrack = videoTrack
        // self.localVideoTrack?.add(localRenderer)
    }

    func createAnswer() {
        let constraints = RTCMediaConstraints(
            mandatoryConstraints: ["OfferToReceiveAudio": "true",
                                   "OfferToReceiveVideo": "true"],
            optionalConstraints: nil
        )
        
        peerConnection?.answer(for: constraints) { [weak self] sdp, error in
            guard let self = self, let sdp = sdp else {
                if let error = error { print("Answer creation failed: \(error.localizedDescription)") }
                return
            }

            // Set local SDP and wait for completion before sending
            self.peerConnection?.setLocalDescription(sdp, completionHandler: { err in
                if let err = err {
                    print("Failed to set local SDP for answer: \(err.localizedDescription)")
                    return
                }
                
                // Tạo JSON answer giống Android
                let answerJson: [String: Any] = [
                    "type": "answer",
                    "sdp": sdp.sdp
                ]

                let data: [String: Any] = [
                    "username": self.username,
                    "room": self.roomname,
                    "data": answerJson
                ]

                // Gửi qua SocketIO
                self.socket.emit("data", data)
                print("Sent answer")
            })
        //    self.localSDP = sdp.sdp
        }
    }
    
        
    // MARK: - Create Offer
    func createOffer() {
        let constraints = RTCMediaConstraints(
            mandatoryConstraints: [
                "OfferToReceiveAudio":"true",
                "OfferToReceiveVideo":"true"
            ],
            optionalConstraints: nil
        )
        peerConnection?.offer(for: constraints) { [weak self] sdp, error in
            guard let self = self, let sdp = sdp else {
                if let error = error { print("Offer creation failed: \(error.localizedDescription)") }
                return
            }
            self.peerConnection?
                .setLocalDescription(sdp, completionHandler: { err in
                    if let err = err {
                        print("Failed to set local SDP: \(err.localizedDescription)")
                        return
                    }
                               
                    print("Local SDP set successfully")
                               
                    // 3️⃣ Emit Offer sau khi setLocalDescription thành công
                    let offer: [String: Any] = [
                        "type": "offer",
                        "sdp": sdp.sdp
                    ]
                               
                    let data: [String: Any] = [
                        "username": self.username,
                        "room": self.roomname,
                        "data": offer
                    ]
                               
                    self.socket.emit("data", data)
                    print("Sent offer")
                })
       //    self.localSDP = sdp.sdp
        }
    }

    
        
    // MARK: - Set Remote SDP
    func setRemoteSDP(sdp: String) {
        let sessionDescription = RTCSessionDescription(type: .answer, sdp: sdp)
        peerConnection?
            .setRemoteDescription(sessionDescription, completionHandler: { error in
                print("Remote SDP set")
            })
    }
    
    
    
    // MARK: - RTCPeerConnectionDelegate

    func peerConnection(_ peerConnection: RTCPeerConnection,
                        didAdd rtpReceiver: RTCRtpReceiver,
                        streams: [RTCMediaStream]) {
        // Unified Plan: use receiver.track() for incoming tracks
        if let track = rtpReceiver.track as? RTCVideoTrack {
            DispatchQueue.main.async {
                // publish the track and let the UI's VideoView attach its renderer
                self.remoteVideoTrack = track
                 print("didAdd rtpReceiver - video track id: \(track.trackId)")
                // log receiver and streams details
                print("RTCRtpReceiver id: \(rtpReceiver.receiverId ?? "unknown") kind: \(rtpReceiver.track?.kind ?? "unknown")")
                if streams.isEmpty {
                    print("No media streams provided in didAdd rtpReceiver")
                } else {
                    for s in streams {
                        print("Stream id: \(s.streamId) audioTracks: \(s.audioTracks.count) videoTracks: \(s.videoTracks.count)")
                        for vt in s.videoTracks {
                            print(" - stream videoTrack id: \(vt.trackId)")
                        }
                        for at in s.audioTracks {
                            print(" - stream audioTrack id: \(at.trackId)")
                        }
                    }
                }
            }
        } else {
            // Also check streams for older implementations
            for stream in streams {
                if let videoTrack = stream.videoTracks.first {
                    DispatchQueue.main.async {
                        // publish the track and let the UI attach a renderer
                        self.remoteVideoTrack = videoTrack
                         print("didAdd stream video track: \(videoTrack.trackId)")
                        print("Stream id: \(stream.streamId) audioTracks: \(stream.audioTracks.count) videoTracks: \(stream.videoTracks.count)")
                        for vt in stream.videoTracks { print(" - videoTrack id: \(vt.trackId)") }
                        for at in stream.audioTracks { print(" - audioTrack id: \(at.trackId)") }
                    }
                } else {
                    print("didAdd rtpReceiver: no video track in streams; streams count = \(streams.count)")
                }
            }
        }
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {
        print("Signaling state changed: \(stateChanged.rawValue)")
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {
        print("didAdd stream called")
        print("Stream id: \(stream.streamId) videoTracks: \(stream.videoTracks.count) audioTracks: \(stream.audioTracks.count)")
        if let v = stream.videoTracks.first {
            // publish the track and let the UI attach its renderer
            self.remoteVideoTrack = v
            print("Attached remote track from didAdd stream id: \(v.trackId)")
        } else {
            print("didAdd stream: no video tracks in stream")
        }
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {
        print("didRemove stream")
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        print("ICE connection state: \(newState.rawValue)")
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {
        print("ICE gathering state: \(newState.rawValue)")
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        print("didGenerate candidate: \(candidate.sdp ?? "")")
        // Emit candidate to signaling server
        emitCandidate(candidate)
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {
        print("didRemove candidates")
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {
        print("didOpen dataChannel")
    }

    func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {
        print("peerConnectionShouldNegotiate")

    }

    // Optional: attach cleanup to remove renderers when done
    func cleanup() {
        // UI (VideoView) will remove renderers when its view is dismantled; here just clear the track reference
        remoteVideoTrack = nil
         capturer?.stopCapture()
         peerConnection?.close()
     }
}

// Keep a lightweight debug FrameRenderer available if you need raw frame prints — not used by default.
class FrameRenderer: NSObject, RTCVideoRenderer {
    func setSize(_ size: CGSize) {}

    func renderFrame(_ frame: RTCVideoFrame?) {
        guard let frame = frame else { return }
        print("Got video frame: \(frame)")
    }
}
