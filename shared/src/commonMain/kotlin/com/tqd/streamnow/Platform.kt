package com.tqd.streamnow

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform