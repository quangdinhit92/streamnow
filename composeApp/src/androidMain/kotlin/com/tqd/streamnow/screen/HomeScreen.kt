package com.tqd.streamnow.screen

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

import com.compamy.robortc.jetpackrtc.VideoRenderer
import com.compamy.robortc.jetpackrtc.VideoScalingType
import com.tqd.streamnow.MainViewModel
import com.tqd.streamnow.ServerViewModel


import com.tqd.streamnow.base.BaseState
import com.tqd.streamnow.component.RoboRemoteVideoScreen

import kotlinx.coroutines.flow.collectLatest
import org.koin.compose.viewmodel.koinViewModel
import org.webrtc.EglBase
import org.webrtc.MediaStream
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon.RendererEvents

@Composable
fun HomeScreen(
    modifier: Modifier,
    rootEglBase: EglBase,
    peerConnectionFactory: PeerConnectionFactory,
    viewModel: MainViewModel = koinViewModel(),
) {
    val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"
    viewModel.setUserAndRoom("123", deviceName)
    val remoteStream by viewModel.output.remoteStream.collectAsState()
    val localStream by viewModel.output.localStream.collectAsState()
    HomeLandscape(
        modifier,
        rootEglBase,
        viewModel,
        onInitPeer = {
            viewModel.setupPeer(peerConnectionFactory, rootEglBase)
        },
        remoteStream = remoteStream,
        localStream = localStream
    )
}


@Composable
fun HomeLandscape(
    modifier: Modifier,
    rootEglBase: EglBase,
    viewModel: MainViewModel,
    onInitPeer: () -> Unit,
    remoteStream: Array<out MediaStream>,
    localStream: Array<out MediaStream>,
) {
    val context = LocalContext.current

    LaunchedEffect(key1 = viewModel.notification) {

        viewModel.notification.collectLatest {
            when (it) {
                is BaseState.Error -> Toast.makeText(
                    context,
                    "Error:" + it.mess,
                    Toast.LENGTH_SHORT
                ).show()


                is BaseState.Message -> Toast.makeText(
                    context,
                    it.mess,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

    }

    Box(
        Modifier
            .fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.DarkGray)
        ) {
            if (localStream.size > 0) {
                localStream.get(0)?.let {

                    if (!it.videoTracks.isEmpty()) {
                        var localVideoTrack = it.videoTracks[0]
                        VideoRenderer(
                            modifier = modifier,
                            videoTrack = localVideoTrack,
                            videoScalingType = VideoScalingType.SCALE_ASPECT_FIT,
                            eglBaseContext = rootEglBase.eglBaseContext,
                            rendererEvents = object : RendererEvents {
                                override fun onFirstFrameRendered() {

                                }

                                override fun onFrameResolutionChanged(
                                    p0: Int,
                                    p1: Int,
                                    p2: Int
                                ) {

                                }
                            }
                        )
                    }
                }
            }

        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .fillMaxHeight(0.2f)

                .background(Color.Green),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.Center
        ) {
            RoboRemoteVideoScreen(
                Modifier
                    .fillMaxHeight()
                    .aspectRatio(1f),
                rootEglBase,
                object : RendererEvents {
                    override fun onFirstFrameRendered() {
                    }

                    override fun onFrameResolutionChanged(p0: Int, p1: Int, p2: Int) {
                    }
                },
                onInitPere = onInitPeer,
                remoteStream = remoteStream
            )
        }
    }
}
