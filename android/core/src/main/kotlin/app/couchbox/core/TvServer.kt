package app.couchbox.core

import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** What the TV screen needs to draw one player. Positions are -1..1, y down. */
data class PlayerView(
    val slot: Int,
    val name: String,
    val pingMedianMs: Int,
    val pingLastMs: Int,
    val pps: Int,
    val dropped: Long,
    val late: Long,
    val roll: Float,
    val pitch: Float,
    val gyro: Float,
    val ageMs: Long,
    val hasInput: Boolean,
    val x: Float,
    val y: Float,
    val rawX: Float,
    val rawY: Float,
    val pulse: Float,
    val paused: Boolean,
    val frozen: Boolean,
)

/** A phone asked for [gameId] (see [Game]); 0 means back to the home screen. */
data class LaunchRequest(val slot: Int, val gameId: Int)

/** A button going down on a phone; games read these with [TvServer.drainPresses]. */
data class ButtonPress(val slot: Int, val bit: Int)

internal class Player(val key: String, val address: InetAddress, val port: Int, val slot: Int) {
    var launchNonce = -1
    var name = ""
    var lastSeq = -1L
    var lastRxMs = 0L
    var pktWindow = 0
    var pps = 0
    var dropped = 0L
    var late = 0L
    val rtts = ArrayDeque<Int>()

    var hasInput = false
    var qx = 0f
    var qy = 0f
    var qz = 0f
    var qw = 1f
    var gx = 0f
    var gy = 0f
    var gz = 0f
    var buttons = 0

    var roll = 0f
    var pitch = 0f
    var neutralRoll = 0f
    var neutralPitch = 0f
    var needsCalibration = true
    val filtRoll = OneEuro()
    val filtPitch = OneEuro()

    var x = 0f
    var y = 0f
    var rawX = 0f
    var rawY = 0f
    var atEdge = false
    var pulse = 0f
    var paused = false
}

/**
 * The TV side of the game: listens for phones on UDP, keeps player state and turns
 * tilt into dot positions. Has no Android or drawing code, so it runs in tests too.
 *
 * Call [start] once, then [update] every frame, and draw from [snapshot].
 */
