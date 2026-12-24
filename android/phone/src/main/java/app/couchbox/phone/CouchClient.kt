package app.couchbox.phone

import android.content.Context
import app.couchbox.core.Game
import app.couchbox.core.PartyCode
import app.couchbox.core.Proto
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class FoundTv(val name: String, val address: String)

enum class LinkState { IDLE, CONNECTING, CONNECTED, LOST }

/**
 * UDP link to the CouchBox TV app: discovery, join, REMOTE packets at ~60 Hz, ping.
 * Network work runs on background threads; UI state changes are posted to the main thread.
 */
class CouchClient(context: Context, private val motion: MotionInput) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val socket = DatagramSocket().apply { broadcast = true }
    private val seq = AtomicInteger(0)
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    @Volatile private var running = true
    @Volatile private var tvAddress: InetAddress? = null
    @Volatile private var roomCode = 0
    @Volatile private var slot = 0
    @Volatile private var connected = false
    @Volatile private var lastRxMs = 0L
    @Volatile private var helloDeadline = 0L
    @Volatile private var buttons = 0
    private var lastHelloMs = 0L
    private var lastPingMs = 0L

    // UI state, written on the main thread only.
    var state by mutableStateOf(LinkState.IDLE)
        private set
    var statusText by mutableStateOf("")
        private set
    var playerSlot by mutableIntStateOf(0)
        private set
    var pingMs by mutableIntStateOf(-1)
        private set
    /** What the TV is showing (Proto.SCREEN_*), from STATE; picks the controller layout. */
    var screenId by mutableIntStateOf(Proto.SCREEN_LOBBY)
        private set
    /** The party room's four letters while the TV shows a game from Neon Arcade's pages. */
    var partyCode by mutableStateOf<String?>(null)
        private set
    /** The game just asked for, until the TV opens it (or doesn't, after a few seconds). */
    var opening by mutableStateOf<Game?>(null)
        private set
    val found = mutableStateListOf<FoundTv>()

    /** How the TV lists this phone; the phone's model until the person has given a name. */
    @Volatile var playerName: String = ""

    @Volatile private var launchId = 0
    @Volatile private var launchNonce = SystemClock.elapsedRealtime().toInt() and 0xFF
    @Volatile private var launchLeft = 0
    private var lastLaunchMs = 0L

    private val receiver = Thread {
        val buf = ByteArray(1500)
        while (running) {
            try {
                val pkt = DatagramPacket(buf, buf.size)
                socket.receive(pkt)
                handle(pkt)
            } catch (e: Exception) {
                if (!running) break
            }
        }
    }

    init {
        receiver.isDaemon = true
        receiver.name = "couchbox-rx"
        receiver.start()
        scheduler.scheduleAtFixedRate({ tick() }, 0, 16_667, TimeUnit.MICROSECONDS)
    }

    // ------------------------------------------------------------ public API (main thread)

    @Volatile private var discovering = false
    /** True while looking for TVs, for the home screen. */
    var searching by mutableStateOf(false)
        private set

    /**
     * Looks for TVs two ways: a broadcast, and a DISCOVER sent to every address in the
     * phone's own /24. Many home routers drop broadcasts between Wi-Fi devices, but they
     * always pass ordinary packets, so the sweep finds the TV even when broadcast fails.
     */
    fun discover() {
        if (discovering) return
        discovering = true
        searching = true
        found.clear()
        statusText = "TV dhoondh rahe hain..."
        Thread {
            try {
                val broadcast = Lan.broadcastAddresses()
                val sweep = Lan.subnetHosts()
                repeat(2) { round ->
                    for (addr in broadcast) sendDiscover(addr)
                    sweep.forEachIndexed { i, addr ->
                        sendDiscover(addr)
                        if (i % 32 == 31) Thread.sleep(3)
                    }
                    if (round == 0) Thread.sleep(400)
                }
                Thread.sleep(1_000)
            } finally {
                discovering = false
                main.post {
                    searching = false
                    statusText = if (found.isEmpty()) {
                        "TV nahi mila. TV par CouchBox kholo, ya wahan likha address daalo."
                    } else {
                        ""
                    }
                }
            }
        }.start()
    }

    private fun sendDiscover(addr: InetAddress) {
        try {
            send(Proto.packet(Proto.DISCOVER, 0, seq.incrementAndGet(), Proto.DISCOVER_SIZE), addr)
        } catch (e: Exception) {
            // Some addresses or interfaces refuse; the rest may still work.
        }
    }

    /** Counts games the TV opened from its home screen while this phone was linked. */
    var gamesOpened by mutableIntStateOf(0)
        private set
    /** The last screen the TV told us about on this link; null before the first STATE. */
    @Volatile private var lastScreen: Int? = null
    /** Joining behind Magic Remote: no messages when the TV app isn't open. */
    @Volatile private var quiet = false
    /** The code the TV said no to (wrong, or full), so [join] doesn't keep asking with it. */
    @Volatile private var refusedCode: Int? = null

    /** Magic Remote was opened again: worth one more try. */
    fun forgetRefusal() {
        refusedCode = null
    }
    /** Linked, or trying to be. */
    val busy: Boolean get() = tvAddress != null || state == LinkState.CONNECTING

    /** Joins the TV's games without showing anything, for while Magic Remote is open. */
    fun join(address: String, code: Int) {
        if (busy || refusedCode == code) return
        connect(address, code, quietly = true)
    }

    fun connect(address: String, code: Int, quietly: Boolean = false) {
        quiet = quietly
        if (!quietly) {
            state = LinkState.CONNECTING
            statusText = ""
        }
        Thread {
            try {
                val addr = InetAddress.getByName(address.trim())
                roomCode = code
                connected = false
                lastHelloMs = 0L
                helloDeadline = SystemClock.elapsedRealtime() + 5_000
                tvAddress = addr
            } catch (e: Exception) {
                main.post {
                    state = LinkState.IDLE
                    statusText = "TV ka address sahi nahi lag raha."
                }
            }
        }.start()
    }

    fun disconnect() {
        tvAddress = null
        connected = false
        state = LinkState.IDLE
        statusText = ""
        pingMs = -1
        screenId = Proto.SCREEN_LOBBY
        partyCode = null
        opening = null
    }

    /** When this phone last asked to go home; games still named in STATE just after are old news. */
    @Volatile private var leftAt = 0L

    /** Asks the TV to open [game], or to go back to its home screen when null. */
    fun launch(game: Game?) {
        launchId = game?.id ?: Game.HOME
        launchNonce = (launchNonce + 1) and 0xFF
        launchLeft = 4
        vibrate(12, 90)
        opening = game
        if (game == null) {
            // Leave at once, whatever happens to the packets; the TV's next STATE has the last word.
            leftAt = SystemClock.elapsedRealtime()
            screenId = Proto.SCREEN_LOBBY
            partyCode = null
        } else {
            leftAt = 0L
        }
        if (game != null) main.postDelayed({ if (opening == game) opening = null }, 5_000)
    }

    fun press(bit: Int) {
        synchronized(this) { buttons = buttons or bit }
        vibrate(12, 90)
    }

    fun release(bit: Int) {
        synchronized(this) { buttons = buttons and bit.inv() }
    }

    fun close() {
        running = false
        scheduler.shutdownNow()
        socket.close()
    }

    // ------------------------------------------------------------ sending (scheduler thread)

    private fun tick() {
        try {
            val tv = tvAddress ?: return
            val now = SystemClock.elapsedRealtime()
            if (!connected) {
                if (now > helloDeadline) {
                    tvAddress = null
                    if (!quiet) main.post {
                        state = LinkState.IDLE
                        statusText = "TV se jawab nahi aaya. Dono same Wi-Fi par hain na?"
                    }
                    return
                }
                if (now - lastHelloMs >= 250) {
                    sendHello(tv)
                    lastHelloMs = now
                }
                return
            }
            if (now - lastRxMs > 3_000) {
                connected = false
                tvAddress = null
                main.post {
                    state = LinkState.LOST
                    statusText = "TV se connection toot gaya. Dobara jodo."
                    pingMs = -1
                    screenId = Proto.SCREEN_LOBBY
                    partyCode = null
                    opening = null
                }
                return
            }
            sendRemote(tv)
            if (launchLeft > 0 && now - lastLaunchMs >= 80) {
                launchLeft--
                lastLaunchMs = now
                val b = Proto.packet(Proto.LAUNCH, slot, seq.incrementAndGet(), Proto.LAUNCH_SIZE)
                b.put(launchId.toByte())
                b.put(launchNonce.toByte())
                send(b, tv)
            }
            if (now - lastPingMs >= 1_000) {
                sendPing(tv)
                lastPingMs = now
            }
        } catch (e: Exception) {
            // Keep ticking; a single failed send must not stop the controller.
        }
    }

    private fun send(buf: ByteBuffer, to: InetAddress) {
        val bytes = buf.array()
        socket.send(DatagramPacket(bytes, bytes.size, to, Proto.PORT))
    }

    private fun sendHello(tv: InetAddress) {
        val b = Proto.packet(Proto.HELLO, 0, seq.incrementAndGet(), 29)
        b.putInt(roomCode)
        Proto.putName(b, deviceName(), 16)
        b.put(Proto.MODE_GYRO_REMOTE.toByte())
        send(b, tv)
    }

    private fun sendRemote(tv: InetAddress) {
        val q = motion.quaternion()
        val g = motion.gyro()
        val b = Proto.packet(Proto.REMOTE, slot, seq.incrementAndGet(), 56)
        b.putFloat(q[0]); b.putFloat(q[1]); b.putFloat(q[2]); b.putFloat(q[3])
        b.putFloat(g[0]); b.putFloat(g[1]); b.putFloat(g[2])
        b.putInt(buttons)
        repeat(4) { b.putFloat(0f) }
        send(b, tv)
    }

    private fun sendPing(tv: InetAddress) {
        val b = Proto.packet(Proto.PING, slot, seq.incrementAndGet(), 12)
        b.putInt((SystemClock.elapsedRealtime() and 0xFFFFFFFFL).toInt())
        send(b, tv)
    }

    // ------------------------------------------------------------ receiving (receiver thread)

    private fun handle(pkt: DatagramPacket) {
        if (pkt.length < 8) return
        val data = pkt.data
        val b = ByteBuffer.wrap(data, 0, pkt.length).order(ByteOrder.LITTLE_ENDIAN)
        if (b.get(0).toInt() != Proto.VERSION) return
        val type = b.get(1).toInt() and 0xFF
        val fromTv = pkt.address == tvAddress
        if (fromTv) lastRxMs = SystemClock.elapsedRealtime()

        when (type) {
            Proto.DISCOVER_REPLY -> {
                val name = Proto.readName(data, 8, 16, pkt.length).ifBlank { "CouchBox TV" }
                val addr = pkt.address.hostAddress ?: return
                main.post { if (found.none { it.address == addr }) found.add(FoundTv(name, addr)) }
            }
            Proto.WELCOME -> {
                if (!fromTv || pkt.length < 10) return
                slot = b.get(8).toInt() and 0xFF
                if (!connected) lastScreen = null
                connected = true
                lastPingMs = 0L
                val s = slot
                main.post {
                    playerSlot = s
                    state = LinkState.CONNECTED
                    statusText = ""
                }
            }
            Proto.REJECT -> {
                if (!fromTv) return
                val reason = if (pkt.length >= 9) b.get(8).toInt() else 0
                tvAddress = null
                connected = false
                refusedCode = roomCode
                main.post {
                    state = LinkState.IDLE
                    statusText = when (reason) {
                        1 -> "Code galat hai. TV par dekh kar daalo."
                        2 -> "TV par pehle se 4 phone jude hain."
                        else -> "TV ne mana kar diya. Dobara koshish karo."
                    }
                }
            }
            Proto.PING -> {
                if (!fromTv || pkt.length < 12) return
                val reply = Proto.packet(Proto.PONG, slot, seq.incrementAndGet(), 12)
                reply.putInt(b.getInt(8))
                send(reply, pkt.address)
            }
            Proto.PONG -> {
                if (!fromTv || pkt.length < 12) return
                val sent = b.getInt(8).toLong() and 0xFFFFFFFFL
                val now = SystemClock.elapsedRealtime() and 0xFFFFFFFFL
                val rtt = now - sent
                if (rtt in 0L..4_999L) main.post { pingMs = rtt.toInt() }
            }
            Proto.STATE -> {
                if (!fromTv || pkt.length < Proto.STATE_SIZE) return
                val id = b.get(8).toInt() and 0xFF
                val room = if (id == Proto.SCREEN_PARTY) PartyCode.unpack(b.getInt(9)) else null
                val opened = lastScreen == Proto.SCREEN_LOBBY && id != Proto.SCREEN_LOBBY
                lastScreen = id
                if (id != Proto.SCREEN_LOBBY && !opened && SystemClock.elapsedRealtime() - leftAt < 2_000) return
                main.post {
                    if (id != screenId) opening = null
                    partyCode = room
                    screenId = id
                    if (opened) gamesOpened++
                }
            }
            Proto.HAPTIC -> {
                if (!fromTv || pkt.length < 11) return
                val duration = b.getShort(8).toInt() and 0xFFFF
                val strength = b.get(10).toInt() and 0xFF
                vibrate(duration, strength)
            }
        }
    }

    // ------------------------------------------------------------ helpers

    private fun vibrate(ms: Int, strength: Int) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        try {
            v.vibrate(VibrationEffect.createOneShot(ms.coerceIn(1, 1000).toLong(), strength.coerceIn(1, 255)))
        } catch (e: Exception) {
            // Vibration is a nice-to-have.
        }
    }

    private fun deviceName(): String = playerName.ifBlank { "${Build.MANUFACTURER} ${Build.MODEL}".trim() }.take(16)
}
