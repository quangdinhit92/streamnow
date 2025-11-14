import SwiftUI
import WebRTC

/// SwiftUI wrapper for a WebRTC renderer (prefer RTCMTLVideoView, fallback to RTCEAGLVideoView).
/// Usage: VideoView(track: viewModel.remoteVideoTrack)
struct VideoView: UIViewRepresentable {
    let track: RTCVideoTrack?
    var contentMode: UIView.ContentMode = .scaleAspectFill

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> UIView {
        // Prefer Metal-backed view on modern devices; fallback to EAGL for compatibility
        if #available(iOS 13.0, *) {
            let mtlView = RTCMTLVideoView(frame: .zero)
            mtlView.videoContentMode = .scaleAspectFill
            mtlView.translatesAutoresizingMaskIntoConstraints = false
            context.coordinator.renderer = mtlView
            print("VideoView: using RTCMTLVideoView")
            return mtlView
        } else {
            let glView = RTCEAGLVideoView(frame: .zero)
            glView.translatesAutoresizingMaskIntoConstraints = false
            context.coordinator.renderer = glView
            print("VideoView: using RTCEAGLVideoView (fallback)")
            return glView
        }
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        // Use coordinator's renderer (set in makeUIView). Cast if needed.
        guard let renderer = context.coordinator.renderer else {
            // Try to cast the view directly
            if let r = uiView as? RTCVideoRenderer {
                context.coordinator.update(track: track, renderer: r)
            } else {
                print("VideoView: no renderer available to attach track")
            }
            return
        }
        context.coordinator.update(track: track, renderer: renderer)
    }

    static func dismantleUIView(_ uiView: UIView, coordinator: Coordinator) {
        if let renderer = coordinator.renderer {
            coordinator.cleanup(renderer: renderer)
        } else if let r = uiView as? RTCVideoRenderer {
            coordinator.cleanup(renderer: r)
        }
    }

    class Coordinator {
        private(set) var currentTrack: RTCVideoTrack?
        // RTCVideoRenderer is class-bound so we can hold weak reference to avoid retain cycles
        weak var renderer: RTCVideoRenderer?
        private var frameObserver: FrameObserver?

        func update(track: RTCVideoTrack?, renderer: RTCVideoRenderer) {
            // Debug info
            let rendererName = String(describing: type(of: renderer))
            if let newTrack = track {
                print("VideoView.Coordinator.update -> attaching track id=\(newTrack.trackId) to renderer=\(rendererName)")
            } else {
                print("VideoView.Coordinator.update -> track == nil; will remove existing if any. renderer=\(rendererName)")
            }

            // If same instance, nothing to do
            if currentTrack === track {
                print("VideoView.Coordinator.update -> same track instance, no-op")
                return
            }

            // remove previous
            if let prev = currentTrack {
                DispatchQueue.main.async {
                    print("VideoView.Coordinator.update -> removing previous track id=\(prev.trackId) from renderer=\(rendererName)")
                    prev.remove(renderer)
                }
                // also remove frame observer
                if let obs = frameObserver {
                    prev.remove(obs)
                    frameObserver = nil
                }
            }

            // attach new
            currentTrack = track
            if let t = track {
                // create and attach FrameObserver to verify frames come in
                let obs = FrameObserver()
                frameObserver = obs
                DispatchQueue.main.async {
                    print("VideoView.Coordinator.update -> adding new track id=\(t.trackId) to renderer=\(rendererName)")
                    t.add(renderer)
                    // also add observer sink
                    t.add(obs)
                }
            }
        }

        func cleanup(renderer: RTCVideoRenderer) {
            let rendererName = String(describing: type(of: renderer))
            if let prev = currentTrack {
                DispatchQueue.main.async {
                    print("VideoView.Coordinator.cleanup -> removing prev track id=\(prev.trackId) from renderer=\(rendererName)")
                    prev.remove(renderer)
                }
                if let obs = frameObserver {
                    prev.remove(obs)
                    frameObserver = nil
                }
            } else {
                print("VideoView.Coordinator.cleanup -> no prev track to remove for renderer=\(rendererName)")
            }
            currentTrack = nil
        }

        deinit {
            currentTrack = nil
            frameObserver = nil
        }
    }
}

/// Lightweight frame observer that implements `RTCVideoRenderer` and counts frames received.
/// Not intended for rendering UI — only for debug logging to confirm frames arrive from the track.
class FrameObserver: NSObject, RTCVideoRenderer {
    private var frameCount: Int = 0
    private var lastLog: Date = Date()

    func setSize(_ size: CGSize) {
        // no-op for debug sink
    }

    func renderFrame(_ frame: RTCVideoFrame?) {
        guard frame != nil else { return }
        frameCount += 1
        // log once per second to avoid spamming
        let now = Date()
        if now.timeIntervalSince(lastLog) >= 1.0 {
            lastLog = now
            //print("FrameObserver: received \(frameCount) frames (since attach)")
            frameCount = 0
        }
    }
}
