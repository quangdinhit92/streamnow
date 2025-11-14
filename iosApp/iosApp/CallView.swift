//
//  CallView.swift
//  iosApp
//
//  Created by dinh on 8/11/25.
//
import SwiftUI
import AVFoundation

import WebRTC

struct CallView : View
{
    @StateObject private var viewModel = CallViewModel()
    var body : some View{
        VStack(spacing: 20) {
            Text("Webrtc + socketIo").font(.title2).padding(.top,40)
            Text(viewModel.statusMessage)
                .foregroundColor(viewModel.isConnected ? .green : .red)
                .padding()
            
            if let track = viewModel.localVideoTrack {
                VideoView(track: track)
                    .frame(width: 200, height: 150)
                    .cornerRadius(8)
            } else {
                Text("Local video not ready")
                    .foregroundColor(.gray)
            }
            
            if let remoteTrack = viewModel.remoteVideoTrack {
                VideoView(track: remoteTrack)
                    .frame(width: 300, height: 200)
            }
        }
        .onAppear {
                    requestPermissions()
                }

    }
    
    private func requestPermissions() {
            AVCaptureDevice.requestAccess(for: .video) { grantedVideo in
                AVCaptureDevice.requestAccess(for: .audio) { grantedAudio in
                    DispatchQueue.main.async {
                        if grantedVideo && grantedAudio {
                            // Quyền được cấp, tạo local stream và kết nối
//                            viewModel.createLocalStream()
//                            viewModel.connenct()
                        } else {
                            print("Camera or Microphone permission denied")
                            viewModel.statusMessage = "Permissions denied"
                        }
                    }
                }
            }
        }
    
    
}

    struct CallPreviews: PreviewProvider {
        static var previews: some View {
            CallView()
        }
    }

