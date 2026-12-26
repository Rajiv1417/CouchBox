package app.couchbox.phone.magic

/**
 * Picks how the Magic Remote reaches the TV: Wi-Fi whenever the TV answers there, otherwise
 * Bluetooth. Both stay ready, so if the Wi-Fi link drops the remote carries on over Bluetooth.
 */
class MagicHub(val bluetooth: BluetoothRemote, val wifi: WifiRemote) : RemoteLink {

    enum class Mode { NONE, WIFI, BLUETOOTH }

    init {
        // Wi-Fi went away: wake up the Bluetooth link to the TV used last time, if there is one.
        wifi.onLost = {
            if (bluetooth.status == BluetoothRemote.Status.READY) bluetooth.reconnectLast()
        }
    }

    /** For the screen (reads Compose state). */
    val mode: Mode
        get() = when {
            wifi.status == WifiRemote.Status.CONNECTED -> Mode.WIFI
            bluetooth.status == BluetoothRemote.Status.CONNECTED -> Mode.BLUETOOTH
            else -> Mode.NONE
        }

    /** For sending, from any thread. */
    private val active: RemoteLink?
        get() = when {
            wifi.connected -> wifi
            bluetooth.linked -> bluetooth
            else -> null
        }

    override fun move(dx: Int, dy: Int) {
        active?.move(dx, dy)
    }

    override fun wheel(steps: Int) {
        active?.wheel(steps)
    }

    override fun click() {
        active?.click()
    }

    override fun key(k: RemoteKey) {
        active?.key(k)
    }

    override fun text(s: String) {
        active?.text(s)
    }

    override fun voice(s: String) {
        active?.voice(s)
    }

    override fun pad(buttons: Int, hat: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        active?.pad(buttons, hat, lx, ly, rx, ry)
    }
}
