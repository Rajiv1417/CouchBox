package app.couchbox.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import app.couchbox.core.PlayerView
import app.couchbox.core.Proto
import app.couchbox.core.TvServer
import app.couchbox.core.maze.Levels
import app.couchbox.core.maze.MazeGame
import app.couchbox.updater.UpdateManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Draws the lobby (join info, players, tilt dots, game card) and Marble Maze.
 * Everything is laid out on a 1920x1080 design canvas and scaled to the real screen.
 */
@SuppressLint("ViewConstructor")
class GameView(
    context: Context,
    private val server: TvServer,
    private val address: String,
    private val lastCrash: String?,
    private val updates: UpdateManager,
    private val controller: GameController,
) : View(context) {

    private val bg = Color.parseColor("#14161C")
    private val ink = Color.parseColor("#E8EAF0")
    private val quiet = Color.parseColor("#8A90A0")
    private val accent = Color.parseColor("#FFD23F")
    private val good = Color.parseColor("#3FD17A")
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
    private var clock = 0f
    private var lastUpdatePhase: UpdateManager.Phase? = null
    private val clockFormat = SimpleDateFormat("h:mm a", Locale.ENGLISH)

    // Marble Maze colours
    private val wood = Color.parseColor("#C99A5E")
    private val woodLine = Color.argb(28, 90, 50, 20)
    private val frame = Color.parseColor("#4A2E16")
    private val wall = Color.parseColor("#5B3A1E")
    private val wallTop = Color.parseColor("#7C5230")
    private val holeRim = Color.parseColor("#3A2410")
    private val holeInside = Color.parseColor("#0B0704")
    private val goalColor = Color.parseColor("#3FD17A")

    // Gubbare colours
    private val balloonColors = intArrayOf(
        Color.parseColor("#FF5A5F"),
        Color.parseColor("#3FA7FF"),
        Color.parseColor("#FFD23F"),
        Color.parseColor("#3FD17A"),
        Color.parseColor("#A77BFF"),
        Color.parseColor("#FF9F43"),
    )
    private val skyPaint = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, 1080f, Color.parseColor("#6EC3F4"), Color.parseColor("#D4EEFC"), Shader.TileMode.CLAMP)
    }
    private val oval = RectF()
    private val path = Path()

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
        val players = server.snapshot()
        controller.update(dt, players)
        clock += dt

        canvas.drawColor(bg)
        val scale = min(width / 1920f, height / 1080f)
        canvas.save()
        canvas.translate((width - 1920f * scale) / 2f, (height - 1080f * scale) / 2f)
        canvas.scale(scale, scale)
        when (controller.screen) {
            GameController.Screen.MAZE -> drawMaze(canvas, players)
            GameController.Screen.BALLOONS -> drawBalloons(canvas, players)
            GameController.Screen.LOBBY -> drawLobby(canvas, players)
        }
        if (lastCrash != null) drawCrash(canvas, lastCrash)
        canvas.restore()

        postInvalidateOnAnimation()
    }

    private fun label(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, b: Boolean = false) {
        val p = if (b) bold else text
        p.textSize = size
        p.color = color
        canvas.drawText(s, x, y, p)
    }

    private fun drawLobby(canvas: Canvas, players: List<PlayerView>) {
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
                label(canvas, "On the phone, open CouchBox:", 60f, 340f, 24f, quiet)
                label(canvas, "it finds this TV; type the room code once.", 60f, 372f, 24f, quiet)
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

        // When a new build turns up, put the remote's focus on the update button.
        val phase = updates.phase
        if (phase == UpdateManager.Phase.AVAILABLE && lastUpdatePhase != UpdateManager.Phase.AVAILABLE) {
            controller.lobbyFocus = GameController.Focus.UPDATE
        }
        lastUpdatePhase = phase

        drawMazeCard(canvas, players)
        drawBalloonCard(canvas, players)
        drawPartyCard(canvas)
        drawUpdateButton(canvas)
        drawPairButton(canvas)
        if (server.debugVisible) drawDebug(canvas, players)
    }

    // ------------------------------------------------------------ lobby game card

    private fun cardBase(canvas: Canvas, top: Float): Float {
        val left = 640f
        fill.color = Color.parseColor("#232733")
        fill.alpha = 235
        canvas.drawRoundRect(left, top, left + 660f, top + 160f, 22f, 22f, fill)
        fill.alpha = 255
        return left
    }

    private fun cardText(canvas: Canvas, left: Float, top: Float, title: String, sub: String, focus: GameController.Focus, players: List<PlayerView>, needsPhone: Boolean) {
        label(canvas, title, left + 170f, top + 58f, 38f, ink, b = true)
        label(canvas, sub, left + 170f, top + 96f, 23f, quiet)
        val focused = controller.lobbyFocus == focus
        val hint = when {
            needsPhone && players.isEmpty() -> "Connect a phone to play"
            focused -> "Press A on the phone or OK on the remote"
            else -> "Arrow keys to choose"
        }
        label(canvas, hint, left + 170f, top + 136f, 24f, if (focused && !(needsPhone && players.isEmpty())) accent else quiet, b = focused)
        if (focused) focusRing(canvas, left, top, left + 660f, top + 160f, 22f)
    }

    private fun drawMazeCard(canvas: Canvas, players: List<PlayerView>) {
        val top = 40f
        val left = cardBase(canvas, top)
        fill.color = wood
        canvas.drawRoundRect(left + 22f, top + 22f, left + 138f, top + 138f, 16f, 16f, fill)
        fill.color = holeInside
        canvas.drawCircle(left + 104f, top + 104f, 15f, fill)
        fill.color = Color.parseColor("#D9DDE4")
        canvas.drawCircle(left + 58f, top + 60f, 17f, fill)
        cardText(canvas, left, top, "Marble Maze", "${Levels.all.size} levels  ·  tilt the board, dodge the holes", GameController.Focus.MAZE, players, needsPhone = true)
    }

    private fun drawBalloonCard(canvas: Canvas, players: List<PlayerView>) {
        val top = 216f
        val left = cardBase(canvas, top)
        fill.color = Color.parseColor("#9ED8F7")
        canvas.drawRoundRect(left + 22f, top + 22f, left + 138f, top + 138f, 16f, 16f, fill)
        drawBalloonShape(canvas, left + 56f, top + 66f, 24f, balloonColors[0], 0f)
        drawBalloonShape(canvas, left + 102f, top + 56f, 22f, balloonColors[2], 0f)
        drawBalloonShape(canvas, left + 84f, top + 98f, 20f, balloonColors[1], 0f)
        cardText(canvas, left, top, "Gubbare", "For little ones  ·  fly the bird, pop balloons", GameController.Focus.BALLOONS, players, needsPhone = false)
    }

    /** Party Games sits under the join info on the left; it needs no CouchBox phone. */
    private fun drawPartyCard(canvas: Canvas) {
        val left = 60f
        val top = 404f
        val right = 600f
        val bottom = 564f
        fill.color = Color.parseColor("#232733")
        fill.alpha = 235
        canvas.drawRoundRect(left, top, right, bottom, 22f, 22f, fill)
        fill.alpha = 255
        // A small Ludo board.
        val bx = left + 22f
        val by = top + 22f
        fill.color = Color.parseColor("#FFFAF0")
        canvas.drawRoundRect(bx, by, bx + 116f, by + 116f, 16f, 16f, fill)
        for (i in 0..3) {
            val x = bx + 10f + (i % 2) * 54f
            val y = by + 10f + (i / 2) * 54f
            fill.color = colors[i]
            canvas.drawRoundRect(x, y, x + 42f, y + 42f, 9f, 9f, fill)
            fill.color = Color.WHITE
            canvas.drawCircle(x + 21f, y + 21f, 10f, fill)
        }
        label(canvas, "Party Games", left + 160f, top + 58f, 38f, ink, b = true)
        label(canvas, "Ludo, Carrom, Teen Patti, Chess...", left + 160f, top + 96f, 22f, quiet)
        val focused = controller.lobbyFocus == GameController.Focus.PARTY
        label(canvas, if (focused) "Press OK, then phones scan the QR" else "Up to 8 phones join by QR", left + 160f, top + 136f, 22f, if (focused) accent else quiet, b = focused)
        if (focused) focusRing(canvas, left, top, right, bottom, 22f)
    }

    private fun focusRing(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float) {
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 5f
        fill.color = Color.WHITE
        canvas.drawRoundRect(l - 7f, t - 7f, r + 7f, b + 7f, radius + 7f, radius + 7f, fill)
        fill.style = Paint.Style.FILL
    }

    /**
     * The update button under the game card. Arrow keys on the remote move focus here;
     * OK checks for updates, installs a ready one, or opens the install permission.
     */
    private fun drawUpdateButton(canvas: Canvas) {
        val left = 640f
        val right = 1300f
        val top = 404f
        val bottom = 470f
        val cur = updates.currentBuild
        val latest = updates.latestBuild
        val checked = if (updates.lastCheckMs > 0) "checked ${clockFormat.format(Date(updates.lastCheckMs))}" else "not checked yet"
        val (title, primary, status) = when (updates.phase) {
            UpdateManager.Phase.IDLE, UpdateManager.Phase.CHECKING ->
                Triple("Checking for updates...", false, "Build $cur")
            UpdateManager.Phase.UP_TO_DATE ->
                Triple("Check for updates", false, "Build $cur  ·  up to date  ·  $checked")
            UpdateManager.Phase.AVAILABLE ->
                Triple("Install update: build $latest", true, "Build $cur now  ·  build $latest is ready  ·  press OK")
            UpdateManager.Phase.NEEDS_PERMISSION ->
                Triple("Allow CouchBox to install updates", true, "Press OK, switch it on, then press Back to return")
            UpdateManager.Phase.DOWNLOADING ->
                Triple("Downloading... ${updates.progress}%", false, "Build $cur")
            UpdateManager.Phase.INSTALLING ->
                Triple("Installing...", false, "Confirm on the screen that opens")
            UpdateManager.Phase.ERROR ->
                Triple(if (latest > cur) "Retry update" else "Check for updates", true, (updates.message ?: "Update error").take(70))
        }
        fill.color = if (primary) accent else Color.parseColor("#232733")
        fill.alpha = 255
        canvas.drawRoundRect(left, top, right, bottom, 33f, 33f, fill)
        val p = bold
        p.textSize = 28f
        label(canvas, title, (left + right) / 2f - p.measureText(title) / 2f, top + 43f, 28f, if (primary) bg else ink, b = true)
        if (controller.lobbyFocus == GameController.Focus.UPDATE) focusRing(canvas, left, top, right, bottom, 33f)
        text.textSize = 22f
        label(canvas, status, (left + right) / 2f - text.measureText(status) / 2f, bottom + 34f, 22f, quiet)
        text.textSize = 20f
        val keys = "Arrow keys: move  ·  OK: select"
        label(canvas, keys, (left + right) / 2f - text.measureText(keys) / 2f, bottom + 62f, 20f, Color.argb(140, 138, 144, 160))
    }

    // ------------------------------------------------------------ Marble Maze

    private fun formatTime(sec: Float): String {
        val s = if (sec < 0f) 0f else sec
        val m = (s / 60f).toInt()
        val rest = s - m * 60
        return if (m > 0) String.format(Locale.ROOT, "%d:%04.1f", m, rest) else String.format(Locale.ROOT, "%.1f s", rest)
    }

    private fun centered(canvas: Canvas, s: String, y: Float, size: Float, color: Int, b: Boolean = false) {
        val p = if (b) bold else text
        p.textSize = size
        label(canvas, s, 960f - p.measureText(s) / 2f, y, size, color, b)
    }

    private fun drawMaze(canvas: Canvas, players: List<PlayerView>) {
        val g = controller.maze ?: return
        val level = g.level
        val me = players.firstOrNull { it.slot == controller.controllerSlot }
        val myColor = colors[(if (controller.controllerSlot >= 0) controller.controllerSlot else 0) % colors.size]

        // HUD.
        label(canvas, "Level ${controller.levelIndex + 1}/${Levels.all.size}  ·  ${level.name}", 160f, 72f, 40f, ink, b = true)
        val best = controller.best(controller.levelIndex)
        label(canvas, if (best > 0f) "Best ${formatTime(best)}" else "No best time yet", 160f, 114f, 26f, quiet)
        centered(canvas, formatTime(g.elapsed), 100f, 64f, accent, b = true)
        val who = me?.name ?: "waiting for a phone"
        bold.textSize = 28f
        val whoW = bold.measureText(who)
        fill.color = myColor
        fill.alpha = 255
        canvas.drawCircle(1760f - whoW - 26f, 62f, 12f, fill)
        label(canvas, who, 1760f - whoW, 72f, 28f, ink, b = true)
        val falls = "Falls ${g.falls}"
        text.textSize = 26f
        label(canvas, falls, 1760f - text.measureText(falls), 114f, 26f, quiet)
        if (server.debugVisible && me != null) {
            val ping = if (me.pingMedianMs >= 0) "${me.pingMedianMs} ms" else "-"
            label(
                canvas,
                String.format(
                    Locale.ROOT,
                    "ping %s  ·  %d pkts/s  ·  dropped %d  ·  tilt %+.1f° / %+.1f°  ·  %d fps  ·  B hides",
                    ping, me.pps, me.dropped, me.roll, me.pitch, fps.toInt(),
                ),
                160f, 150f, 20f, quiet,
            )
        }

        // Board, shaken a little after hard hits and falls.
        val ox = (1920f - g.boardWidth) / 2f
        val oy = 170f
        canvas.save()
        if (controller.shake > 0f) {
            val amp = controller.shake * 10f
            canvas.translate((Random.nextFloat() * 2f - 1f) * amp, (Random.nextFloat() * 2f - 1f) * amp)
        }
        canvas.translate(ox, oy)
        val c = g.cell

        fill.color = frame
        fill.alpha = 255
        canvas.drawRoundRect(-14f, -14f, g.boardWidth + 14f, g.boardHeight + 14f, 18f, 18f, fill)
        fill.color = wood
        canvas.drawRect(0f, 0f, g.boardWidth, g.boardHeight, fill)
        fill.color = woodLine
        var gy = 18f
        while (gy < g.boardHeight) {
            canvas.drawRect(0f, gy, g.boardWidth, gy + 3f, fill)
            gy += 37f
        }

        for (cy in 0 until level.rowCount) {
            for (cx in 0 until level.cols) {
                if (!level.isWall(cx, cy)) continue
                val l = cx * c
                val t = cy * c
                fill.color = wall
                canvas.drawRect(l, t, l + c, t + c, fill)
                if (!level.isWall(cx, cy - 1)) {
                    fill.color = wallTop
                    canvas.drawRect(l, t, l + c, t + 10f, fill)
                }
            }
        }

        for (h in g.holes) {
            fill.color = holeRim
            canvas.drawCircle(h[0], h[1], g.holeRadius + 5f, fill)
            fill.color = holeInside
            canvas.drawCircle(h[0], h[1], g.holeRadius, fill)
        }

        // Start ring and pulsing goal.
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 4f
        fill.color = Color.argb(110, 255, 255, 255)
        canvas.drawCircle(g.startX, g.startY, c * 0.36f, fill)
        fill.color = goalColor
        canvas.drawCircle(g.goalX, g.goalY, c * 0.36f + 6f * (1f + sin(clock * 5f)), fill)
        fill.style = Paint.Style.FILL
        fill.color = goalColor
        fill.alpha = 200
        canvas.drawCircle(g.goalX, g.goalY, c * 0.3f, fill)
        fill.alpha = 255

        // Marble: shadow, metal ball, player's colour ring. Shrinks while falling.
        val r = g.radius * (1f - 0.75f * g.fallProgress)
        if (r > 1f) {
            fill.color = Color.argb((70 * (1f - g.fallProgress)).toInt(), 0, 0, 0)
            canvas.drawCircle(g.x + 5f, g.y + 7f, r, fill)
            fill.shader = RadialGradient(
                g.x - r * 0.35f, g.y - r * 0.35f, r * 1.3f,
                intArrayOf(Color.WHITE, Color.parseColor("#B8BEC8"), Color.parseColor("#4A505C")),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(g.x, g.y, r, fill)
            fill.shader = null
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = 3f
            fill.color = myColor
            canvas.drawCircle(g.x, g.y, r + 2f, fill)
            fill.style = Paint.Style.FILL
        }
        canvas.restore()

        // Messages over the board.
        when {
            me == null -> overlay(canvas, "Waiting for a phone", "Connect CouchBox on a phone, then press A", null)
            me.frozen -> overlay(canvas, "Lost the phone", "Check the Wi-Fi; the game carries on when it is back", null)
            me.paused -> overlay(canvas, "Paused", "Press Pause on the phone to carry on", null)
            g.state == MazeGame.State.INTRO -> overlay(canvas, "Level ${controller.levelIndex + 1}", level.name, "Tilt to roll the marble to the green goal")
            g.state == MazeGame.State.DONE -> {
                val res = controller.result
                if (controller.allDone) {
                    overlay(
                        canvas,
                        "Saare ${Levels.all.size} levels poore!",
                        "Total ${formatTime(controller.totalTime)}",
                        "A on the phone or OK: play again   ·   Back: lobby",
                    )
                } else if (res != null) {
                    overlay(
                        canvas,
                        "Shabash! ${formatTime(res.seconds)}",
                        if (res.newBest) "New best time!" else "Best ${formatTime(res.best)}",
                        "A on the phone or OK: next level   ·   Back: lobby",
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------ Gubbare

    /** A balloon: body, shine, knot and a swaying string. */
    private fun drawBalloonShape(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, sway: Float) {
        // string
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = maxOf(2f, r * 0.05f)
        fill.color = Color.argb(150, 80, 80, 90)
        path.reset()
        path.moveTo(x, y + r * 1.08f)
        path.quadTo(x + sway * r * 0.4f, y + r * 1.7f, x - sway * r * 0.2f, y + r * 2.4f)
        canvas.drawPath(path, fill)
        fill.style = Paint.Style.FILL
        // knot
        fill.color = color
        path.reset()
        path.moveTo(x, y + r * 0.98f)
        path.lineTo(x - r * 0.14f, y + r * 1.14f)
        path.lineTo(x + r * 0.14f, y + r * 1.14f)
        path.close()
        canvas.drawPath(path, fill)
        // body
        oval.set(x - r * 0.86f, y - r, x + r * 0.86f, y + r)
        canvas.drawOval(oval, fill)
        // shine
        fill.color = Color.argb(110, 255, 255, 255)
        oval.set(x - r * 0.52f, y - r * 0.68f, x - r * 0.16f, y - r * 0.12f)
        canvas.drawOval(oval, fill)
    }

    private fun drawBird(canvas: Canvas, b: GameController.BirdState, color: Int) {
        val r = 60f
        canvas.save()
        canvas.translate(b.x, b.y)
        canvas.scale(b.facing, 1f)
        // shadow-free, friendly round bird
        fill.color = color
        canvas.drawCircle(0f, 0f, r, fill)
        fill.color = Color.argb(90, 255, 255, 255)
        canvas.drawCircle(6f, 18f, r * 0.55f, fill)
        // flapping wing
        val flap = sin(clock * 14f) * 0.5f + 0.5f
        fill.color = Color.argb(255, (Color.red(color) * 0.8f).toInt(), (Color.green(color) * 0.8f).toInt(), (Color.blue(color) * 0.8f).toInt())
        oval.set(-r * 0.75f, -r * 0.15f - flap * 22f, r * 0.05f, r * 0.35f - flap * 10f)
        canvas.drawOval(oval, fill)
        // eye
        fill.color = Color.WHITE
        canvas.drawCircle(r * 0.32f, -r * 0.25f, r * 0.24f, fill)
        fill.color = Color.parseColor("#1B1B1F")
        canvas.drawCircle(r * 0.38f, -r * 0.25f, r * 0.12f, fill)
        // beak
        fill.color = Color.parseColor("#FF9F1C")
        path.reset()
        path.moveTo(r * 0.82f, -r * 0.08f)
        path.lineTo(r * 1.22f, r * 0.06f)
        path.lineTo(r * 0.82f, r * 0.2f)
        path.close()
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        path.reset()
        for (i in 0 until 10) {
            val a = -Math.PI / 2 + i * Math.PI / 5
            val rr = if (i % 2 == 0) r else r * 0.45f
            val px = cx + (cos(a) * rr).toFloat()
            val py = cy + (sin(a) * rr).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        fill.color = color
        canvas.drawPath(path, fill)
    }

    private fun drawBalloons(canvas: Canvas, players: List<PlayerView>) {
        val g = controller.balloons ?: return

        // Sky, sun, drifting clouds, grass.
        canvas.drawRect(0f, 0f, 1920f, 1080f, skyPaint)
        fill.color = Color.argb(70, 255, 230, 120)
        canvas.drawCircle(1720f, 170f, 120f, fill)
        fill.color = Color.parseColor("#FFD84D")
        canvas.drawCircle(1720f, 170f, 78f, fill)
        fill.color = Color.argb(230, 255, 255, 255)
        for (i in 0 until 4) {
            val span = 2320f
            val cx = ((i * 610f + clock * (14f + i * 5f)) % span) - 200f
            val cy = 150f + (i % 2) * 140f
            canvas.drawCircle(cx, cy, 52f, fill)
            canvas.drawCircle(cx + 58f, cy - 22f, 64f, fill)
            canvas.drawCircle(cx + 124f, cy, 50f, fill)
            canvas.drawRoundRect(cx - 40f, cy, cx + 160f, cy + 46f, 23f, 23f, fill)
        }
        fill.color = Color.parseColor("#7CCB55")
        oval.set(-200f, 990f, 900f, 1240f)
        canvas.drawOval(oval, fill)
        oval.set(700f, 1000f, 2150f, 1260f)
        canvas.drawOval(oval, fill)
        fill.color = Color.parseColor("#62B544")
        canvas.drawRect(0f, 1050f, 1920f, 1080f, fill)

        // Balloons.
        for (b in g.balloons) {
            drawBalloonShape(canvas, b.x, b.y, b.radius, balloonColors[b.colorIndex % balloonColors.size], sin(clock * 1.3f + b.swayPhase))
        }

        // Pops: a ring and confetti flying out.
        for (fx in controller.pops) {
            val t = fx.age
            val a = ((1f - t / 0.9f) * 255).toInt().coerceIn(0, 255)
            val col = balloonColors[fx.colorIndex % balloonColors.size]
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = 8f
            fill.color = col
            fill.alpha = a
            canvas.drawCircle(fx.x, fx.y, 40f + t * 220f, fill)
            fill.style = Paint.Style.FILL
            for (i in 0 until 12) {
                val ang = i * Math.PI / 6 + fx.colorIndex
                val d = t * 380f
                val px = fx.x + (cos(ang) * d).toFloat()
                val py = fx.y + (sin(ang) * d).toFloat() + t * t * 500f
                fill.color = balloonColors[(i + fx.colorIndex) % balloonColors.size]
                fill.alpha = a
                canvas.drawRect(px - 7f, py - 7f, px + 7f, py + 7f, fill)
            }
            fill.alpha = 255
        }

        // Birds, one per phone.
        for ((slot, b) in controller.birds) drawBird(canvas, b, colors[slot % colors.size])

        // Score: a big star and a number, no reading needed.
        val score = g.popped.toString()
        bold.textSize = 80f
        val scoreW = bold.measureText(score)
        val pillW = 130f + scoreW + 40f
        val pillL = 960f - pillW / 2f
        fill.color = Color.argb(215, 255, 255, 255)
        canvas.drawRoundRect(pillL, 30f, pillL + pillW, 152f, 61f, 61f, fill)
        drawStar(canvas, pillL + 72f, 92f, 50f, Color.parseColor("#FFC531"))
        label(canvas, score, pillL + 135f, 120f, 80f, Color.parseColor("#1F3A5F"), b = true)

        // Shabash! every ten balloons, with confetti rain.
        val age = controller.celebrateAge
        if (age >= 0f) {
            for (i in 0 until 90) {
                val px = (i * 211f + 37f) % 1920f + sin(age * 3f + i) * 30f
                val py = ((i * 97f) % 500f) - 300f + age * 520f
                fill.color = balloonColors[i % balloonColors.size]
                canvas.save()
                canvas.rotate(age * 200f + i * 23f, px, py)
                canvas.drawRect(px - 9f, py - 5f, px + 9f, py + 5f, fill)
                canvas.restore()
            }
            val pop = if (age < 0.35f) age / 0.35f else 1f
            val size = 120f * (0.6f + 0.4f * pop)
            bold.textSize = size
            val msg = "Shabash!"
            val w = bold.measureText(msg)
            label(canvas, msg, 960f - w / 2f + 5f, 520f + 6f, size, Color.argb(90, 0, 0, 0), b = true)
            label(canvas, msg, 960f - w / 2f, 520f, size, Color.parseColor("#FF5A5F"), b = true)
        }

        if (players.none { it.hasInput }) {
            bold.textSize = 34f
            val msg = "Connect a phone to fly the bird"
            label(canvas, msg, 960f - bold.measureText(msg) / 2f, 1010f, 34f, Color.parseColor("#1F3A5F"), b = true)
        }
        label(canvas, "Back: lobby", 40f, 1050f, 22f, Color.argb(150, 20, 50, 80))
    }

    private fun overlay(canvas: Canvas, title: String, line: String, hint: String?) {
        fill.color = Color.argb(185, 10, 12, 16)
        canvas.drawRoundRect(560f, 420f, 1360f, if (hint != null) 690f else 640f, 28f, 28f, fill)
        centered(canvas, title, 515f, 58f, ink, b = true)
        centered(canvas, line, 580f, 32f, accent)
        if (hint != null) centered(canvas, hint, 645f, 24f, quiet)
    }

    /** The Magic Remote buttons: Wi-Fi remote (cursor service), arrow keys (keyboard), Bluetooth. */
    private fun drawPairButton(canvas: Canvas) {
        val top = 566f
        val bottom = 618f
        val wifiOn = CursorService.isEnabledCached(context)
        val keys = KeyService.state(context)
        remoteButton(canvas, 640f, 850f, top, bottom, "Wi-Fi remote", GameController.Focus.WIFI, if (wifiOn) good else null)
        remoteButton(canvas, 865f, 1075f, top, bottom, "Arrow keys", GameController.Focus.KEYS, if (keys == 2) good else null)
        remoteButton(canvas, 1090f, 1300f, top, bottom, "Bluetooth", GameController.Focus.PAIR, null)

        val phones = CursorService.phones
        val status = when (controller.lobbyFocus) {
            GameController.Focus.PAIR -> controller.pairStatus ?: "Pair a phone over Bluetooth (one time). Wi-Fi is easier"
            GameController.Focus.KEYS -> controller.keysStatus ?: when (keys) {
                2 -> "On: arrows, OK and scroll from the phone work in every app (YouTube too)"
                1 -> "Switched on; press OK to make it the current keyboard"
                else -> "For YouTube & co: lets the phone press real arrow keys. Press OK to set up"
            }
            else -> when {
                wifiOn && phones > 0 -> "Wi-Fi remote: $phones phone${if (phones > 1) "s" else ""} connected"
                wifiOn -> "Wi-Fi remote is on: open Magic Remote on the phone"
                else -> controller.wifiStatus ?: "Phone as an LG-style Magic Remote over Wi-Fi: press OK to switch on"
            }
        }.take(90)
        text.textSize = 20f
        label(canvas, status, 970f - text.measureText(status) / 2f, bottom + 30f, 20f, quiet)
    }

    private fun remoteButton(canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float, title: String, focus: GameController.Focus, dot: Int?) {
        fill.color = Color.parseColor("#232733")
        fill.alpha = 255
        canvas.drawRoundRect(left, top, right, bottom, 26f, 26f, fill)
        bold.textSize = 22f
        val w = bold.measureText(title)
        var tx = (left + right) / 2f - w / 2f
        if (dot != null) {
            fill.color = dot
            canvas.drawCircle(tx - 4f, (top + bottom) / 2f, 8f, fill)
            tx += 10f
        }
        label(canvas, title, tx, top + 34f, 22f, ink, b = true)
        if (controller.lobbyFocus == focus) focusRing(canvas, left, top, right, bottom, 26f)
    }

    private fun drawCrash(canvas: Canvas, crash: String) {
        val lines = crash.lines().take(9)
        val top = 700f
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
            "DEBUG  ·  B on a phone hides this  ·  ${fps.toInt()} fps  ·  faint dot = raw tilt, big dot = smoothed",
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
