package app.couchbox.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import app.couchbox.core.Proto
import app.couchbox.core.TvServer
import app.couchbox.updater.UpdateManager
import kotlin.math.min

/**
 * Draws milestone 1: join info, player list, one dot per player, and the debug panel.
 * Everything is laid out on a 1920x1080 design canvas and scaled to the real screen.
 */
@SuppressLint("ViewConstructor")
class GameView(
    context: Context,
    private val server: TvServer,
    private val address: String,
    private val lastCrash: String?,
    private val updates: UpdateManager,
) : View(context) {

    private val bg = Color.parseColor("#14161C")
    private val ink = Color.parseColor("#E8EAF0")
    private val quiet = Color.parseColor("#8A90A0")
    private val accent = Color.parseColor("#FFD23F")
    private val panel = Color.argb(150, 0, 0, 0)
    private val grid = Color.argb(16, 255, 255, 255)
    private val grey = Color.parseColor("#737380")
    private val colors = intArrayOf(
        Color.parseColor("#FF5A5F"),
        Color.parseColor("#3FA7FF"),
        Color.parseColor("#FFD23F"),
        Color.parseColor("#3FD17A"),
    )

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT }
    private val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    private var lastFrameNs = 0L
    private var fps = 60f

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 1f / 60f else ((now - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.1f)
        lastFrameNs = now
        fps = fps * 0.95f + (1f / dt) * 0.05f
        server.update(dt)

        canvas.drawColor(bg)
        val scale = min(width / 1920f, height / 1080f)
        canvas.save()
        canvas.translate((width - 1920f * scale) / 2f, (height - 1080f * scale) / 2f)
        canvas.scale(scale, scale)
        drawScene(canvas)
        canvas.restore()

        postInvalidateOnAnimation()
    }

    private fun label(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, b: Boolean = false) {
        val p = if (b) bold else text
        p.textSize = size
        p.color = color
        canvas.drawText(s, x, y, p)
    }

    private fun drawScene(canvas: Canvas) {
        val players = server.snapshot()
        val cx = 960f
        val cy = 540f

        // Crosshair: where a level, calibrated phone puts its dot.
        fill.color = grid
        canvas.drawRect(cx - 1f, 40f, cx + 1f, 1040f, fill)
        canvas.drawRect(40f, cy - 1f, 1880f, cy + 1f, fill)

        // Join info, top left.
        label(canvas, "CouchBox", 60f, 100f, 60f, ink, b = true)
        val err = server.bindError
        if (err != null) {
            label(canvas, "Could not open UDP port ${Proto.PORT}: $err", 60f, 160f, 30f, colors[0])
        } else {
            label(canvas, "Room code", 60f, 160f, 28f, quiet)
            label(canvas, server.roomCode.toString(), 60f, 235f, 72f, accent, b = true)
            label(canvas, "TV address  $address", 60f, 285f, 30f, ink)
            if (players.isEmpty()) {
                label(canvas, "On the phone: open CouchBox, tap Find TV, type the room code.", 60f, 335f, 28f, quiet)
            }
        }

        // Dots.
        val halfW = 960f - 60f
        val halfH = 540f - 60f
        for (p in players) {
            if (!p.hasInput) continue
            val c = if (p.frozen) grey else colors[p.slot % colors.size]
            if (server.debugVisible) {
                fill.color = c
                fill.alpha = 90
                canvas.drawCircle(cx + p.rawX * halfW, cy + p.rawY * halfH, 10f, fill)
            }
            fill.color = c
            fill.alpha = 255
            val x = cx + p.x * halfW
            val y = cy + p.y * halfH
            canvas.drawCircle(x, y, 34f + 16f * p.pulse, fill)
            label(canvas, (p.slot + 1).toString(), x - 10f, y + 12f, 34f, bg, b = true)
            if (p.paused) label(canvas, "PAUSED", x - 48f, y - 50f, 24f, c, b = true)
        }

        // Player list, top right.
        var ly = 100f
        val lx = 1400f
        label(canvas, "Players ${players.size}/${TvServer.MAX_PLAYERS}", lx, ly, 30f, ink, b = true)
        for (p in players) {
            ly += 48f
            fill.color = colors[p.slot % colors.size]
            fill.alpha = 255
            canvas.drawCircle(lx + 14f, ly - 10f, 12f, fill)
            val ping = if (p.pingMedianMs >= 0) "${p.pingMedianMs} ms" else "..."
            label(canvas, "${p.name.take(16)}   $ping", lx + 40f, ly, 28f, ink)
        }

        drawUpdate(canvas)
        if (lastCrash != null) drawCrash(canvas, lastCrash)
        if (server.debugVisible) drawDebug(canvas, players)
    }

    /** Build number and update status under the player list; the TV remote's OK acts on it. */
    private fun drawUpdate(canvas: Canvas) {
        val right = 1880f
        val y = 400f
        val build = "Build ${updates.currentBuild}"
        val (msg, highlight) = when (updates.phase) {
            UpdateManager.Phase.IDLE, UpdateManager.Phase.CHECKING -> "$build  ·  checking for updates..." to false
            UpdateManager.Phase.UP_TO_DATE -> "$build  ·  up to date" to false
            UpdateManager.Phase.AVAILABLE ->
                "Update ready: build ${updates.latestBuild}  ·  press OK on the remote" to true
            UpdateManager.Phase.NEEDS_PERMISSION ->
                "Press OK, allow CouchBox to install apps, then come back" to true
            UpdateManager.Phase.DOWNLOADING -> "Downloading update... ${updates.progress}%" to false
            UpdateManager.Phase.INSTALLING -> "Installing: confirm on the screen that opens" to false
            UpdateManager.Phase.ERROR -> "${(updates.message ?: "Update error").take(60)}  ·  OK to retry" to true
        }
        val p = if (highlight) bold else text
        p.textSize = 26f
        val w = p.measureText(msg)
        if (highlight) {
            fill.color = accent
            fill.alpha = 255
            canvas.drawRoundRect(right - w - 24f, y - 34f, right + 4f, y + 14f, 14f, 14f, fill)
            label(canvas, msg, right - w - 10f, y, 26f, bg, b = true)
        } else {
            label(canvas, msg, right - w, y, 26f, quiet)
        }
    }

    private fun drawCrash(canvas: Canvas, crash: String) {
        val lines = crash.lines().take(9)
        val top = 470f
        fill.color = Color.argb(200, 60, 0, 0)
        canvas.drawRect(1100f, top, 1880f, top + 40f + lines.size * 28f, fill)
        label(canvas, "Last run crashed. Please send a photo of this:", 1115f, top + 30f, 22f, colors[0], b = true)
        var y = top + 58f
        for (l in lines) {
            label(canvas, l.take(70), 1115f, y, 18f, ink)
            y += 28f
        }
    }

    private fun drawDebug(canvas: Canvas, players: List<app.couchbox.core.PlayerView>) {
        val rowH = 36f
        val top = 1080f - 60f - rowH * (players.size + 1)
        fill.color = panel
        canvas.drawRect(40f, top - 50f, 1580f, 1040f, fill)
        label(
            canvas,
            "DEBUG  ·  OK on the TV remote or B on a phone hides this  ·  ${fps.toInt()} fps  ·  faint dot = raw tilt, big dot = smoothed",
            60f, top - 14f, 22f, quiet,
        )
        val cols = floatArrayOf(60f, 110f, 400f, 640f, 780f, 920f, 1030f, 1150f, 1270f, 1400f)
        val heads = listOf("P", "Name", "Ping med / last", "Pkts/s", "Dropped", "Late", "Roll", "Pitch", "Gyro", "Age")
        var y = top + rowH - 8f
        for (i in heads.indices) label(canvas, heads[i], cols[i], y, 22f, quiet)
        for (p in players) {
            y += rowH
            val med = if (p.pingMedianMs >= 0) p.pingMedianMs.toString() else "-"
            val last = if (p.pingLastMs >= 0) p.pingLastMs.toString() else "-"
            val vals = listOf(
                (p.slot + 1).toString(),
                p.name.take(18),
                "$med / $last ms",
                p.pps.toString(),
                p.dropped.toString(),
                p.late.toString(),
                String.format(java.util.Locale.ROOT, "%+.1f°", p.roll),
                String.format(java.util.Locale.ROOT, "%+.1f°", p.pitch),
                String.format(java.util.Locale.ROOT, "%.2f", p.gyro),
                "${p.ageMs} ms",
            )
            for (i in vals.indices) {
                label(canvas, vals[i], cols[i], y, 24f, if (i == 0) colors[p.slot % colors.size] else ink)
            }
        }
    }
}