class TvServer(
    val roomCode: Int,
    val tvName: String = "CouchBox TV",
    private val port: Int = Proto.PORT,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : Closeable {

    companion object {
        const val MAX_PLAYERS = 4
        const val FREEZE_MS = 250L
        const val TIMEOUT_MS = 3_000L
        const val MAX_TILT_DEG = 30f
        const val DEAD_ZONE_DEG = 3f
    }

    private val lock = Any()
    private val players = LinkedHashMap<String, Player>()
    private val presses = ArrayList<ButtonPress>()
    private val launches = ArrayList<LaunchRequest>()
    private val seq = AtomicInteger(0)
    private var socket: DatagramSocket? = null
    private val sender = Executors.newSingleThreadExecutor { r -> Thread(r, "couchbox-tv-tx").apply { isDaemon = true } }
    @Volatile private var running = false
    private var secondTimer = 0f

    /** Why the UDP port could not be opened, or null when it is open. */
    var bindError: String? = null
        private set

    /** What the TV is showing (Proto.SCREEN_*); sent to phones in STATE. */
    @Volatile var screenId = Proto.SCREEN_LOBBY
        private set
    @Volatile private var stateScore = 0

    /** Toggled by the B button on any phone. */
    @Volatile var debugVisible = false

    /** Called once a second from [update], with the current players (used by the headless test). */
    var onSecond: ((List<PlayerView>) -> Unit)? = null

    fun start() {
        try {
            val s = DatagramSocket(null)
            s.reuseAddress = true
            s.broadcast = true
            s.bind(InetSocketAddress(port))
            socket = s
        } catch (e: Exception) {
            bindError = e.message ?: e.toString()
            return
        }
        running = true
        val rx = Thread({ receiveLoop() }, "couchbox-tv-rx")
        rx.isDaemon = true
        rx.start()
    }

    override fun close() {
        running = false
        sender.shutdownNow()
        socket?.close()
    }

    val playerCount: Int get() = synchronized(lock) { players.size }

    // ------------------------------------------------------------ frame update

    fun update(dtSec: Float) {
        val now = clockMs()
        var report: List<PlayerView>? = null
        synchronized(lock) {
            players.values.removeAll { now - it.lastRxMs > TIMEOUT_MS }
            secondTimer += dtSec
            val second = secondTimer >= 1f
            if (second) {
                secondTimer -= 1f
                for (p in players.values) {
                    p.pps = p.pktWindow
                    p.pktWindow = 0
                    sendPing(p)
                    sendState(p)
                }
            }
            for (p in players.values) updatePlayer(p, dtSec)
            if (second && onSecond != null) report = snapshotLocked(now)
        }
        report?.let { onSecond?.invoke(it) }
    }

    fun snapshot(): List<PlayerView> = synchronized(lock) { snapshotLocked(clockMs()) }

    /** Tells every phone what the TV shows now; also repeated once a second in [update]. */
    fun setScreen(id: Int, score: Int = 0) {
        val changed = id != screenId || score != stateScore
        screenId = id
        stateScore = score
        if (changed) synchronized(lock) { for (p in players.values) sendState(p) }
    }

    /** Makes every phone's current pose the new "level" on its next packet. */
    fun recalibrateAll() {
        synchronized(lock) { for (p in players.values) p.needsCalibration = true }
    }

    /** Button presses since the last call, oldest first. */
    fun drainPresses(): List<ButtonPress> = synchronized(lock) {
        val out = presses.toList()
        presses.clear()
        out
    }

    /** Games phones asked for since the last call, oldest first. */
    fun drainLaunches(): List<LaunchRequest> = synchronized(lock) {
        val out = launches.toList()
        launches.clear()
        out
    }

    /** Buzzes the phone in [slot], if that player is still connected. */
    fun haptic(slot: Int, durationMs: Int, strength: Int) {
        synchronized(lock) {
            players.values.firstOrNull { it.slot == slot }?.let { sendHaptic(it, durationMs, strength) }
        }
    }

    private fun snapshotLocked(now: Long): List<PlayerView> =
        players.values.sortedBy { it.slot }.map { p ->
            val sorted = p.rtts.sorted()
            PlayerView(
                slot = p.slot,
                name = p.name,
                pingMedianMs = if (sorted.isEmpty()) -1 else sorted[sorted.size / 2],
                pingLastMs = p.rtts.lastOrNull() ?: -1,
                pps = p.pps,
                dropped = p.dropped,
                late = p.late,
                roll = Tilt.deadZone(p.roll - p.neutralRoll, DEAD_ZONE_DEG),
                pitch = Tilt.deadZone(Tilt.wrap180(p.pitch - p.neutralPitch), DEAD_ZONE_DEG),
                gyro = sqrt(p.gx * p.gx + p.gy * p.gy + p.gz * p.gz),
                ageMs = now - p.lastRxMs,
                hasInput = p.hasInput,
                x = p.x,
                y = p.y,
                rawX = p.rawX,
                rawY = p.rawY,
                pulse = p.pulse,
                paused = p.paused,
                frozen = now - p.lastRxMs > FREEZE_MS,
            )
        }

    private fun updatePlayer(p: Player, dt: Float) {
        p.pulse = max(0f, p.pulse - dt * 3f)
        if (!p.hasInput || p.paused) return
        val relRoll = Tilt.deadZone(p.roll - p.neutralRoll, DEAD_ZONE_DEG)
        val relPitch = Tilt.deadZone(Tilt.wrap180(p.pitch - p.neutralPitch), DEAD_ZONE_DEG)
        p.rawX = (relRoll / MAX_TILT_DEG).coerceIn(-1f, 1f)
        p.rawY = (relPitch / MAX_TILT_DEG).coerceIn(-1f, 1f)
        p.x = (p.filtRoll.filter(relRoll, dt) / MAX_TILT_DEG).coerceIn(-1f, 1f)
        p.y = (p.filtPitch.filter(relPitch, dt) / MAX_TILT_DEG).coerceIn(-1f, 1f)
        val edge = abs(p.x) >= 1f || abs(p.y) >= 1f
        if (edge && !p.atEdge) sendHaptic(p, 40, 200)
        p.atEdge = edge
    }

    private fun calibrate(p: Player) {
        p.neutralRoll = p.roll
        p.neutralPitch = p.pitch
        p.needsCalibration = false
        p.filtRoll.reset()
        p.filtPitch.reset()
    }

    // ------------------------------------------------------------ receiving

    private fun receiveLoop() {
        val s = socket ?: return
        val buf = ByteArray(2048)
        while (running) {
            try {
                val pkt = DatagramPacket(buf, buf.size)
                s.receive(pkt)
                handle(pkt.data, pkt.length, pkt.address, pkt.port)
            } catch (e: Exception) {
                if (!running) break
            }
        }
    }

    private fun key(addr: InetAddress, port: Int) = "${addr.hostAddress}:$port"

    internal fun handle(data: ByteArray, length: Int, addr: InetAddress, port: Int) {
        if (length < 8) return
        val b = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        if (b.get(0).toInt() != Proto.VERSION) return
        val type = b.get(1).toInt() and 0xFF
        val pseq = b.getInt(4).toLong() and 0xFFFFFFFFL

        if (type == Proto.DISCOVER) {
            sendDiscoverReply(addr, port)
            return
        }
        if (type == Proto.HELLO) {
            handleHello(data, b, length, addr, port)
            return
        }
        synchronized(lock) {
            val p = players[key(addr, port)] ?: return
            val newest = trackSeq(p, pseq)
            p.lastRxMs = clockMs()
            p.pktWindow++
            when (type) {
                Proto.REMOTE -> if (newest) handleRemote(p, b, length)
                Proto.LAUNCH -> handleLaunch(p, b, length)
                Proto.PING -> sendPong(p, b, length)
                Proto.PONG -> handlePong(p, b, length)
            }
        }
    }

    private fun trackSeq(p: Player, pseq: Long): Boolean {
        if (p.lastSeq < 0) {
            p.lastSeq = pseq
            return true
        }
        if (pseq > p.lastSeq) {
            if (pseq > p.lastSeq + 1) p.dropped += pseq - p.lastSeq - 1
            p.lastSeq = pseq
            return true
        }
        p.late++
        return false
    }

    private fun handleHello(data: ByteArray, b: ByteBuffer, length: Int, addr: InetAddress, port: Int) {
        if (length < Proto.HELLO_SIZE) return
        if (b.getInt(8) != roomCode) {
            sendReject(addr, port, Proto.REJECT_WRONG_CODE)
            return
        }
        val key = key(addr, port)
        synchronized(lock) {
            var p = players[key]
            if (p == null) {
                val slot = freeSlot()
                if (slot < 0) {
                    sendReject(addr, port, Proto.REJECT_FULL)
                    return
                }
                p = Player(key, addr, port, slot)
                players[key] = p
            }
            val name = Proto.readName(data, 12, 16, length)
            p.name = name.ifBlank { "Phone ${p.slot + 1}" }
            p.lastRxMs = clockMs()
            sendWelcome(p)
            sendState(p)
        }
    }

    private fun freeSlot(): Int {
        val used = players.values.map { it.slot }.toSet()
        for (s in 0 until MAX_PLAYERS) if (s !in used) return s
        return -1
    }

    private fun handleRemote(p: Player, b: ByteBuffer, length: Int) {
        if (length < Proto.REMOTE_SIZE) return
        val qx = b.getFloat(8)
        val qy = b.getFloat(12)
        val qz = b.getFloat(16)
        val qw = b.getFloat(20)
        val n = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
        if (n.isNaN() || n < 0.7f) return
        p.qx = qx / n
        p.qy = qy / n
        p.qz = qz / n
        p.qw = qw / n
        p.gx = b.getFloat(24)
        p.gy = b.getFloat(28)
        p.gz = b.getFloat(32)
        val btn = b.getInt(36)
        val pressed = btn and p.buttons.inv()
        p.buttons = btn
        p.hasInput = true

        val a = Tilt.angles(p.qx, p.qy, p.qz, p.qw)
        p.roll = a[0]
        p.pitch = a[1]

        for (bit in intArrayOf(Proto.BTN_A, Proto.BTN_B, Proto.BTN_RECENTER, Proto.BTN_PAUSE)) {
            if ((pressed and bit) != 0 && presses.size < 64) presses += ButtonPress(p.slot, bit)
        }

        if (p.needsCalibration || (pressed and Proto.BTN_RECENTER) != 0) calibrate(p)
        if ((pressed and Proto.BTN_A) != 0) {
            p.pulse = 1f
            sendHaptic(p, 25, 160)
        }
        if ((pressed and Proto.BTN_B) != 0) debugVisible = !debugVisible
        if ((pressed and Proto.BTN_PAUSE) != 0) p.paused = !p.paused
    }

    /** Phones send each request a few times under one nonce, so a lost packet doesn't lose the tap. */
    private fun handleLaunch(p: Player, b: ByteBuffer, length: Int) {
        if (length < Proto.LAUNCH_SIZE) return
        val nonce = b.get(9).toInt() and 0xFF
        if (nonce == p.launchNonce) return
        p.launchNonce = nonce
        if (launches.size < 16) launches += LaunchRequest(p.slot, b.get(8).toInt() and 0xFF)
        sendHaptic(p, 25, 160)
    }

    private fun handlePong(p: Player, b: ByteBuffer, length: Int) {
        if (length < Proto.PING_SIZE) return
        val sent = b.getInt(8).toLong() and 0xFFFFFFFFL
        val rtt = (clockMs() and 0xFFFFFFFFL) - sent
        if (rtt in 0L..4_999L) {
            p.rtts.addLast(rtt.toInt())
            if (p.rtts.size > 10) p.rtts.removeFirst()
        }
    }

    // ------------------------------------------------------------ sending

    /**
     * Always sends from its own thread: [update] and [setScreen] run on Android's main thread, where
     * a network send throws, so STATE and PING never left the TV and phones missed games opening and closing.
     */
    private fun send(b: ByteBuffer, addr: InetAddress, port: Int) {
        val s = socket ?: return
        val bytes = b.array()
        try {
            sender.execute {
                try {
                    s.send(DatagramPacket(bytes, bytes.size, addr, port))
                } catch (e: Exception) {
                    // A failed send is replaced by the next one.
                }
            }
        } catch (e: RejectedExecutionException) {
            // Closed.
        }
    }

    private fun nextSeq() = seq.incrementAndGet()

    private fun sendDiscoverReply(addr: InetAddress, port: Int) {
        val b = Proto.packet(Proto.DISCOVER_REPLY, 0, nextSeq(), Proto.DISCOVER_REPLY_SIZE)
        Proto.putName(b, tvName, 16)
        send(b, addr, port)
    }

    private fun sendWelcome(p: Player) {
        val b = Proto.packet(Proto.WELCOME, p.slot, nextSeq(), Proto.WELCOME_SIZE)
        b.put(p.slot.toByte())
        b.put(p.slot.toByte())
        send(b, p.address, p.port)
    }

    private fun sendReject(addr: InetAddress, port: Int, reason: Int) {
        val b = Proto.packet(Proto.REJECT, 0, nextSeq(), Proto.REJECT_SIZE)
        b.put(reason.toByte())
        send(b, addr, port)
    }

    private fun sendPing(p: Player) {
        val b = Proto.packet(Proto.PING, p.slot, nextSeq(), Proto.PING_SIZE)
        b.putInt((clockMs() and 0xFFFFFFFFL).toInt())
        send(b, p.address, p.port)
    }

    private fun sendPong(p: Player, ping: ByteBuffer, length: Int) {
        if (length < Proto.PING_SIZE) return
        val b = Proto.packet(Proto.PONG, p.slot, nextSeq(), Proto.PING_SIZE)
        b.putInt(ping.getInt(8))
        send(b, p.address, p.port)
    }

    private fun sendState(p: Player) {
        val b = Proto.packet(Proto.STATE, p.slot, nextSeq(), Proto.STATE_SIZE)
        b.put(screenId.toByte())
        b.putInt(stateScore)
        send(b, p.address, p.port)
    }

    private fun sendHaptic(p: Player, durationMs: Int, strength: Int) {
        val b = Proto.packet(Proto.HAPTIC, p.slot, nextSeq(), Proto.HAPTIC_SIZE)
        b.putShort(durationMs.toShort())
        b.put(strength.toByte())
        send(b, p.address, p.port)
    }
}

object Net {
    /** The TV's own IPv4 address on the home network, for showing on screen. */
    fun localIPv4(): String {
        var fallback: String? = null
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "unknown"
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses) {
                    if (addr !is Inet4Address || addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                    val text = addr.hostAddress ?: continue
                    if (addr.isSiteLocalAddress) return text
                    if (fallback == null) fallback = text
                }
            }
        } catch (e: Exception) {
            // Fall through.
        }
        return fallback ?: "unknown"
    }
}
