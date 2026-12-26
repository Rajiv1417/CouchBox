package app.couchbox.phone.magic

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.couchbox.core.Air
import app.couchbox.core.Proto
import app.couchbox.phone.Lan
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * The Wi-Fi way to steer the TV: talks to the CouchBox cursor service on the TV (UDP 47801).
 * Finds the TV by itself (last address first, then a broadcast and a sweep of the phone's /24),
 * says HELLO with the room code once a second, and sends pointer moves, scrolls and keys.
 *
 * Compose reads the state fields; they are only written on the main thread.
 */
class WifiRemote(context: Context) : RemoteLink {

    enum class Status { OFF, SEARCHING, CONNECTED, WRONG_CODE }

    private val prefs = context.applicationContext.getSharedPreferences("couchbox", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val seq = AtomicInteger(0)
    private val event = AtomicInteger(Random.nextInt(0, 65536))

    var status by mutableStateOf(Status.OFF)
        private set
    var tvName by mutableStateOf<String?>(null)
        private set
    var pingMs by mutableIntStateOf(-1)
        private set

    /** Called on the main thread when a working Wi-Fi link goes away. */
    var onLost: (() -> Unit)? = null

    /** True while the TV answers; read from the pointer thread. */
    @Volatile var connected = false
        private set

    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var target: InetAddress? = null
    @Volatile private var lastStatusMs = 0L
    @Volatile private var wrongCode = false
    @Volatile private var sweeping = false
    private var worker: ScheduledExecutorService? = null
    @Volatile private var lastHelloMs = 0L
    @Volatile private var lastSweepMs = 0L

    /** The address of the TV that answered last, on Wi-Fi remote or on the games' connection. */
    val address: String get() = (prefs.getString("air_ip", null)?.takeIf { connected } ?: prefs.getString("ip", null) ?: prefs.getString("air_ip", null)).orEmpty()

    /** The room code saved on the connect screen (the same one the TV app shows). */
    val code: String get() = prefs.getString("code", "")?.trim().orEmpty()

    fun setCode(newCode: String) {
        prefs.edit().putString("code", newCode.trim()).apply()
        wrongCode = false
        lastHelloMs = 0L
        if (status == Status.WRONG_CODE) status = Status.SEARCHING
    }

    fun start() {
        if (worker != null) return
        val s = try {
            DatagramSocket().apply { broadcast = true }
        } catch (e: Exception) {
            return
        }
        socket = s
        connected = false
        wrongCode = false
        lastHelloMs = 0L
        lastSweepMs = 0L
        status = Status.SEARCHING
        val saved = prefs.getString("air_ip", null) ?: prefs.getString("ip", null)
        target = null
        val w = Executors.newSingleThreadScheduledExecutor()
        worker = w
        w.execute {
            target = try {
                saved?.takeIf { it.isNotBlank() }?.let { InetAddress.getByName(it.trim()) }
            } catch (e: Exception) {
                null
            }
        }
        w.scheduleAtFixedRate({ tick() }, 50, 250, TimeUnit.MILLISECONDS)
        val rx = Thread({ receive(s) }, "couchbox-air-rx")
        rx.isDaemon = true
        rx.start()
    }

    fun stop() {
        worker?.shutdownNow()
        worker = null
        socket?.close()
        socket = null
        connected = false
        status = Status.OFF
        pingMs = -1
    }

    // ------------------------------------------------------------ sending

    /** Called from the pointer's own thread, never the UI thread. */
    override fun move(dx: Int, dy: Int) {
        if (connected) send(Air.move(seq.incrementAndGet(), dx, dy))
    }

    override fun wheel(steps: Int) {
        // Called from the UI thread; network sends must not run there.
        if (!connected) return
        val bytes = Air.scroll(seq.incrementAndGet(), steps)
        try {
            worker?.execute { send(bytes) }
        } catch (e: Exception) {
            // stopping
        }
    }

    override fun click() = sendKey(Air.KEY_CLICK)

    override fun key(k: RemoteKey) = sendKey(k.air)

    override fun text(s: String) = sendText(s, voice = false)

    override fun voice(s: String) = sendText(s, voice = true)

    @Volatile private var lastPadBtns = 0
    @Volatile private var lastPadHat = -1

    override fun pad(buttons: Int, hat: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        if (!connected) return
        val w = worker ?: return
        val changed = buttons != lastPadBtns || hat != lastPadHat
        lastPadBtns = buttons
        lastPadHat = hat
        val pkt = Air.pad(seq.incrementAndGet(), buttons, hat, lx, ly, rx, ry)
        try {
            w.execute { send(pkt) }
            if (changed) {
                w.schedule({ send(Air.pad(seq.incrementAndGet(), buttons, hat, lx, ly, rx, ry)) }, 18, TimeUnit.MILLISECONDS)
            }
        } catch (e: Exception) {
            // stopping
        }
    }

    private fun sendText(s: String, voice: Boolean) {
        if (!connected || s.isEmpty()) return
        val id = event.incrementAndGet() and 0xFFFF
        val w = worker ?: return
        for (delay in longArrayOf(0, 20, 60)) {
            try {
                w.schedule({ send(if (voice) Air.voice(seq.incrementAndGet(), id, s) else Air.text(seq.incrementAndGet(), id, s)) }, delay, TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                // stopping
            }
        }
    }

    /** Each press goes out three times (Wi-Fi drops the odd packet); the TV acts on it once. */
    private fun sendKey(key: Int) {
        if (!connected) return
        val id = event.incrementAndGet() and 0xFFFF
        val w = worker ?: return
        for (delay in longArrayOf(0, 20, 60)) {
            try {
                w.schedule({ send(Air.key(seq.incrementAndGet(), key, id)) }, delay, TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                // stopping
            }
        }
    }

    private fun send(bytes: ByteArray, to: InetAddress? = target) {
        val s = socket ?: return
        val addr = to ?: return
        try {
            s.send(DatagramPacket(bytes, bytes.size, addr, Air.PORT))
        } catch (e: Exception) {
            // One lost packet doesn't matter; the next one replaces it.
        }
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        if (connected && now - lastStatusMs > 3_000) {
            connected = false
            main.post {
                if (status == Status.CONNECTED) {
                    status = Status.SEARCHING
                    pingMs = -1
                    onLost?.invoke()
                }
            }
        }
        val t = target
        if (t != null && now - lastHelloMs >= 1_000) {
            lastHelloMs = now
            sendHello(t)
        }
        // Not connected (and the code isn't the problem): look for the TV, right away and then every 10 s.
        if (!connected && !wrongCode && !sweeping && (lastSweepMs == 0L || now - lastSweepMs >= 10_000)) {
            lastSweepMs = now
            sweep()
        }
    }

    private fun sendHello(to: InetAddress) {
        val code = code.toIntOrNull() ?: 0
        val time = (SystemClock.elapsedRealtime() and 0xFFFFFFFFL).toInt()
        send(Air.hello(seq.incrementAndGet(), code, time), to)
    }

    private fun sweep() {
        sweeping = true
        Thread {
            try {
                val probe = Air.discover(seq.incrementAndGet())
                for (addr in Lan.broadcastAddresses()) send(probe, addr)
                val hosts = Lan.subnetHosts()
                for (i in hosts.indices) {
                    if (connected || socket == null) break
                    send(probe, hosts[i])
                    if (i % 32 == 31) Thread.sleep(3)
                }
            } catch (e: Exception) {
                // try again next round
            } finally {
                sweeping = false
            }
        }.start()
    }

    // ------------------------------------------------------------ receiving

    private fun receive(s: DatagramSocket) {
        val buf = ByteArray(1500)
        while (!s.isClosed) {
            try {
                val pkt = DatagramPacket(buf, buf.size)
                s.receive(pkt)
                handle(buf, pkt.length, pkt.address)
            } catch (e: Exception) {
                if (s.isClosed) break
            }
        }
    }

    private fun handle(data: ByteArray, len: Int, from: InetAddress) {
        if (len < 8 || data[0].toInt() != Proto.VERSION) return
        val b = Air.reader(data, len)
        when (data[1].toInt() and 0xFF) {
            Air.HERE -> {
                // A TV with the Wi-Fi remote on. Use it unless we already have a working one.
                if (connected) return
                if (target != from) {
                    target = from
                    lastHelloMs = 0L
                }
                sendHello(from)
            }
            Air.STATUS -> {
                if (len < Air.STATUS_SIZE) return
                val result = data[8].toInt()
                val sent = b.getInt(9).toLong() and 0xFFFFFFFFL
                val name = Proto.readName(data, 13, 16, len).ifBlank { "TV" }
                if (result == Air.RESULT_OK) {
                    val now = SystemClock.elapsedRealtime()
                    val rtt = (now and 0xFFFFFFFFL) - sent
                    lastStatusMs = now
                    wrongCode = false
                    target = from
                    if (!connected) prefs.edit().putString("air_ip", from.hostAddress).apply()
                    connected = true
                    main.post {
                        if (status == Status.OFF) return@post
                        status = Status.CONNECTED
                        tvName = name
                        if (rtt in 0L..4_999L) pingMs = rtt.toInt()
                    }
                } else {
                    wrongCode = true
                    val was = connected
                    connected = false
                    main.post {
                        if (status == Status.OFF) return@post
                        status = Status.WRONG_CODE
                        tvName = name
                        pingMs = -1
                        if (was) onLost?.invoke()
                    }
                }
            }
        }
    }
}
