package com.tqd.streamnow.screen

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.compamy.robortc.jetpackrtc.VideoRenderer
import com.compamy.robortc.jetpackrtc.VideoScalingType

import com.ronin.horizontal_wheel_picker.HorizontalWheelPicker
import com.tqd.streamnow.MainViewModel
import com.tqd.streamnow.base.BaseState
import com.tqd.streamnow.component.RoboRemoteVideoScreen
import com.tqd.streamnow.component.VerticalWheelPicker
import com.tqd.streamnow.component.VirtualJoystick
import com.tqd.streamnow.component.VirtualJoystick3D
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

    val onLeftJoystickMove: (Float, Float, Float) -> Unit = { x, y, r ->
//        viewModel.handleAction(UserAction.leftJoystickMove(x, y, r))
    }
    val onRightJoystickMove: (Int, Int) -> Unit = { phi, theta ->
//        viewModel.handleAction(UserAction.rightJoystickMove(phi, theta))
    }

    HomeLandscape(
        modifier,
        rootEglBase,
        peerConnectionFactory,
        onLeftJoystickMove,
        onRightJoystickMove,
        viewModel,
        onInitPere = {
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
    peerConnectionFactory: PeerConnectionFactory,
    onLeftJoystickMove: (Float, Float, Float) -> Unit,
    onRightJoystickMove: (Int, Int) -> Unit,
    viewModel: MainViewModel,
    onInitPere: () -> Unit,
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


    var phi by remember {
        mutableStateOf(0)
    }
    var theta by remember {
        mutableStateOf(0)
    }
    Row(
        Modifier
            .fillMaxSize()
        //  .background(Color.Green)
    ) {
        Box(
            modifier = Modifier
                .weight(3f)
                .fillMaxHeight(0.5f)
                .background(Color.DarkGray)
        ) {
            if(localStream.size>0)
            {
                localStream.get(0)?.let {

                    if (!it.videoTracks.isEmpty()) {
                        var localVideoTrack =    it.videoTracks[0]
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
        Box(
            modifier = Modifier
                .weight(7f)
                .fillMaxHeight()
                .background(Color.Gray)
        ) {
            RoboRemoteVideoScreen(
                modifier,
                rootEglBase,
                object : RendererEvents {
                    override fun onFirstFrameRendered() {
                    }

                    override fun onFrameResolutionChanged(p0: Int, p1: Int, p2: Int) {
                    }
                },
                onInitPere = onInitPere,
                remoteStream = remoteStream
            )
        }


//        Box(
//            modifier = Modifier
//                .weight(2f)
//                .fillMaxHeight()
//                .background(Color.DarkGray)
//        ) {
//
//            Column(horizontalAlignment = Alignment.CenterHorizontally) {
//
//                Box(
//                    modifier = Modifier
//                        .weight(1f)
//                        .fillMaxWidth()
//                ) {
//                    HorizontalWheelPicker(
//                        modifier
//                            .fillMaxSize()
//                        // .background(Color.Green)
//                        ,
//                        totalItems = 180,
//                        initialSelectedItem = 90,
//                        onItemSelected = { selectedIndex ->
//                            phi = selectedIndex
//                            onRightJoystickMove(phi, theta)
//                        })
//                }
//                Box(
//                    modifier = Modifier
//                        .weight(1f)
//                        .fillMaxWidth()
//                ) {
//                    VerticalWheelPicker(modifier = Modifier
//                        // .background(Color.Red)
//                        .fillMaxSize(),
//                        totalItems = 180,
//                        initialSelectedItem = 90,
//                        onItemSelected = { selectedIndex ->
//                            // Handle item selection
//                            theta = selectedIndex
//                            theta = 180 - theta
//                            // Log.d("JOYSTICK_3D"," | $theta")
//                            onRightJoystickMove(phi, theta)
//                        })
//                }
//
//
//            }
//
//
//        }
    }
}

@Composable
fun HomeContent(
    modifier: Modifier,
    rootEglBase: EglBase,
    peerConnectionFactory: PeerConnectionFactory,
    viewModel: MainViewModel,
    onInitPere: () -> Unit,
    remoteStream: Array<MediaStream>,
) {

    HomePortrait(
        modifier,
        rootEglBase,
        peerConnectionFactory,
        onLeftJoystickMove = { _, _, _ -> },
        onRightJoystickMove = { _, _ -> },
        viewModel,
        onInitPere,
        remoteStream = remoteStream
    )
}


@Composable
fun HomePortrait(
    modifier: Modifier,
    rootEglBase: EglBase,
    peerConnectionFactory: PeerConnectionFactory,
    onLeftJoystickMove: (Float, Float, Float) -> Unit,
    onRightJoystickMove: (Int, Int) -> Unit,
    viewModel: MainViewModel,
    onInitPere: () -> Unit,
    remoteStream: Array<MediaStream>,
) {
    Column(
        Modifier.fillMaxSize()
    ) {

        Box(
            modifier = Modifier
                .weight(8f)
                .fillMaxWidth()
                .background(Color.Gray)
        ) {
            RoboRemoteVideoScreen(
                modifier,
                rootEglBase,
                object : RendererEvents {
                    override fun onFirstFrameRendered() {
                    }

                    override fun onFrameResolutionChanged(p0: Int, p1: Int, p2: Int) {
                    }
                },
                onInitPere = onInitPere,
                remoteStream = remoteStream
            )

        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(2f)
                .background(Color.DarkGray)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(1f)
            ) {

                VirtualJoystick(
                    baseRadius = 50.dp, knobRadius = 20.dp, onJoystickMoved = onLeftJoystickMove
                )

            }
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .weight(1f)
            ) {
                VirtualJoystick3D(
                    baseRadius = 50.dp,
                    knobRadius = 20.dp,
                    onJoystickMoved = onRightJoystickMove,
                    isAllowRelease = false
                )

            }


        }

    }

}

