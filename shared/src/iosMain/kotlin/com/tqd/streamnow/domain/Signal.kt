package com.tqd.streamnow.domain

import kotlinx.serialization.json.JsonObject

actual interface Signal
{
    actual fun send(data: String)
    actual fun setOnListenData(onData: (String) -> Unit)
    actual fun setOnListenConnected(onConnected: () -> Unit)
    actual fun setOnListenClosed(onClosed: () -> Unit)
    actual fun setOnListenReady(onReady: (String) -> Unit)
    actual fun initConnection()
    actual fun emit(event: String, data: JsonObject)

}