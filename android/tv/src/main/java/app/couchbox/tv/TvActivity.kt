package app.couchbox.tv

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import app.couchbox.core.Net
import app.couchbox.core.TvServer
import app.couchbox.updater.UpdateManager
import java.io.File

class TvActivity : Activity() {
    private var server: TvServer? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private lateinit var updates: UpdateManager
    private lateinit var sounds: Sounds
    private lateinit var controller: GameController

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val lastCrash = CrashLog.takeLast(this)
        val tvName = Build.MODEL?.takeIf { it.isNotBlank() }?.take(16) ?: "CouchBox TV"
        val s = TvServer(roomCode = RoomCode.get(this), tvName = tvName)
        s.start()
        server = s

        // Some Wi-Fi drivers drop broadcast packets unless an app holds this lock.
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("couchbox")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            // The phone's address sweep and manual entry still work.
        }

        updates = UpdateManager(this, "couchbox-tv.apk")
        updates.check(force = true)

        sounds = Sounds()
        controller = GameController(s, getSharedPreferences("couchbox", Context.MODE_PRIVATE), sounds)

        controller.onParty = ::openParty

        setContentView(GameView(this, s, Net.localIPv4(), lastCrash, updates, controller))
    }

    private fun openParty() = startActivity(Intent(this, PartyActivity::class.java))

    override fun onResume() {
        super.onResume()
        server?.drainPresses()   // buttons tapped on a phone while Party Games was open don't count here
        // Back from the "install unknown apps" screen: carry on with the update if it is now allowed.
        if (updates.phase == UpdateManager.Phase.NEEDS_PERMISSION && updates.canInstall()) {
            updates.downloadAndInstall()
        } else {
            updates.check()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        server?.close()
        server = null
        if (::sounds.isInitialized) sounds.release()
        try {
            multicastLock?.release()
        } catch (e: Exception) {
            // Already released.
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val s = server ?: return super.onKeyDown(keyCode, event)
        val inLobby = controller.screen == GameController.Screen.LOBBY
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (inLobby && controller.lobbyFocus == GameController.Focus.PARTY) {
                    openParty()
                } else if (inLobby && controller.lobbyFocus == GameController.Focus.UPDATE) {
                    updateAction()
                } else if (inLobby && controller.lobbyFocus == GameController.Focus.PAIR) {
                    makeVisible()
                } else if (inLobby && controller.lobbyFocus == GameController.Focus.WIFI) {
                    openWifiRemoteSettings()
                } else if (inLobby && controller.lobbyFocus == GameController.Focus.KEYS) {
                    setUpKeyboard()
                } else {
                    controller.onOk(s.snapshot())
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT -> if (inLobby) {
                controller.moveFocus(-1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> if (inLobby) {
                controller.moveFocus(1)
                return true
            }
            KeyEvent.KEYCODE_BACK -> if (controller.onBack()) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /**
     * Opens the TV's accessibility settings, where the Wi-Fi remote (CursorService) is switched on.
     * Some TVs (this Hisense) answer the standard shortcut with an empty "no app can do this"
     * dialog, so each candidate is looked up first and opened by its exact name; if there is no
     * accessibility screen to jump to, the main Settings opens with the path to follow.
     */
    private fun openWifiRemoteSettings() {
        val path = "Device Preferences > Accessibility > CouchBox Wi-Fi remote"
        val candidates = listOf(
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS) to
                "Pick \"CouchBox Wi-Fi remote\", switch it on, then press Back",
            Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.accessibility.AccessibilityActivity") to
                "Pick \"CouchBox Wi-Fi remote\", switch it on, then press Back",
            Intent(android.provider.Settings.ACTION_SETTINGS) to "In Settings go to $path",
        )
        for ((intent, hint) in candidates) {
            val target = realActivity(intent) ?: continue
            try {
                startActivity(Intent(intent).setClassName(target.first, target.second).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                controller.wifiStatus = hint
                return
            } catch (e: Exception) {
                // try the next one
            }
        }
        controller.wifiStatus = "Open the TV's Settings > $path"
    }

    /**
     * CouchBox keyboard in two steps: switch it on in the keyboard list, then make it the current
     * keyboard (the system's keyboard picker does that once it is switched on).
     */
    private fun setUpKeyboard() {
        if (KeyService.isCurrent(this)) {
            controller.keysStatus = "Already on: arrows, OK and scroll work in every app"
            return
        }
        if (KeyService.isEnabled(this)) {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showInputMethodPicker()
            controller.keysStatus = "Pick \"CouchBox keyboard\" in the list"
            return
        }
        val path = "Device Preferences > Keyboard > Manage keyboards > CouchBox keyboard: on"
        val candidates = listOf(
            Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS) to "Switch on \"CouchBox keyboard\", press Back, then OK here again",
            Intent(android.provider.Settings.ACTION_SETTINGS) to "In Settings: $path",
        )
        for ((intent, hint) in candidates) {
            val target = realActivity(intent) ?: continue
            try {
                startActivity(Intent(intent).setClassName(target.first, target.second).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                controller.keysStatus = hint
                return
            } catch (e: Exception) {
                // try the next one
            }
        }
        controller.keysStatus = "Open the TV's Settings > $path"
    }

    /** The first real (not the system's empty chooser) activity that answers [intent], as package to class. */
    private fun realActivity(intent: Intent): Pair<String, String>? {
        val found = try {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(intent, 0)
        } catch (e: Exception) {
            emptyList()
        }
        val info = found.map { it.activityInfo }.firstOrNull {
            it != null && it.exported && it.enabled && it.packageName != "android" && !it.name.contains("Resolver") && !it.name.contains("Chooser")
        } ?: return null
        return info.packageName to info.name
    }

    private var visibleAskedAt = 0L

    /**
     * Makes the TV visible over Bluetooth for 3 minutes, so a phone can pair with it from its own
     * Bluetooth settings (Android TV hides phones in its Add accessory list).
     */
    private fun makeVisible() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE), REQ_BT_PERMISSION)
            return
        }
        try {
            startActivityForResult(
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180),
                REQ_VISIBLE,
            )
            visibleAskedAt = android.os.SystemClock.elapsedRealtime()
            controller.pairStatus = "Asking the TV to become visible..."
        } catch (e: ActivityNotFoundException) {
            controller.pairStatus = "Not allowed on this TV: use Settings > Remotes & Accessories > Add accessory"
        } catch (e: SecurityException) {
            controller.pairStatus = "Bluetooth permission missing: ${e.message ?: ""}".take(80)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VISIBLE) return
        val quick = android.os.SystemClock.elapsedRealtime() - visibleAskedAt < 1_500
        controller.pairStatus = when {
            resultCode > 0 -> "Visible for 3 minutes: on the phone, Bluetooth settings > Pair new device > this TV"
            // An instant "no" with nothing shown means the TV itself blocks apps from doing this.
            quick -> "This TV doesn't let apps make it visible. Use the Wi-Fi remote instead"
            else -> "Not made visible. Press OK to try again"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_BT_PERMISSION && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) makeVisible()
    }

    private companion object {
        const val REQ_VISIBLE = 41
        const val REQ_BT_PERMISSION = 42
    }

    /** OK on the update button: check, install, or open the install permission. */
    private fun updateAction() {
        when (updates.phase) {
            UpdateManager.Phase.AVAILABLE -> updates.downloadAndInstall()
            UpdateManager.Phase.NEEDS_PERMISSION -> updates.openInstallPermission(this)
            UpdateManager.Phase.ERROR ->
                if (updates.latestBuild > updates.currentBuild) updates.downloadAndInstall() else updates.check(force = true)
            UpdateManager.Phase.UP_TO_DATE, UpdateManager.Phase.IDLE -> updates.check(force = true)
            else -> Unit   // busy checking, downloading or installing
        }
    }
}

/** Saves an uncaught crash to a file, so the next launch can show it on screen. */
object CrashLog {
    private const val FILE = "last_crash.txt"

    fun install(context: Context) {
        val dir = context.applicationContext.filesDir
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val lines = listOf(error.toString()) + error.stackTrace.take(8).map { "  at $it" }
                File(dir, FILE).writeText(lines.joinToString("\n"))
            } catch (ignored: Throwable) {
                // Nothing more we can do.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun takeLast(context: Context): String? {
        val f = File(context.filesDir, FILE)
        if (!f.exists()) return null
        val text = try {
            f.readText()
        } catch (e: Exception) {
            null
        }
        f.delete()
        return text
    }
}
