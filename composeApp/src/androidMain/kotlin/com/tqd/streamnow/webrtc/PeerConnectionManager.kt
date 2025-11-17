package com.tqd.streamnow.webrtc

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object  PeerConnectionManager {
    private val supervisorJob = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + supervisorJob)
    private val peers = ConcurrentHashMap<String, PeerConnectionClient>()

    suspend fun joinAllPeers() {
        peers.values.forEach { it.getJob().join() }
    }

    fun stopAllPeers() {
        peers.values.forEach { it.stop() }
        supervisorJob.cancel()
    }
    fun addPeer( peerId:String,peerConnectionClient: PeerConnectionClient) :String{
        //val peerId: String = UUID.randomUUID().toString()
        peers.putIfAbsent(peerId, peerConnectionClient)
        return peerId
    }

    fun getPeer(peerId: String): PeerConnectionClient? {
        return peers[peerId]
    }
}