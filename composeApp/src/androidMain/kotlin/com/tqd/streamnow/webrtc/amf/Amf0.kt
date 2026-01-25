package com.tqd.streamnow.webrtc.amf

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Minimal AMF0 encoder for RTMP connect/createStream/publish. */
object Amf0 {

    private const val NUMBER: Byte = 0x00
    private const val BOOLEAN: Byte = 0x01
    private const val STRING: Byte = 0x02
    private const val OBJECT: Byte = 0x03
    private const val NULL: Byte = 0x05
    private const val OBJECT_END: Byte = 0x09

    fun string(v: String): ByteArray {
        val utf8 = v.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        out.write(STRING.toInt())
        out.writeU16(utf8.size)
        out.write(utf8)
        return out.toByteArray()
    }

    fun number(v: Double): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(NUMBER.toInt())
        val bb = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
        bb.putDouble(v)
        out.write(bb.array())
        return out.toByteArray()
    }

    fun bool(v: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(BOOLEAN.toInt())
        out.write(if (v) 0x01 else 0x00)
        return out.toByteArray()
    }

    fun nullValue(): ByteArray = byteArrayOf(NULL)

    /** Encodes AMF0 object with string keys and AMF0-encoded values (already prefixed with type marker). */
    fun obj(fields: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(OBJECT.toInt())
        for ((k, v) in fields) {
            val keyBytes = k.toByteArray(Charsets.UTF_8)
            out.writeU16(keyBytes.size)
            out.write(keyBytes)
            out.write(v)
        }
        // Object end marker: 0x00 0x00 0x09
        out.write(0x00)
        out.write(0x00)
        out.write(OBJECT_END.toInt())
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeU16(v: Int) {
        write((v ushr 8) and 0xFF)
        write(v and 0xFF)
    }
}
