package app.couchbox.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirServerTest {
    private class FakeSink : AirSink {
        val log = mutableListOf<String>()
        override fun move(dx: Int, dy: Int) { log.add("move $dx $dy") }
        override fun scroll(steps: Int) { log.add("scroll $steps") }
        override fun key(key: Int) { log.add("key $key") }
        override fun text(text: String) { log.add("text $text") }
        override fun voice(text: String) { log.add("voice $text") }
        override fun pad(buttons: Int, hat: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
            log.add("pad $buttons $hat $lx $ly $rx $ry")
        }
    }

    private var now = 1_000L
    private val sink = FakeSink()
    private val server = AirServer(roomCode = { 4321 }, tvName = "Test TV", sink = sink, clock = { now })
    private val phone = InetSocketAddress("192.168.1.20", 50_000)
    private val stranger = InetSocketAddress("192.168.1.30", 50_000)

    private fun send(bytes: ByteArray, from: InetSocketAddress = phone) = server.handle(bytes, bytes.size, from)

    @Test
    fun discoverAnswersWithName() {
        val reply = assertNotNull(send(Air.discover(1)))
        assertEquals(Air.HERE, reply[1].toInt())
        assertEquals("Test TV", Proto.readName(reply, 8, 16, reply.size))
    }

    @Test
    fun inputBeforeHelloIsIgnored() {
        assertNull(send(Air.move(1, 10, 10)))
        send(Air.key(2, Air.KEY_HOME, 7))
        assertTrue(sink.log.isEmpty())
    }

    @Test
    fun wrongCodeIsRefused() {
        val reply = assertNotNull(send(Air.hello(1, 1111, 55)))
        assertEquals(Air.STATUS, reply[1].toInt())
        assertEquals(Air.RESULT_WRONG_CODE, reply[8].toInt())
        send(Air.move(2, 5, 5))
        assertTrue(sink.log.isEmpty())
        assertEquals(0, server.phoneCount())
    }

    @Test
    fun acceptedPhoneMovesScrollsAndPresses() {
        val reply = assertNotNull(send(Air.hello(1, 4321, 987_654)))
        assertEquals(Air.RESULT_OK, reply[8].toInt())
        assertEquals(987_654, Air.reader(reply, reply.size).getInt(9))
        send(Air.move(2, -12, 30))
        send(Air.scroll(3, -2))
        send(Air.key(4, Air.KEY_BACK, 9))
        assertEquals(listOf("move -12 30", "scroll -2", "key ${Air.KEY_BACK}"), sink.log)
        assertEquals(1, server.phoneCount())
        // Someone else on the Wi-Fi can't steer the TV without the code.
        send(Air.move(5, 100, 100), stranger)
        assertEquals(3, sink.log.size)
    }

    @Test
    fun repeatedKeyCopiesActOnce() {
        send(Air.hello(1, 4321, 0))
        repeat(3) { send(Air.key(2 + it, Air.KEY_CLICK, 300)) }
        assertEquals(listOf("key ${Air.KEY_CLICK}"), sink.log)
        repeat(3) { send(Air.key(5 + it, Air.KEY_CLICK, 301)) }
        assertEquals(2, sink.log.size)
    }

    @Test
    fun textArrivesOnceEvenInHindi() {
        send(Air.hello(1, 4321, 0))
        repeat(3) { send(Air.text(2 + it, 500, "namaste नमस्ते")) }
        assertEquals(listOf("text namaste नमस्ते"), sink.log)
    }

    @Test
    fun voiceIsKeptApartFromTyping() {
        send(Air.hello(1, 4321, 0))
        repeat(3) { send(Air.voice(2 + it, 600, "kids songs")) }
        assertEquals(listOf("voice kids songs"), sink.log)
    }

    @Test
    fun padSnapshotAndTimeoutRelease() {
        send(Air.hello(1, 4321, 0))
        val btns = Air.BTN_CROSS or Air.BTN_R1
        send(Air.pad(2, btns, 2, -100, 50, 0, 0))
        assertEquals(listOf("pad $btns 2 -100 50 0 0"), sink.log)
        now += Air.TIMEOUT_MS + 1
        send(Air.discover(3)) // triggers expiry sweep
        assertEquals(listOf("pad $btns 2 -100 50 0 0", "pad 0 -1 0 0 0 0"), sink.log)
    }

    @Test
    fun quietPhoneMustSayHelloAgain() {
        send(Air.hello(1, 4321, 0))
        now += Air.TIMEOUT_MS + 1
        send(Air.move(2, 3, 3))
        assertTrue(sink.log.isEmpty())
        send(Air.hello(3, 4321, 0))
        send(Air.move(4, 3, 3))
        assertEquals(listOf("move 3 3"), sink.log)
    }

    @Test
    fun worksOverRealSockets() {
        val realSink = FakeSink()
        val real = AirServer(roomCode = { 4321 }, tvName = "Socket TV", sink = realSink, port = 47_902)
        real.start()
        val s = DatagramSocket()
        try {
            s.soTimeout = 500
            val tv = InetAddress.getByName("127.0.0.1")
            var status: ByteArray? = null
            // The server thread may still be binding; retry the HELLO briefly.
            for (attempt in 0 until 10) {
                val hello = Air.hello(1, 4321, 42)
                s.send(DatagramPacket(hello, hello.size, tv, 47_902))
                val buf = ByteArray(64)
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    s.receive(pkt)
                    status = buf.copyOf(pkt.length)
                    break
                } catch (e: java.net.SocketTimeoutException) {
                    // try again
                }
            }
            assertNull(real.bindError)
            val reply = assertNotNull(status)
            assertEquals(Air.RESULT_OK, reply[8].toInt())
            val move = Air.move(2, 7, -7)
            s.send(DatagramPacket(move, move.size, tv, 47_902))
            val deadline = System.currentTimeMillis() + 1_000
            while (realSink.log.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
            assertEquals(listOf("move 7 -7"), realSink.log.toList())
        } finally {
            s.close()
            real.stop()
        }
    }
}
