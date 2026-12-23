package app.couchbox.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TvServerTest {
    private val port = 47_901
    private val code = 1234
    private lateinit var server: TvServer
    private lateinit var phone: DatagramSocket
    private val localhost = InetAddress.getByName("127.0.0.1")
    private var seq = 0

    @BeforeTest
    fun setUp() {
        server = TvServer(roomCode = code, tvName = "Test TV", port = port)
        server.start()
        assertEquals(null, server.bindError)
        phone = DatagramSocket()
        phone.soTimeout = 200
    }

    @AfterTest
    fun tearDown() {
        phone.close()
        server.close()
    }

    private fun send(type: Int, size: Int, fill: (ByteBuffer) -> Unit = {}) {
        val b = Proto.packet(type, 0, ++seq, size)
        fill(b)
        val bytes = b.array()
        phone.send(DatagramPacket(bytes, bytes.size, localhost, port))
    }

    private fun waitFor(type: Int, timeoutMs: Long = 2_000, resend: (() -> Unit)? = null): ByteBuffer? {
        val end = System.currentTimeMillis() + timeoutMs
        var lastSend = 0L
        val buf = ByteArray(2048)
        while (System.currentTimeMillis() < end) {
            if (resend != null && System.currentTimeMillis() - lastSend > 250) {
                resend()
                lastSend = System.currentTimeMillis()
            }
            try {
                val pkt = DatagramPacket(buf, buf.size)
                phone.receive(pkt)
                if (pkt.length >= 8 && buf[1].toInt() == type) {
                    return ByteBuffer.wrap(buf.copyOf(pkt.length)).order(ByteOrder.LITTLE_ENDIAN)
                }
            } catch (e: SocketTimeoutException) {
                // keep waiting
            }
        }
        return null
    }

    private fun hello(roomCode: Int) = send(Proto.HELLO, Proto.HELLO_SIZE) {
        it.putInt(roomCode)
        Proto.putName(it, "Test phone", 16)
        it.put(Proto.MODE_GYRO_REMOTE.toByte())
    }

    private fun remote(q: FloatArray, buttons: Int = 0) = send(Proto.REMOTE, Proto.REMOTE_SIZE) {
        for (v in q) it.putFloat(v)
        repeat(3) { _ -> it.putFloat(0f) }
        it.putInt(buttons)
        repeat(4) { _ -> it.putFloat(0f) }
    }

    @Test
    fun discoverIsAnswered() {
        val r = waitFor(Proto.DISCOVER_REPLY) { send(Proto.DISCOVER, Proto.DISCOVER_SIZE) }
        assertNotNull(r)
        assertEquals("Test TV", Proto.readName(r.array(), 8, 16, r.capacity()))
    }

    @Test
    fun wrongCodeIsRejectedRightCodeIsWelcomed() {
        val reject = waitFor(Proto.REJECT) { hello(code + 1) }
        assertNotNull(reject)
        assertEquals(Proto.REJECT_WRONG_CODE, reject.get(8).toInt())

        val welcome = waitFor(Proto.WELCOME) { hello(code) }
        assertNotNull(welcome)
        assertEquals(0, welcome.get(8).toInt())
        assertEquals(1, server.playerCount)
    }

    @Test
    fun tiltRightMovesDotRightAndPingWorks() {
        assertNotNull(waitFor(Proto.WELCOME) { hello(code) })
        val s = (Math.sqrt(0.5)).toFloat()
        val upright = floatArrayOf(s, 0f, 0f, s)
        repeat(10) {
            remote(upright)
            Thread.sleep(10)
        }
        // Upright rotated -20 degrees about the screen z axis: right edge down.
        val h = Math.toRadians(-10.0)
        val qz = floatArrayOf(0f, 0f, Math.sin(h).toFloat(), Math.cos(h).toFloat())
        val tilted = floatArrayOf(
            s * qz[0] + s * qz[3],
            s * qz[1] - s * qz[2],
            s * qz[2] + s * qz[1],
            s * qz[3] - s * qz[0],
        )
        repeat(30) {
            remote(tilted)
            Thread.sleep(10)
            server.update(0.016f)
        }
        val p = server.snapshot().single()
        assertTrue(p.roll > 15f && p.roll < 19f, "roll was ${p.roll}")
        assertTrue(p.x > 0.3f, "dot x was ${p.x}")

        val haptic = waitFor(Proto.HAPTIC) { remote(tilted, Proto.BTN_A) }
        assertNotNull(haptic)

        val pong = waitFor(Proto.PONG) { send(Proto.PING, Proto.PING_SIZE) { it.putInt(98765) } }
        assertNotNull(pong)
        assertEquals(98765, pong.getInt(8))
    }

    @Test
    fun launchRequestArrivesOnceAndPartyCodeRoundTrips() {
        assertNotNull(waitFor(Proto.WELCOME) {
            send(Proto.HELLO, Proto.HELLO_SIZE) {
                it.putInt(code)
                Proto.putName(it, "Launcher", 16)
            }
        })
        repeat(3) {
            send(Proto.LAUNCH, Proto.LAUNCH_SIZE) {
                it.put(Game.LUDO.id.toByte())
                it.put(7)
            }
        }
        send(Proto.LAUNCH, Proto.LAUNCH_SIZE) {
            it.put(Game.HOME.toByte())
            it.put(8)
        }
        val got = ArrayList<LaunchRequest>()
        val end = System.currentTimeMillis() + 2_000
        while (got.size < 2 && System.currentTimeMillis() < end) {
            got += server.drainLaunches()
            Thread.sleep(20)
        }
        assertEquals(listOf(Game.LUDO.id, Game.HOME), got.map { it.gameId })

        val room = PartyCode.new()
        assertEquals(room, PartyCode.unpack(PartyCode.pack(room)))
        assertEquals(null, PartyCode.unpack(12))
        assertEquals(Game.values().size, Game.values().map { it.id }.toSet().size)
    }
}
