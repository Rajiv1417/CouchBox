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
import app.couchbox.core.Game
import app.couchbox.core.Net
import app.couchbox.core.Proto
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

        controller.onWebGame = ::openWebGame
        TvLink.server = s

        setContentView(GameView(this, s, Net.localIPv4(), lastCrash, updates, controller).also { it.onOk = ::pressOk })
    }

    private fun openWebGame(game: Game) {
        startActivity(Intent(this, PartyActivity::class.java).putExtra(PartyActivity.EXTRA_GAME, game.id))
        fade()
    }

    @Suppress("DEPRECATION")
    private fun fade() = overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)

    override fun onResume() {
        super.onResume()
        TvLink.front = this
        server?.let {
            // Back from a party game: phones return to their home screen, and old taps don't count.
            it.drainPresses()
            it.drainLaunches()
            if (it.screenId == Proto.SCREEN_PARTY) it.setScreen(Proto.SCREEN_LOBBY)
        }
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
        if (TvLink.server === server) TvLink.server = null
        server = null
        if (::sounds.isInitialized) sounds.release()
        try {
            multicastLock?.release()
        } catch (e: Exception) {
            // Already released.
        }
    }

    override fun onPause() {
        super.onPause()
        if (TvLink.front === this) TvLink.front = null
    }

    /** OK on the TV remote, or a click of the Magic Remote's arrow. */
    private fun pressOk() {
        val s = server ?: return
        when (if (controller.screen == GameController.Screen.LOBBY) controller.focusSetting else null) {
            GameController.Setting.UPDATE -> updateAction()
            GameController.Setting.PAIR -> makeVisible()
            GameController.Setting.WIFI -> openWifiRemoteSettings()
            GameController.Setting.KEYS -> setUpKeyboard()
            null -> controller.onOk(s.snapshot())
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (server == null) return super.onKeyDown(keyCode, event)
        val inLobby = controller.screen == GameController.Screen.LOBBY
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                pressOk()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (inLobby) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> controller.moveFocus(0, -1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> controller.moveFocus(0, 1)
                    KeyEvent.KEYCODE_DPAD_LEFT -> controller.moveFocus(-1, 0)
                    else -> controller.moveFocus(1, 0)
                }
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
                "\"CouchBox Wi-Fi remote\" chuno, On karo, phir Back dabao",
            Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.accessibility.AccessibilityActivity") to
                "\"CouchBox Wi-Fi remote\" chuno, On karo, phir Back dabao",
            Intent(android.provider.Settings.ACTION_SETTINGS) to "Settings mein jao: $path",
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
        controller.wifiStatus = "TV ki Settings kholo > $path"
    }

    /**
     * CouchBox keyboard in two steps: switch it on in the keyboard list, then make it the current
     * keyboard (the system's keyboard picker does that once it is switched on).
     */
    private fun setUpKeyboard() {
        if (KeyService.isCurrent(this)) {
            controller.keysStatus = "Pehle se On hai: arrows, OK aur scroll har app mein chalte hain"
            return
        }
        if (KeyService.isEnabled(this)) {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showInputMethodPicker()
            controller.keysStatus = "List mein \"CouchBox keyboard\" chuno"
            return
        }
        val path = "Device Preferences > Keyboard > Manage keyboards > CouchBox keyboard: on"
        val candidates = listOf(
            Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS) to "\"CouchBox keyboard\" On karo, Back dabao, phir yahan dobara OK",
            Intent(android.provider.Settings.ACTION_SETTINGS) to "Settings mein: $path",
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
        controller.keysStatus = "TV ki Settings kholo > $path"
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
            controller.pairStatus = "TV ko dikhne layak bana rahe hain..."
        } catch (e: ActivityNotFoundException) {
            controller.pairStatus = "Is TV par yahan se nahi hoga: Settings > Remotes & Accessories > Add accessory"
        } catch (e: SecurityException) {
            controller.pairStatus = "Bluetooth permission missing: ${e.message ?: ""}".take(80)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VISIBLE) return
        val quick = android.os.SystemClock.elapsedRealtime() - visibleAskedAt < 1_500
        controller.pairStatus = when {
            resultCode > 0 -> "3 minute tak dikhega: phone par Bluetooth settings > Pair new device > ye TV"
            // An instant "no" with nothing shown means the TV itself blocks apps from doing this.
            quick -> "Ye TV Bluetooth par dikhne nahi deta. Wi-Fi remote use karo"
            else -> "Nahi hua. Dobara koshish ke liye OK dabao"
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

/** The phones' connection, shared with [PartyActivity] while it is on top. */
object TvLink {
    @Volatile var server: TvServer? = null

    /** CouchBox's own screen when it is in front, for the Wi-Fi remote's keys. Main thread only. */
    var front: Activity? = null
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
