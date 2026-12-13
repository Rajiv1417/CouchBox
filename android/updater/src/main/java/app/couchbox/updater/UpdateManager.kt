package app.couchbox.updater

import android.app.Activity
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** The newest build published on GitHub Releases. */
data class UpdateInfo(val build: Int, val url: String, val sizeBytes: Long)

/**
 * Checks GitHub Releases for a newer build of this app, downloads the APK into the
 * app's cache (deleted again once handed to the installer) and installs it.
 *
 * Releases are tagged `build-<versionCode>` and carry `couchbox-phone.apk` and
 * `couchbox-tv.apk`. All work runs on background threads; [onChange] fires on that thread.
 */
class UpdateManager(context: Context, private val assetName: String) {

    enum class Phase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, NEEDS_PERMISSION, DOWNLOADING, INSTALLING, ERROR }

    companion object {
        const val REPO = "Rajiv1417/CouchBox"
        private const val CHECK_EVERY_MS = 30 * 60 * 1000L

        /** Set by the newest UpdateManager so [InstallReceiver] can report back. */
        @Volatile internal var active: UpdateManager? = null
    }

    private val appContext = context.applicationContext

    val currentBuild: Int = installedBuild(appContext)

    @Volatile var phase = Phase.IDLE
        private set
    @Volatile var latestBuild = 0
        private set
    @Volatile var progress = 0
        private set
    @Volatile var message: String? = null
        private set

    /** Called whenever phase, progress or message change. May run on any thread. */
    @Volatile var onChange: (() -> Unit)? = null

    @Volatile private var info: UpdateInfo? = null
    /** When the last check started (System.currentTimeMillis), 0 if never. */
    @Volatile var lastCheckMs = 0L
        private set

    init {
        active = this
    }

    private fun set(p: Phase, msg: String? = null) {
        phase = p
        message = msg
        onChange?.invoke()
    }

    /** Checks for a newer build; without [force], at most once every 30 minutes. */
    fun check(force: Boolean = false) {
        if (phase == Phase.CHECKING || phase == Phase.DOWNLOADING || phase == Phase.INSTALLING) return
        val now = System.currentTimeMillis()
        if (!force && now - lastCheckMs < CHECK_EVERY_MS) return
        lastCheckMs = now
        set(Phase.CHECKING)
        Thread({
            try {
                val found = fetchLatest()
                info = found
                if (found == null) {
                    set(Phase.UP_TO_DATE)
                } else {
                    latestBuild = found.build
                    set(Phase.AVAILABLE)
                }
            } catch (e: Exception) {
                set(Phase.ERROR, "Could not check for updates: ${e.message ?: e.javaClass.simpleName}")
            }
        }, "couchbox-update-check").start()
    }

    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || appContext.packageManager.canRequestPackageInstalls()

    /** Opens the "install unknown apps" switch for this app (falls back to wider settings screens). */
    fun openInstallPermission(activity: Activity) {
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= 26) {
                add(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${appContext.packageName}")))
            }
            add(Intent(Settings.ACTION_SECURITY_SETTINGS))
            add(Intent(Settings.ACTION_SETTINGS))
        }
        for (i in intents) {
            try {
                activity.startActivity(i)
                return
            } catch (e: ActivityNotFoundException) {
                // try the next one
            } catch (e: SecurityException) {
                // try the next one
            }
        }
    }

    /** Downloads the newer build and asks Android to install it. */
    fun downloadAndInstall() {
        val target = info ?: return
        if (phase == Phase.DOWNLOADING || phase == Phase.INSTALLING) return
        if (!canInstall()) {
            set(Phase.NEEDS_PERMISSION)
            return
        }
        progress = 0
        set(Phase.DOWNLOADING)
        Thread({
            try {
                val apk = download(target)
                set(Phase.INSTALLING)
                install(apk)
            } catch (e: Exception) {
                set(Phase.ERROR, "Update failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }, "couchbox-update-download").start()
    }

    internal fun onInstallResult(status: Int, msg: String?) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> set(Phase.UP_TO_DATE)
            PackageInstaller.STATUS_FAILURE_ABORTED -> set(Phase.AVAILABLE, "Install cancelled.")
            else -> set(Phase.ERROR, "Install failed: ${msg ?: "status $status"}")
        }
    }

    // ------------------------------------------------------------ internals

    private fun fetchLatest(): UpdateInfo? {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "CouchBox-updater")
        try {
            if (conn.responseCode == 404) return null   // no releases yet
            if (conn.responseCode != 200) throw IOException("GitHub answered ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val build = json.optString("tag_name").filter { it.isDigit() }.toIntOrNull() ?: return null
            if (build <= currentBuild) return null
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name") == assetName) {
                    return UpdateInfo(build, a.getString("browser_download_url"), a.optLong("size", -1L))
                }
            }
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun download(target: UpdateInfo): File {
        val dir = File(appContext.cacheDir, "updates")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }   // never keep old downloads around
        val out = File(dir, "update.apk")

        val conn = URL(target.url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "CouchBox-updater")
        try {
            if (conn.responseCode != 200) throw IOException("download answered ${conn.responseCode}")
            val total = if (target.sizeBytes > 0) target.sizeBytes else conn.contentLength.toLong()
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = ((done * 100) / total).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                progress = pct
                                onChange?.invoke()
                            }
                        }
                    }
                }
            }
            if (target.sizeBytes > 0 && out.length() != target.sizeBytes) {
                out.delete()
                throw IOException("download incomplete")
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    private fun install(apk: File) {
        val installer = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(appContext.packageName)
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val intent = Intent(appContext, InstallReceiver::class.java)
                var flags = PendingIntent.FLAG_UPDATE_CURRENT
                if (Build.VERSION.SDK_INT >= 31) flags = flags or PendingIntent.FLAG_MUTABLE
                val pending = PendingIntent.getBroadcast(appContext, sessionId, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            installer.abandonSession(sessionId)
            throw e
        } finally {
            apk.delete()   // the installer has its own copy now
        }
    }
}

/** Receives the installer's answer and shows Android's "Install update?" screen when asked to. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(confirm)
                } catch (e: Exception) {
                    UpdateManager.active?.onInstallResult(PackageInstaller.STATUS_FAILURE, e.message)
                }
            }
            return
        }
        UpdateManager.active?.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}

private fun installedBuild(context: Context): Int = try {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    if (Build.VERSION.SDK_INT >= 28) {
        info.longVersionCode.toInt()
    } else {
        @Suppress("DEPRECATION")
        info.versionCode
    }
} catch (e: Exception) {
    0
}
