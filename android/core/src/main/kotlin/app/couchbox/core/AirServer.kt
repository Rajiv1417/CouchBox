package app.couchbox.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketAddress

/** Where the TV's cursor service carries out what a phone asks for. Called on the network thread. */
interface AirSink {
    fun move(dx: Int, dy: Int)
    fun scroll(steps: Int)
    fun key(key: Int)
    fun text(text: String) {}
    fun voice(text: String) = text(text)
}

/**
 * The TV end of the Wi-Fi Magic Remote: answers DISCOVER, checks the room code in HELLO, then
 * passes MOVE, SCROLL and KEY from accepted phones to [sink]. Phones say HELLO about once a
 * second; one that goes quiet for [Air.TIMEOUT_MS] has to be accepted again.
 */
class AirServer(
    private val roomCode: () -> Int,
    private val tvName: String,
    private val sink: AirSink,
    private val port: Int = Air.PORT,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private class Phone(var lastSeenMs: Long, var lastEvent: Int = -1)

    private val phones = HashMap<SocketAddress, Phone>()
    private var seq = 0
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var running = false

    @Volatile var bindError: String? = null
        private set

    /** When an accepted phone last sent something (ms on [clock]), or 0. */
    @Volatile var lastInputMs = 0L
        private set

    fun start() {
        if (running) return
        running = true
        val t = Thread({ loop() }, "couchbox-air")
        t.isDaemon = true
        t.start()
    }

    fun stop() {
        running = false
        socket?.close()
    }

    private fun loop() {
        val listenPort = port   // inside apply {}, "port" would mean the socket's own (unconnected, -1) port
        val s = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(listenPort))
            }
        } catch (e: Exception) {
            bindError = e.message ?: e.javaClass.simpleName
            running = false
            return
        }
        bindError = null
        socket = s
        val buf = ByteArray(1500)
        while (running) {
            try {
                val pkt = DatagramPacket(buf, buf.size)
                s.receive(pkt)
                val reply = handle(buf, pkt.length, pkt.socketAddress) ?: continue
                s.send(DatagramPacket(reply, reply.size, pkt.socketAddress))
            } catch (e: Exception) {
                if (!running) break
            }
        }
        s.close()
    }

    /** Handles one packet from [from]; returns the reply to send back, if any. */
    @Synchronized
    fun handle(data: ByteArray, len: Int, from: SocketAddress): ByteArray? {
        if (len < 8 || data[0].toInt() != Proto.VERSION) return null
        val b = Air.reader(data, len)
        val type = data[1].toInt() and 0xFF
        val now = clock()
        phones.entries.removeAll { now - it.value.lastSeenMs > Air.TIMEOUT_MS }

        when (type) {
            Air.DISCOVER -> return Air.here(++seq, tvName)
            Air.HELLO -> {
                if (len < Air.HELLO_SIZE) return null
                val code = b.getInt(8)
                val time = b.getInt(12)
                if (code != roomCode()) {
                    phones.remove(from)
                    return Air.status(++seq, Air.RESULT_WRONG_CODE, time, tvName)
                }
                val p = phones[from]
                if (p == null) phones[from] = Phone(now) else p.lastSeenMs = now
                return Air.status(++seq, Air.RESULT_OK, time, tvName)
            }
        }

        val phone = phones[from] ?: return null
        phone.lastSeenMs = now
        when (type) {
            Air.MOVE -> {
                if (len < Air.MOVE_SIZE) return null
                lastInputMs = now
                sink.move(b.getShort(8).toInt(), b.getShort(10).toInt())
            }
            Air.SCROLL -> {
                if (len < Air.SCROLL_SIZE) return null
                lastInputMs = now
                sink.scroll(b.get(8).toInt())
            }
            Air.KEY -> {
                if (len < Air.KEY_SIZE) return null
                val event = b.getShort(9).toInt() and 0xFFFF
                if (event == phone.lastEvent) return null
                phone.lastEvent = event
                lastInputMs = now
                sink.key(b.get(8).toInt() and 0xFF)
            }
            Air.TEXT, Air.VOICE -> {
                if (len < Air.TEXT_HEAD) return null
                val event = b.getShort(8).toInt() and 0xFFFF
                val n = b.get(10).toInt() and 0xFF
                if (n > Air.TEXT_MAX || Air.TEXT_HEAD + n > len) return null
                if (event == phone.lastEvent) return null
                phone.lastEvent = event
                lastInputMs = now
                val str = String(data, Air.TEXT_HEAD, n, Charsets.UTF_8)
                if (type == Air.VOICE) sink.voice(str) else sink.text(str)
            }
        }
        return null
    }

    /** How many phones are accepted right now. */
    @Synchronized
    fun phoneCount(): Int {
        val now = clock()
        return phones.values.count { now - it.lastSeenMs <= Air.TIMEOUT_MS }
    }
}
