package app.couchbox.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wi-Fi Magic Remote messages (UDP port 47801), between the phone's Magic Remote screen and the
 * CouchBox cursor service on the TV. Same 8-byte header as [Proto]; layouts in protocol/PROTOCOL.md.
 */
object Air {
    const val PORT = 47801

    const val DISCOVER = 0x50
    const val HERE = 0x51
    const val HELLO = 0x52
    const val STATUS = 0x53
    const val MOVE = 0x54
    const val SCROLL = 0x55
    const val KEY = 0x56
    const val TEXT = 0x57
    const val VOICE = 0x58

    const val DISCOVER_SIZE = 8
    const val HERE_SIZE = 24
    const val HELLO_SIZE = 16
    const val STATUS_SIZE = 29
    const val MOVE_SIZE = 12
    const val SCROLL_SIZE = 9
    const val KEY_SIZE = 11
    /** TEXT is 11 bytes of header + fields, then up to [TEXT_MAX] bytes of UTF-8. */
    const val TEXT_HEAD = 11
    const val TEXT_MAX = 120

    const val RESULT_OK = 0
    const val RESULT_WRONG_CODE = 1

    const val KEY_CLICK = 1
    const val KEY_BACK = 2
    const val KEY_HOME = 3
    const val KEY_UP = 4
    const val KEY_DOWN = 5
    const val KEY_LEFT = 6
    const val KEY_RIGHT = 7
    const val KEY_OK = 8
    const val KEY_VOL_UP = 9
    const val KEY_VOL_DOWN = 10
    const val KEY_MUTE = 11
    const val KEY_PLAY_PAUSE = 12
    const val KEY_BACKSPACE = 13
    const val KEY_ENTER = 14
    const val KEY_POWER = 15

    /** A phone that sends nothing (not even HELLO) for this long has to say HELLO again. */
    const val TIMEOUT_MS = 5_000L

    fun discover(seq: Int): ByteArray = Proto.packet(DISCOVER, 0, seq, DISCOVER_SIZE).array()

    fun here(seq: Int, name: String): ByteArray {
        val b = Proto.packet(HERE, 0, seq, HERE_SIZE)
        Proto.putName(b, name, 16)
        return b.array()
    }

    fun hello(seq: Int, code: Int, time: Int): ByteArray {
        val b = Proto.packet(HELLO, 0, seq, HELLO_SIZE)
        b.putInt(code)
        b.putInt(time)
        return b.array()
    }

    fun status(seq: Int, result: Int, time: Int, name: String): ByteArray {
        val b = Proto.packet(STATUS, 0, seq, STATUS_SIZE)
        b.put(result.toByte())
        b.putInt(time)
        Proto.putName(b, name, 16)
        return b.array()
    }

    /** Pointer movement in counts; one count is about one pixel on a 1920-wide screen. */
    fun move(seq: Int, dx: Int, dy: Int): ByteArray {
        val b = Proto.packet(MOVE, 0, seq, MOVE_SIZE)
        b.putShort(dx.coerceIn(-32767, 32767).toShort())
        b.putShort(dy.coerceIn(-32767, 32767).toShort())
        return b.array()
    }

    /** Wheel steps; positive scrolls up, like a mouse wheel. */
    fun scroll(seq: Int, steps: Int): ByteArray {
        val b = Proto.packet(SCROLL, 0, seq, SCROLL_SIZE)
        b.put(steps.coerceIn(-127, 127).toByte())
        return b.array()
    }

    /** A key press. The phone sends each one a few times with the same [event]; the TV acts once. */
    fun key(seq: Int, key: Int, event: Int): ByteArray {
        val b = Proto.packet(KEY, 0, seq, KEY_SIZE)
        b.put(key.toByte())
        b.putShort(event.toShort())
        return b.array()
    }

    /** Text to type into the TV's focused text box; sent 3 times with one [event], like KEY. */
    /** Spoken words: typed into a focused text box, or else used to search on the TV. Same layout as TEXT. */
    fun voice(seq: Int, event: Int, text: String): ByteArray = text(seq, event, text).also { it[1] = VOICE.toByte() }

    fun text(seq: Int, event: Int, text: String): ByteArray {
        var bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > TEXT_MAX) bytes = String(bytes, 0, TEXT_MAX, Charsets.UTF_8).toByteArray(Charsets.UTF_8).let { if (it.size > TEXT_MAX) it.copyOf(TEXT_MAX) else it }
        val b = Proto.packet(TEXT, 0, seq, TEXT_HEAD + bytes.size)
        b.putShort(event.toShort())
        b.put(bytes.size.toByte())
        b.put(bytes)
        return b.array()
    }

    fun reader(data: ByteArray, len: Int): ByteBuffer = ByteBuffer.wrap(data, 0, len).order(ByteOrder.LITTLE_ENDIAN)
}
