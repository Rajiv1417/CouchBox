package app.couchbox.phone

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Byte layouts are documented in protocol/PROTOCOL.md. */
object Proto {
    const val PORT = 47800
    const val VERSION = 1

    const val HELLO = 0x01
    const val WELCOME = 0x02
    const val DISCOVER = 0x03
    const val DISCOVER_REPLY = 0x04
    const val REJECT = 0x05
    const val REMOTE = 0x10
    const val HAPTIC = 0x30
    const val STATE = 0x31
    const val PING = 0x40
    const val PONG = 0x41

    const val MODE_GYRO_REMOTE = 0

    const val BTN_A = 1
    const val BTN_B = 2
    const val BTN_RECENTER = 4
    const val BTN_PAUSE = 8

    /** A little-endian buffer of [size] bytes with the 8-byte header already written. */
    fun packet(type: Int, player: Int, seq: Int, size: Int): ByteBuffer {
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(VERSION.toByte())
        b.put(type.toByte())
        b.put(player.toByte())
        b.put(0.toByte())
        b.putInt(seq)
        return b
    }
}
