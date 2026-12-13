package app.couchbox.tv

import android.app.Activity
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import app.couchbox.core.Net
import app.couchbox.core.TvServer
import java.io.File
import kotlin.random.Random

class TvActivity : Activity() {
    private var server: TvServer? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val lastCrash = CrashLog.takeLast(this)
        val tvName = Build.MODEL?.takeIf { it.isNotBlank() }?.take(16) ?: "CouchBox TV"
        val s = TvServer(roomCode = Random.nextInt(1000, 10000), tvName = tvName)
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
            // Discovery may not work, but typing the TV address still does.
        }

        setContentView(GameView(this, s, Net.localIPv4(), lastCrash))
    }

    override fun onDestroy() {
        super.onDestroy()
        server?.close()
        server = null
        try {
            multicastLock?.release()
        } catch (e: Exception) {
            // Already released.
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            server?.let { it.debugVisible = !it.debugVisible }
            return true
        }
        return super.onKeyDown(keyCode, event)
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
