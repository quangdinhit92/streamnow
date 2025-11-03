package com.tqd.streamnow.webrtc

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class PeerConnectionManager {
    private val supervisorJob = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + supervisorJob)
    private val peers = mutableMapOf<String, PeerConnectionClient>()

    suspend fun joinAllPeers() {
        peers.values.forEach { it.getJob().join() }
    }

    fun stopAllPeers() {
        peers.values.forEach { it.stop() }
        supervisorJob.cancel()
    }
}