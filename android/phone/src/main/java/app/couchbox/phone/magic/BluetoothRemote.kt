package app.couchbox.phone.magic

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors

/** HID report layouts: what the TV is told this "device" can send. */
object Hid {
    const val ID_MOUSE = 1
    const val ID_KEYBOARD = 2
    const val ID_CONSUMER = 3
    const val ID_GAMEPAD = 4

    // Keyboard usages (HID usage page 0x07)
    const val KEY_ENTER = 0x28
    const val KEY_BACKSPACE = 0x2A
    const val KEY_RIGHT = 0x4F
    const val KEY_LEFT = 0x50
    const val KEY_DOWN = 0x51
    const val KEY_UP = 0x52

    // Consumer control usages (HID usage page 0x0C); Android maps these to its own keys.
    const val CC_PLAY_PAUSE = 0x00CD
    const val CC_MUTE = 0x00E2
    const val CC_VOLUME_UP = 0x00E9
    const val CC_VOLUME_DOWN = 0x00EA
    const val CC_HOME = 0x0223
    const val CC_BACK = 0x0224

    val DESCRIPTOR: ByteArray = intArrayOf(
        // Mouse: 3 buttons, X, Y, wheel (relative, -127..127)
        0x05, 0x01, 0x09, 0x02, 0xA1, 0x01,
        0x85, ID_MOUSE,
        0x09, 0x01, 0xA1, 0x00,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
        0x95, 0x01, 0x75, 0x05, 0x81, 0x03,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
        0xC0, 0xC0,
        // Keyboard: modifiers, reserved, 6 keys
        0x05, 0x01, 0x09, 0x06, 0xA1, 0x01,
        0x85, ID_KEYBOARD,
        0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
        0x95, 0x01, 0x75, 0x08, 0x81, 0x03,
        0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,
        0xC0,
        // Consumer control: one 16-bit usage
        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01,
        0x85, ID_CONSUMER,
        0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03, 0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
        0xC0,
        // Gamepad: 16 buttons (2 B), 8-way hat + 4-bit pad (1 B), X/Y/Z/Rz sticks -127..127 (4 B)
        0x05, 0x01, 0x09, 0x05, 0xA1, 0x01,
        0x85, ID_GAMEPAD,
        // Buttons 1..16
        0x05, 0x09, 0x19, 0x01, 0x29, 0x10, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x10, 0x81, 0x02,
        // Hat switch (0..7 = N..NW, 0x0F = neutral null state)
        0x05, 0x01, 0x09, 0x39, 0x15, 0x00, 0x25, 0x07, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
        0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
        // 4-bit padding
        0x65, 0x00, 0x75, 0x04, 0x95, 0x01, 0x81, 0x03,
        // Left (X, Y) and Right (Z, Rz) analog axes (-127..127)
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35,
        0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x04, 0x81, 0x02,
        0xC0,
    ).map { it.toByte() }.toByteArray()

    fun reportSize(id: Int): Int = when (id) {
        ID_MOUSE -> 4
        ID_KEYBOARD -> 8
        ID_CONSUMER -> 2
        ID_GAMEPAD -> 7
        else -> 0
    }
}

/**
 * Makes the phone a Bluetooth mouse + keyboard + media remote for the TV, using Android's
 * HID Device profile (Android 9+). The TV needs nothing installed: it sees an ordinary
 * Bluetooth air mouse. Some phone makers switch this profile off; [status] says so.
 *
 * Compose reads the state fields; they are only written on the main thread.
 */
@SuppressLint("MissingPermission")
class BluetoothRemote(context: Context) : RemoteLink {

    enum class Status { STARTING, UNSUPPORTED, NEEDS_PERMISSION, BLUETOOTH_OFF, READY, CONNECTING, CONNECTED, ERROR }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val prefs = appContext.getSharedPreferences("couchbox", Context.MODE_PRIVATE)
    private val adapter: BluetoothAdapter? = appContext.getSystemService(BluetoothManager::class.java)?.adapter
    private val executor = Executors.newSingleThreadExecutor()

