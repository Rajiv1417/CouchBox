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
import android.view.MotionEvent
import android.view.View
import app.couchbox.core.Game
import app.couchbox.core.PlayerView
import app.couchbox.core.Proto
import app.couchbox.core.TvServer
import app.couchbox.core.maze.Levels
import app.couchbox.core.maze.MazeGame
import app.couchbox.updater.UpdateManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Draws the home screen (through [HomePainter]), Marble Maze and Gubbare.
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

    // The same colours and lettering as the home screen, so every screen feels like one app.
    private val ink = Color.parseColor("#1B1F63")
    private val quiet = Color.parseColor("#5B5F8A")
    private val accent = Color.parseColor("#B4460A")
    private val grey = Color.parseColor("#737380")
    private val colors = intArrayOf(
        Color.parseColor("#FF5A5F"),
        Color.parseColor("#3FA7FF"),
        Color.parseColor("#FFD23F"),
        Color.parseColor("#3FD17A"),
    )

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.createFromAsset(context.assets, "baloo.ttf") }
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
    private val home = HomePainter(context)
    private val oval = RectF()
    private val path = Path()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    /** What OK does right now; set by the activity. */
    var onOk: () -> Unit = {}
    private var downX = 0f
    private var downY = 0f

    /** The Magic Remote's arrow clicks as a touch: on a poster or button it does what OK does there. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.x
            downY = e.y
        }
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        if (abs(e.x - downX) + abs(e.y - downY) > height * 0.05f) return true   // a swipe
        if (controller.screen != GameController.Screen.LOBBY) {
            onOk()
            return true
        }
        val scale = min(width / 1920f, height / 1080f)
        when (val t = home.hit((e.x - (width - 1920f * scale) / 2f) / scale, (e.y - (height - 1080f * scale) / 2f) / scale)) {
            is Game -> {
                val open = home.inView(t)
                controller.focusOn(t)
                if (open) onOk()
            }
            is GameController.Setting -> {
                controller.focusOn(t)
                onOk()
            }
        }
        return true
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

        canvas.drawColor(HomePainter.EDGE)
        val scale = min(width / 1920f, height / 1080f)
        canvas.save()
        canvas.translate((width - 1920f * scale) / 2f, (height - 1080f * scale) / 2f)
        canvas.scale(scale, scale)
        when (controller.screen) {
            GameController.Screen.MAZE -> drawMaze(canvas, players)
            GameController.Screen.BALLOONS -> drawBalloons(canvas, players)
            GameController.Screen.LOBBY -> drawLobby(canvas, players, dt)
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

    private fun drawLobby(canvas: Canvas, players: List<PlayerView>, dt: Float) {
        // When a new build turns up, put the remote's focus on the update button.
        val phase = updates.phase
        if (phase == UpdateManager.Phase.AVAILABLE && lastUpdatePhase != UpdateManager.Phase.AVAILABLE) controller.focusUpdate()
        lastUpdatePhase = phase

        val (updateTitle, primary, updateStatus) = updateText()
        val wifiOn = CursorService.isEnabledCached(context)
        val keys = KeyService.state(context)
        home.draw(
            canvas,
            HomeState(
                roomCode = server.roomCode.toString(),
                address = address,
                error = server.bindError?.let { "UDP port ${Proto.PORT}: $it" },
                players = players,
                game = controller.focusGame,
                setting = controller.focusSetting,
                clock = clockFormat.format(Date()),
                updateTitle = updateTitle,
                updatePrimary = primary,
                wifiOn = wifiOn,
                keysOn = keys == 2,
                status = statusLine(updateStatus, wifiOn, keys, players.isEmpty()),
            ),
            dt,
        )
        if (server.debugVisible) {
            drawTiltDots(canvas, players)
            drawDebug(canvas, players)
        }
    }

    /** With the debug panel open (B on a phone): a crosshair and each phone's raw and smoothed tilt. */
    private fun drawTiltDots(canvas: Canvas, players: List<PlayerView>) {
        val cx = 960f
        val cy = 540f
        fill.color = Color.argb(60, 27, 31, 99)
        canvas.drawRect(cx - 1f, 40f, cx + 1f, 1040f, fill)
        canvas.drawRect(40f, cy - 1f, 1880f, cy + 1f, fill)
        for (p in players) {
            if (!p.hasInput) continue
            val c = if (p.frozen) grey else colors[p.slot % colors.size]
            fill.color = c
            fill.alpha = 90
            canvas.drawCircle(cx + p.rawX * 900f, cy + p.rawY * 480f, 10f, fill)
            fill.alpha = 255
            val x = cx + p.x * 900f
            val y = cy + p.y * 480f
            canvas.drawCircle(x, y, 34f + 16f * p.pulse, fill)
            label(canvas, (p.slot + 1).toString(), x - 10f, y + 12f, 34f, ink, b = true)
        }
    }

    /** The update button: its title, whether it wants attention, and the line under it. */
    private fun updateText(): Triple<String, Boolean, String> {
        val cur = updates.currentBuild
        val latest = updates.latestBuild
        return when (updates.phase) {
            UpdateManager.Phase.IDLE, UpdateManager.Phase.CHECKING -> Triple("Check ho raha hai", false, "Build $cur")
            UpdateManager.Phase.UP_TO_DATE -> Triple("Update check", false, "Build $cur  ·  sabse naya")
            UpdateManager.Phase.AVAILABLE -> Triple("Update karo", true, "Naya build $latest taiyar hai (abhi $cur)  ·  OK dabao")
            UpdateManager.Phase.NEEDS_PERMISSION -> Triple("Update allow karo", true, "OK dabao, CouchBox ko install karne do, phir Back dabao")
            UpdateManager.Phase.DOWNLOADING -> Triple("Download ${updates.progress}%", false, "Build $cur")
            UpdateManager.Phase.INSTALLING -> Triple("Install ho raha hai", false, "Jo screen khule us par haan karo")
            UpdateManager.Phase.ERROR ->
                Triple(if (latest > cur) "Dobara update" else "Update check", latest > cur, (updates.message ?: "Update nahi hua").take(90))
        }
    }

    /** The line at the bottom, about whatever the remote is on. */
    private fun statusLine(updateStatus: String, wifiOn: Boolean, keys: Int, noPhone: Boolean): String {
        controller.focusGame?.let { g ->
            return if (noPhone && g == Game.MAZE) "${g.title}: pehle phone jodo" else "${g.title}: ${g.tag}  ·  OK dabao, ya phone par tap karo"
        }
        val phones = CursorService.phones
        return when (controller.focusSetting) {
            GameController.Setting.PAIR -> controller.pairStatus ?: "Phone ko Bluetooth se jodo (ek baar). Wi-Fi zyada aasaan hai"
            GameController.Setting.KEYS -> controller.keysStatus ?: when (keys) {
                2 -> "On hai: phone ke arrows, OK aur scroll har app mein chalte hain, YouTube mein bhi"
                1 -> "Bas ek kadam aur: OK dabao aur CouchBox keyboard chuno"
                else -> "YouTube jaise apps mein phone se arrows chalane ke liye. OK dabao"
            }
            GameController.Setting.WIFI -> when {
                wifiOn && phones > 0 -> "Wi-Fi remote: $phones phone juda hua"
                wifiOn -> "Wi-Fi remote On hai: phone par Magic Remote kholo"
                else -> controller.wifiStatus ?: "Phone ko TV ka Magic Remote banao. On karne ke liye OK dabao"
            }
            else -> updateStatus
        }.take(110)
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
        home.drawBackground(canvas)
        val level = g.level
        val me = players.firstOrNull { it.slot == controller.controllerSlot }
        val myColor = colors[(if (controller.controllerSlot >= 0) controller.controllerSlot else 0) % colors.size]

        // HUD.
        label(canvas, "Level ${controller.levelIndex + 1}/${Levels.all.size}  ·  ${level.name}", 160f, 72f, 40f, ink, b = true)
        val best = controller.best(controller.levelIndex)
        label(canvas, if (best > 0f) "Best ${formatTime(best)}" else "Abhi koi record nahi", 160f, 114f, 26f, quiet)
        centered(canvas, formatTime(g.elapsed), 100f, 64f, accent, b = true)
        val who = me?.name ?: "phone ka intezaar"
        bold.textSize = 28f
        val whoW = bold.measureText(who)
        fill.color = myColor
        fill.alpha = 255
        canvas.drawCircle(1760f - whoW - 26f, 62f, 12f, fill)
        label(canvas, who, 1760f - whoW, 72f, 28f, ink, b = true)
        val falls = "Gire ${g.falls}"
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
        fill.color = Color.argb(150, 255, 255, 255)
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
            fill.alpha = 255   // the shadow's faint colour would show through the ball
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
            me == null -> overlay(canvas, "Phone ka intezaar", "Phone par CouchBox kholo aur TV se jodo", null)
            me.frozen -> overlay(canvas, "Phone ka signal gaya", "Wi-Fi dekho; phone aate hi game chalega", null)
            me.paused -> overlay(canvas, "Ruka hua hai", "Chalane ke liye phone par Pause dabao", null)
            g.state == MazeGame.State.INTRO -> overlay(canvas, "Level ${controller.levelIndex + 1}", level.name, "Phone jhukao, goli ko hare nishan tak le jao")
            g.state == MazeGame.State.DONE -> {
                val res = controller.result
                if (controller.allDone) {
                    overlay(
                        canvas,
                        "Saare ${Levels.all.size} levels poore!",
                        "Total ${formatTime(controller.totalTime)}",
                        "Phone par A, ya OK: dobara khelo   ·   Back: home",
                    )
                } else if (res != null) {
                    overlay(
                        canvas,
                        "Shabash! ${formatTime(res.seconds)}",
                        if (res.newBest) "Naya record!" else "Best ${formatTime(res.best)}",
                        "Phone par A, ya OK: agla level   ·   Back: home",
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
            val msg = "Chidiya udane ke liye phone jodo"
            label(canvas, msg, 960f - bold.measureText(msg) / 2f, 1010f, 34f, Color.parseColor("#1F3A5F"), b = true)
        }
        label(canvas, "Back: home", 40f, 1050f, 22f, Color.argb(150, 20, 50, 80))
    }

    private fun overlay(canvas: Canvas, title: String, line: String, hint: String?) {
        fill.color = Color.argb(60, 27, 31, 99)
        canvas.drawRoundRect(554f, 422f, 1366f, if (hint != null) 702f else 652f, 40f, 40f, fill)
        fill.color = Color.WHITE
        canvas.drawRoundRect(560f, 420f, 1360f, if (hint != null) 690f else 640f, 34f, 34f, fill)
        centered(canvas, title, 515f, 58f, ink, b = true)
        centered(canvas, line, 580f, 32f, accent)
        if (hint != null) centered(canvas, hint, 645f, 24f, quiet)
    }

    private fun drawCrash(canvas: Canvas, crash: String) {
        val lines = crash.lines().take(9)
        val top = 700f
        fill.color = Color.parseColor("#FFE3E3")
        canvas.drawRect(1100f, top, 1880f, top + 40f + lines.size * 28f, fill)
        label(canvas, "Pichhli baar app band ho gaya tha. Iski photo bhej do:", 1115f, top + 30f, 22f, colors[0], b = true)
        var y = top + 58f
        for (l in lines) {
            label(canvas, l.take(70), 1115f, y, 18f, ink)
            y += 28f
        }
    }

    private fun drawDebug(canvas: Canvas, players: List<app.couchbox.core.PlayerView>) {
        val rowH = 36f
        val top = 1080f - 60f - rowH * (players.size + 1)
        fill.color = Color.argb(240, 255, 255, 255)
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
