package app.couchbox.core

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
    const val LAUNCH = 0x11
    const val HAPTIC = 0x30
    const val STATE = 0x31
    const val PING = 0x40
    const val PONG = 0x41

    const val MODE_GYRO_REMOTE = 0

    const val BTN_A = 1
    const val BTN_B = 2
    const val BTN_RECENTER = 4
    const val BTN_PAUSE = 8

    const val REJECT_WRONG_CODE = 1
    const val REJECT_FULL = 2

    const val HELLO_SIZE = 29
    const val WELCOME_SIZE = 10
    const val DISCOVER_SIZE = 8
    const val DISCOVER_REPLY_SIZE = 24
    const val REJECT_SIZE = 9
    const val REMOTE_SIZE = 56
    const val LAUNCH_SIZE = 10
    const val HAPTIC_SIZE = 11
    const val PING_SIZE = 12
    const val STATE_SIZE = 13

    /** STATE screen ids: what the TV is showing, so the phone can pick its layout. */
    const val SCREEN_LOBBY = 0
    const val SCREEN_MAZE = 1
    const val SCREEN_BALLOONS = 2
    /** A game from Neon Arcade's pages; STATE's value is the room's [PartyCode]. */
    const val SCREEN_PARTY = 3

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

    /** Reads a zero-padded UTF-8 name field. */
    fun readName(data: ByteArray, start: Int, len: Int, total: Int): String {
        val limit = minOf(start + len, total)
        var end = start
        while (end < limit && data[end] != 0.toByte()) end++
        return String(data, start, end - start, Charsets.UTF_8).trim()
    }

    /** Writes [name] as exactly [len] bytes of zero-padded UTF-8. */
    fun putName(b: ByteBuffer, name: String, len: Int) {
        b.put(name.toByteArray(Charsets.UTF_8).copyOf(len))
    }

    /** Milliseconds from a monotonic clock, as an unsigned 32-bit value stored in a Long. */
    fun clock32(): Long = (System.nanoTime() / 1_000_000L) and 0xFFFFFFFFL
}