    var status by mutableStateOf(Status.STARTING)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var connectedName by mutableStateOf<String?>(null)
        private set
    /** Devices this phone is already paired with (the TV shows up here once paired). */
    val paired = mutableStateListOf<BluetoothDevice>()

    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null
    @Volatile private var started = false
    @Volatile var buttons = 0
        private set

    /** True while a TV is connected; read from the pointer thread. */
    val linked: Boolean get() = host != null

    private fun post(block: () -> Unit) {
        main.post(block)
    }

    fun hasPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    /** Permissions to ask for before [start] (empty below Android 12). */
    fun neededPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            emptyArray()
        }

    fun start() {
        if (Build.VERSION.SDK_INT < 28 || adapter == null) {
            status = Status.UNSUPPORTED
            message = "This phone's Android is too old for Bluetooth remote mode (needs Android 9)."
            return
        }
        if (!hasPermission()) {
            status = Status.NEEDS_PERMISSION
            return
        }
        if (!adapter.isEnabled) {
            status = Status.BLUETOOTH_OFF
            return
        }
        refreshPaired()
        if (started && hid != null) return
        started = true
        status = Status.STARTING
        val asked = startProfile()
        if (!asked) {
            unsupported()
            return
        }
        // Phones whose maker removed the HID Device profile never answer; give up after a few seconds.
        main.postDelayed({ if (hid == null && status == Status.STARTING) unsupported() }, 4_000)
    }

    @RequiresApi(28)
    private fun startProfile(): Boolean = adapter?.getProfileProxy(appContext, serviceListener, BluetoothProfile.HID_DEVICE) ?: false

    private fun unsupported() {
        started = false
        status = Status.UNSUPPORTED
        message = "This phone's maker has switched off Bluetooth mouse mode (HID Device profile)."
    }

    fun refreshPaired() {
        if (!hasPermission()) return
        val list = try {
            adapter?.bondedDevices?.toList().orEmpty()
        } catch (e: SecurityException) {
            emptyList()
        }
        paired.clear()
        paired.addAll(list.sortedBy { (it.name ?: it.address).lowercase() })
    }

    fun connect(device: BluetoothDevice) {
        if (Build.VERSION.SDK_INT < 28) return
        status = Status.CONNECTING
        message = null
        val ok = hid?.connect(device) ?: false
        if (!ok) {
            status = Status.READY
            message = "Could not start a connection. Is the TV on and paired with this phone?"
        }
    }

    /** Connects again to the TV used last time, if it is still paired. */
    fun reconnectLast() {
        if (Build.VERSION.SDK_INT < 28 || hid == null) return
        val last = prefs.getString("magic_last_host", null) ?: return
        val device = try {
            adapter?.bondedDevices?.firstOrNull { it.address == last }
        } catch (e: SecurityException) {
            null
        } ?: return
        connect(device)
    }

    fun disconnect() {
        if (Build.VERSION.SDK_INT < 28) return
        host?.let { hid?.disconnect(it) }
    }

    fun stop() {
        if (Build.VERSION.SDK_INT < 28) return
        try {
            hid?.unregisterApp()
            hid?.let { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        } catch (e: Exception) {
            // shutting down anyway
        }
        hid = null
        host = null
        started = false
    }

    // ------------------------------------------------------------ sending

    private fun send(id: Int, data: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        val h = hid ?: return false
        val d = host ?: return false
        return try {
            h.sendReport(d, id, data)
        } catch (e: Exception) {
            false
        }
    }

    /** Moves the pointer by (dx, dy) counts, each -127..127. */
    override fun move(dx: Int, dy: Int) {
        send(Hid.ID_MOUSE, byteArrayOf(buttons.toByte(), dx.coerceIn(-127, 127).toByte(), dy.coerceIn(-127, 127).toByte(), 0))
    }

    /** Scrolls; positive goes up. */
    override fun wheel(steps: Int) {
        send(Hid.ID_MOUSE, byteArrayOf(buttons.toByte(), 0, 0, steps.coerceIn(-127, 127).toByte()))
    }

    override fun click() {
        buttons = 1
        send(Hid.ID_MOUSE, byteArrayOf(1, 0, 0, 0))
        buttons = 0
        send(Hid.ID_MOUSE, byteArrayOf(0, 0, 0, 0))
    }

    override fun key(k: RemoteKey) {
        when (k) {
            RemoteKey.BACK -> tapConsumer(Hid.CC_BACK)
            RemoteKey.HOME -> tapConsumer(Hid.CC_HOME)
            RemoteKey.UP -> tapKey(Hid.KEY_UP)
            RemoteKey.DOWN -> tapKey(Hid.KEY_DOWN)
            RemoteKey.LEFT -> tapKey(Hid.KEY_LEFT)
            RemoteKey.RIGHT -> tapKey(Hid.KEY_RIGHT)
            RemoteKey.OK -> tapKey(Hid.KEY_ENTER)
            RemoteKey.VOL_UP -> tapConsumer(Hid.CC_VOLUME_UP)
            RemoteKey.VOL_DOWN -> tapConsumer(Hid.CC_VOLUME_DOWN)
            RemoteKey.MUTE -> tapConsumer(Hid.CC_MUTE)
            RemoteKey.PLAY_PAUSE -> tapConsumer(Hid.CC_PLAY_PAUSE)
            RemoteKey.BACKSPACE -> tapKey(Hid.KEY_BACKSPACE)
            RemoteKey.ENTER -> tapKey(Hid.KEY_ENTER)
            RemoteKey.POWER -> tapConsumer(0x30)
        }
    }

    fun tapKey(usage: Int) {
        send(Hid.ID_KEYBOARD, byteArrayOf(0, 0, usage.toByte(), 0, 0, 0, 0, 0))
        send(Hid.ID_KEYBOARD, ByteArray(8))
    }

    fun tapConsumer(usage: Int) {
        send(Hid.ID_CONSUMER, byteArrayOf((usage and 0xFF).toByte(), ((usage shr 8) and 0xFF).toByte()))
        send(Hid.ID_CONSUMER, ByteArray(2))
    }

    /** False (default): send 6-key simultaneous HID keyboard keys (no re-pairing needed, matches PPSSPP). True: send ID_GAMEPAD report. */
    @Volatile var gamepadHidMode = false
    private var prevBtKb = ByteArray(8)
    private var prevBtHome = false

    override fun pad(buttons: Int, hat: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        if (gamepadHidMode) {
            val h = if (hat in 0..7) hat else 0x0F
            send(
                Hid.ID_GAMEPAD,
                byteArrayOf(
                    (buttons and 0xFF).toByte(),
                    ((buttons shr 8) and 0xFF).toByte(),
                    h.toByte(),
                    lx.coerceIn(-127, 127).toByte(),
                    ly.coerceIn(-127, 127).toByte(),
                    rx.coerceIn(-127, 127).toByte(),
                    ry.coerceIn(-127, 127).toByte(),
                ),
            )
            return
        }

        // Home edge trigger (Consumer control report)
        val homeNow = (buttons and app.couchbox.core.Air.BTN_HOME) != 0
        if (homeNow && !prevBtHome) tapConsumer(Hid.CC_HOME)
        prevBtHome = homeNow

        // Pack up to 6 simultaneous pressed keys into the existing HID Keyboard report (6KRO)
        val report = ByteArray(8)
        var slot = 2
        fun put(usage: Int) {
            if (slot < 8) report[slot++] = usage.toByte()
        }
        val b = buttons
        if ((b and app.couchbox.core.Air.BTN_CROSS) != 0) put(0x1D)     // Z
        if ((b and app.couchbox.core.Air.BTN_CIRCLE) != 0) put(0x1B)    // X
        if ((b and app.couchbox.core.Air.BTN_SQUARE) != 0) put(0x04)    // A
        if ((b and app.couchbox.core.Air.BTN_TRIANGLE) != 0) put(0x16)  // S
        if ((b and app.couchbox.core.Air.BTN_L1) != 0) put(0x14)        // Q
        if ((b and app.couchbox.core.Air.BTN_R1) != 0) put(0x1A)        // W
        if ((b and app.couchbox.core.Air.BTN_L2) != 0) put(0x1E)        // 1
        if ((b and app.couchbox.core.Air.BTN_R2) != 0) put(0x1F)        // 2
        if ((b and app.couchbox.core.Air.BTN_SELECT) != 0) put(0x2C)    // Space
        if ((b and app.couchbox.core.Air.BTN_START) != 0) put(0x28)     // Enter
        if ((b and app.couchbox.core.Air.BTN_L3) != 0) put(0x08)        // E
        if ((b and app.couchbox.core.Air.BTN_R3) != 0) put(0x15)        // R
        // D-Pad -> Arrow keys
        when (hat) {
            0 -> put(Hid.KEY_UP)
            1 -> { put(Hid.KEY_UP); put(Hid.KEY_RIGHT) }
            2 -> put(Hid.KEY_RIGHT)
            3 -> { put(Hid.KEY_DOWN); put(Hid.KEY_RIGHT) }
            4 -> put(Hid.KEY_DOWN)
            5 -> { put(Hid.KEY_DOWN); put(Hid.KEY_LEFT) }
            6 -> put(Hid.KEY_LEFT)
            7 -> { put(Hid.KEY_UP); put(Hid.KEY_LEFT) }
        }
        // Left Analog Stick -> I/K/J/L
        if (ly < -46) put(0x0C) // I
        if (ly > 46) put(0x0E)  // K
        if (lx < -46) put(0x0D) // J
        if (lx > 46) put(0x0F)  // L
        // Right Analog Stick -> Num 8/2/4/6
        if (ry < -46) put(0x60) // Num 8
        if (ry > 46) put(0x5A)  // Num 2
        if (rx < -46) put(0x5C) // Num 4
        if (rx > 46) put(0x5E)  // Num 6

        if (!report.contentEquals(prevBtKb)) {
            prevBtKb = report.copyOf()
            send(Hid.ID_KEYBOARD, report)
        }
    }

    // ------------------------------------------------------------ Bluetooth callbacks

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (Build.VERSION.SDK_INT < 28) return
            val h = proxy as? BluetoothHidDevice ?: return
            hid = h
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "CouchBox Remote",
                "Air mouse and TV remote",
                "CouchBox",
                BluetoothHidDevice.SUBCLASS1_COMBO,
                Hid.DESCRIPTOR,
            )
            val ok = try {
                h.registerApp(sdp, null, null, executor, hidCallback)
            } catch (e: Exception) {
                false
            }
            if (!ok) {
                post {
                    status = Status.ERROR
                    message = "The phone refused to start Bluetooth mouse mode. Turn Bluetooth off and on, then try again."
                }
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null
            host = null
            started = false
            post {
                connectedName = null
                if (status != Status.UNSUPPORTED) status = Status.ERROR
                message = "Bluetooth mouse mode stopped. Open this screen again to restart it."
            }
        }
    }

    // Created on first use, so phones older than Android 9 never touch the class.
    @get:RequiresApi(28)
    private val hidCallback by lazy { makeCallback() }

    @RequiresApi(28)
    private fun makeCallback() = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (!registered) {
                post {
                    if (status != Status.UNSUPPORTED) status = Status.READY
                }
                return
            }
            post {
                status = Status.READY
                message = null
                refreshPaired()
            }
            // Reconnect to the TV used last time, or to whatever the system says is plugged in.
            val last = prefs.getString("magic_last_host", null)
            val target = pluggedDevice ?: try {
                adapter?.bondedDevices?.firstOrNull { it.address == last }
            } catch (e: SecurityException) {
                null
            }
            if (target != null) {
                post { status = Status.CONNECTING }
                hid?.connect(target)
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    prefs.edit().putString("magic_last_host", device.address).apply()
                    val name = try {
                        device.name
                    } catch (e: SecurityException) {
                        null
                    } ?: device.address
                    post {
                        status = Status.CONNECTED
                        connectedName = name
                        message = null
                    }
                }
                BluetoothProfile.STATE_CONNECTING -> post { status = Status.CONNECTING }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == device) host = null
                    post {
                        if (status == Status.CONNECTED || status == Status.CONNECTING) status = Status.READY
                        connectedName = null
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            hid?.replyReport(device, type, id, ByteArray(Hid.reportSize(id.toInt())))
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }
}
