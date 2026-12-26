package app.couchbox.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import app.couchbox.core.Game
import app.couchbox.core.PlayerView
import app.couchbox.core.TvServer
import kotlin.math.max
import kotlin.math.min

/** Everything the home screen shows, so it can be drawn (and tested) without a server. */
class HomeState(
    val roomCode: String,
    val address: String,
    val error: String?,
    val players: List<PlayerView>,
    val game: Game?,
    val setting: GameController.Setting?,
    val clock: String,
    val updateTitle: String,
    val updatePrimary: Boolean,
    val wifiOn: Boolean,
    val keysOn: Boolean,
    val status: String,
)

/** Draws the TV home screen on a 1920x1080 canvas: every game, room code, players, settings. */
class HomePainter(context: Context) {
    companion object {
        val EDGE: Int = Color.parseColor("#E6E4FA")
        private const val LEFT = 80f
        private const val RIGHT = 1840f
    }

    private val navy = Color.parseColor("#1B1F63")
    private val mute = Color.parseColor("#5B5F8A")
    private val gold = Color.parseColor("#FFC62E")
    private val good = Color.parseColor("#1FAE62")
    private val bad = Color.parseColor("#D32F45")
    private val colors = intArrayOf(
        Color.parseColor("#FF5A5F"),
        Color.parseColor("#3FA7FF"),
        Color.parseColor("#FFC62E"),
        Color.parseColor("#2FC46F"),
    )

    private val res = context.resources
    private val heading = Typeface.createFromAsset(context.assets, "baloo.ttf")
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val type = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dashes = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    private val box = RectF()

    private val background = load(R.drawable.home_bg)
    private val logo = load(R.drawable.logo)
    private val covers: Map<Game, BitmapShader> = Game.values().associateWith { cover(art(it)) }
    private val joinShade = LinearGradient(LEFT, STRIP_TOP, 960f, STRIP_BOTTOM, Color.parseColor("#4A52D6"), Color.parseColor("#22277F"), Shader.TileMode.CLAMP)

    /** 0..1 per item: how focused it looks; eases towards the real focus every frame. */
    private val gameGlow = FloatArray(Game.values().size)
    private val settingGlow = FloatArray(GameController.Setting.values().size)
    private var scroll = 0f

    private fun art(g: Game): Int = when (g) {
        Game.MAZE -> R.drawable.cover_maze
        Game.GUBBARE -> R.drawable.cover_gubbare
        Game.LUDO -> R.drawable.cover_ludo
        Game.CARROM -> R.drawable.cover_carrom
        Game.NAGAR_SETH -> R.drawable.cover_nagarseth
        Game.SNAKES -> R.drawable.cover_snakes
        Game.CHESS -> R.drawable.cover_chess
        Game.TEEN_PATTI -> R.drawable.cover_teenpatti
        Game.CALL_BREAK -> R.drawable.cover_callbreak
        Game.BINGO -> R.drawable.cover_bingo
        Game.WORD -> R.drawable.cover_word
        Game.TIC_TAC_TOE -> R.drawable.cover_ttt
        Game.DOTS -> R.drawable.cover_dots
        Game.BOWLING -> R.drawable.cover_bowling
        Game.CYBER_DRIFT -> R.drawable.cover_cyberdrift
    }

    private fun load(id: Int): Bitmap = BitmapFactory.decodeResource(res, id, BitmapFactory.Options().apply { inScaled = false })

    private fun cover(id: Int): BitmapShader {
        val b = load(id)
        return BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(POSTER_W / b.width, PICTURE_H / b.height) })
        }
    }

    /** The page behind every CouchBox screen. */
    fun drawBackground(canvas: Canvas) {
        box.set(0f, 0f, 1920f, 1080f)
        canvas.drawBitmap(background, null, box, picture)
    }

    fun draw(canvas: Canvas, s: HomeState, dt: Float) {
        val ease = min(1f, dt * 12f)
        for (g in Game.values()) gameGlow[g.ordinal] += ((if (g == s.game) 1f else 0f) - gameGlow[g.ordinal]) * ease
        for (f in GameController.Setting.values()) settingGlow[f.ordinal] += ((if (f == s.setting) 1f else 0f) - settingGlow[f.ordinal]) * ease
        val columns = GameController.ROWS.maxOf { it.size }
        s.game?.let { g ->
            val col = GameController.ROWS.maxOf { it.indexOf(g) }
            // Keep a neighbour in view on both sides.
            val most = columns * STEP - GAP - (RIGHT - LEFT)
            val target = ((col - 2) * STEP).coerceIn(0f, max(0f, most))
            scroll += (target - scroll) * min(1f, dt * 9f)
        }

        drawBackground(canvas)
        box.set(LEFT - 4f, 32f, LEFT + 104f, 140f)
        canvas.drawBitmap(logo, null, box, picture)
        write(canvas, "CouchBox", LEFT + 118f, 108f, 62f, navy, heading)
        writeRight(canvas, s.clock, RIGHT, 104f, 42f, navy, heading)

        // The focused poster is drawn last so it sits on top of its neighbours.
        for (g in Game.values()) if (gameGlow[g.ordinal] <= 0.02f) poster(canvas, g, 0f)
        for (g in Game.values().filter { gameGlow[it.ordinal] > 0.02f }.sortedBy { gameGlow[it.ordinal] }) poster(canvas, g, gameGlow[g.ordinal])
        joinCard(canvas, s)
        playersCard(canvas, s)
        settings(canvas, s)
    }

    /** What a click at (x, y) on the 1920x1080 canvas lands on: a [Game], a [GameController.Setting] or null. */
    fun hit(x: Float, y: Float): Any? {
        for (row in GameController.ROWS.indices) {
            val top = 164f + row * (PICTURE_H + 60f + GAP)
            if (y < top || y > top + PICTURE_H + 60f) continue
            for ((i, g) in GameController.ROWS[row].withIndex()) {
                val left = LEFT + i * STEP - scroll
                if (x in left..left + POSTER_W) return g
            }
        }
        if (y in 926f..1004f) {
            val w = (RIGHT - LEFT - 3 * 20f) / 4f
            for (f in GameController.Setting.values()) {
                val left = LEFT + f.ordinal * (w + 20f)
                if (x in left..left + w) return f
            }
        }
        return null
    }

    /** False for a poster cut off by the screen's edge: a click there brings it into view first. */
    fun inView(g: Game): Boolean {
        val left = LEFT + GameController.ROWS.maxOf { it.indexOf(g) } * STEP - scroll
        return left >= 0f && left + POSTER_W <= 1920f
    }

    // ---------------------------------------------------------------- games

    private fun poster(canvas: Canvas, g: Game, glow: Float) {
        val row = GameController.ROWS.indexOfFirst { g in it }
        val x = LEFT + GameController.ROWS[row].indexOf(g) * STEP - scroll
        if (x > 1960f || x < -POSTER_W - 40f) return
        val h = PICTURE_H + 60f
        val y = 164f + row * (h + GAP)
        canvas.save()
        val k = 1f + 0.06f * glow
        canvas.scale(k, k, x + POSTER_W / 2f, y + h / 2f)
        canvas.translate(x, y)
        shadow(canvas, 0f, 0f, POSTER_W, h, 26f, 0.7f + glow)
        if (glow > 0.02f) {
            fill.color = gold
            fill.alpha = (255 * glow).toInt()
            canvas.drawRoundRect(-8f, -8f, POSTER_W + 8f, h + 8f, 33f, 33f, fill)
            fill.alpha = 255
        }
        fill.color = Color.WHITE
        canvas.drawRoundRect(0f, 0f, POSTER_W, h, 26f, 26f, fill)
        // Picture with rounded top corners: the clip cuts the bottom ones off.
        canvas.save()
        canvas.clipRect(0f, 0f, POSTER_W, PICTURE_H)
        picture.shader = covers.getValue(g)
        canvas.drawRoundRect(0f, 0f, POSTER_W, PICTURE_H + 40f, 26f, 26f, picture)
        picture.shader = null
        canvas.restore()
        write(canvas, g.title, 20f, PICTURE_H + 42f, 32f, navy, heading)
        // How many can play: a little person and the number.
        type.typeface = heading
        type.textSize = 25f
        val nx = POSTER_W - 20f - type.measureText(g.players)
        write(canvas, g.players, nx, PICTURE_H + 40f, 25f, mute, heading)
        fill.color = mute
        canvas.drawCircle(nx - 18f, PICTURE_H + 24f, 6.5f, fill)
        box.set(nx - 29f, PICTURE_H + 32f, nx - 7f, PICTURE_H + 54f)
        canvas.drawArc(box, 180f, 180f, true, fill)
        canvas.restore()
    }

    // ---------------------------------------------------------------- room code and players

    private fun joinCard(canvas: Canvas, s: HomeState) {
        val top = STRIP_TOP
        val right = 960f
        shadow(canvas, LEFT, top, right, STRIP_BOTTOM, 28f, 0.8f)
        fill.shader = joinShade
        canvas.drawRoundRect(LEFT, top, right, STRIP_BOTTOM, 28f, 28f, fill)
        fill.shader = null
        if (s.error != null) {
            write(canvas, "Phone nahi jud payenge", LEFT + 34f, top + 64f, 40f, Color.WHITE, heading)
            write(canvas, fit(s.error, right - LEFT - 68f, 25f, medium), LEFT + 34f, top + 108f, 25f, gold, medium)
            return
        }
        s.roomCode.forEachIndexed { i, c ->
            val x = LEFT + 26f + i * 82f
            fill.color = Color.argb(46, 255, 255, 255)
            canvas.drawRoundRect(x, top + 26f, x + 72f, top + 122f, 17f, 17f, fill)
            writeCentred(canvas, c.toString(), x + 36f, top + 98f, 70f, gold, heading)
        }
        val x = LEFT + 384f
        write(canvas, "Phone jodo", x, top + 56f, 36f, Color.WHITE, heading)
        write(canvas, "Phone par CouchBox kholo, ye code daalo", x, top + 90f, 23f, Color.WHITE, medium)
        write(canvas, "Dono same Wi-Fi par  ·  ${s.address}", x, top + 122f, 22f, Color.parseColor("#C9CBF7"), medium)
    }

    private fun playersCard(canvas: Canvas, s: HomeState) {
        val left = 990f
        val top = STRIP_TOP
        shadow(canvas, left, top, RIGHT, STRIP_BOTTOM, 28f, 0.8f)
        fill.color = Color.WHITE
        canvas.drawRoundRect(left, top, RIGHT, STRIP_BOTTOM, 28f, 28f, fill)
        val w = (RIGHT - left - 20f) / TvServer.MAX_PLAYERS
        for (slot in 0 until TvServer.MAX_PLAYERS) {
            val cx = left + 10f + w * (slot + 0.5f)
            val cy = top + 58f
            val p = s.players.firstOrNull { it.slot == slot }
            if (p == null) {
                line.color = Color.parseColor("#C4C3E6")
                line.strokeWidth = 4f
                line.pathEffect = dashes
                canvas.drawCircle(cx, cy, 34f, line)
                line.pathEffect = null
                writeCentred(canvas, "Player ${slot + 1}", cx, top + 126f, 23f, Color.parseColor("#7075A0"), medium)
                continue
            }
            // A little tilt meter: the ball rolls as the phone tilts, so everyone sees which phone is theirs.
            val c = if (p.frozen) Color.parseColor("#9A9DB8") else colors[slot % colors.size]
            fill.color = c
            fill.alpha = 60
            canvas.drawCircle(cx, cy, 38f, fill)
            fill.alpha = 255
            line.color = c
            line.strokeWidth = 5f
            canvas.drawCircle(cx, cy, 38f, line)
            val bx = cx + (if (p.hasInput) p.x.coerceIn(-1f, 1f) else 0f) * 16f
            val by = cy + (if (p.hasInput) p.y.coerceIn(-1f, 1f) else 0f) * 16f
            fill.color = c
            canvas.drawCircle(bx, by, 20f + 6f * p.pulse, fill)
            writeCentred(canvas, (slot + 1).toString(), bx, by + 9f, 26f, if (slot == 2) navy else Color.WHITE, heading)
            val name = if (p.frozen) "Signal nahi" else fit(p.name, w - 12f, 23f, medium)
            writeCentred(canvas, name, cx, top + 126f, 23f, if (p.frozen) bad else navy, medium)
        }
    }

    // ---------------------------------------------------------------- settings row

    private fun settings(canvas: Canvas, s: HomeState) {
        val w = (RIGHT - LEFT - 3 * 20f) / 4f
        for (f in GameController.Setting.values()) {
            val x = LEFT + f.ordinal * (w + 20f)
            val top = 936f
            val bottom = 994f
            val title = when (f) {
                GameController.Setting.UPDATE -> s.updateTitle
                GameController.Setting.WIFI -> "Wi-Fi remote"
                GameController.Setting.KEYS -> "Phone ke arrows"
                GameController.Setting.PAIR -> "Bluetooth"
            }
            val on = (f == GameController.Setting.WIFI && s.wifiOn) || (f == GameController.Setting.KEYS && s.keysOn)
            val g = settingGlow[f.ordinal]
            if (g > 0.02f) {
                fill.color = navy
                fill.alpha = (255 * g).toInt()
                canvas.drawRoundRect(x - 7f, top - 7f, x + w + 7f, bottom + 7f, 36f, 36f, fill)
                fill.alpha = 255
            }
            fill.color = if (f == GameController.Setting.UPDATE && s.updatePrimary) gold else Color.WHITE
            canvas.drawRoundRect(x, top, x + w, bottom, 29f, 29f, fill)
            type.typeface = heading
            type.textSize = 28f
            val tw = type.measureText(title)
            val tx = x + (w - tw - (if (on) 62f else 0f)) / 2f
            write(canvas, title, tx, top + 39f, 28f, navy, heading)
            if (on) {
                fill.color = good
                canvas.drawRoundRect(tx + tw + 14f, top + 14f, tx + tw + 66f, top + 44f, 15f, 15f, fill)
                writeCentred(canvas, "On", tx + tw + 40f, top + 37f, 21f, Color.WHITE, heading)
            }
        }
        writeCentred(canvas, s.status, 960f, 1038f, 25f, navy, medium)
    }

    // ---------------------------------------------------------------- helpers

    /** Soft shadow from a few stacked shapes: cheap on TV chips, and works on every Android version. */
    private fun shadow(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, strength: Float) {
        fill.color = navy
        for (i in 1..5) {
            val e = i * 3.2f * strength
            fill.alpha = 9
            canvas.drawRoundRect(l - e, t - e + 8f * strength, r + e, b + e + 8f * strength, radius + e, radius + e, fill)
        }
        fill.alpha = 255
    }

    private fun fit(s: String, width: Float, size: Float, face: Typeface): String {
        type.typeface = face
        type.textSize = size
        if (type.measureText(s) <= width) return s
        return s.substring(0, type.breakText(s, true, width - type.measureText("..."), null)).trimEnd() + "..."
    }

    private fun write(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface) {
        type.typeface = face
        type.textSize = size
        type.color = color
        canvas.drawText(s, x, y, type)
    }

    private fun writeCentred(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface) {
        type.typeface = face
        type.textSize = size
        write(canvas, s, x - type.measureText(s) / 2f, y, size, color, face)
    }

    private fun writeRight(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface) {
        type.typeface = face
        type.textSize = size
        write(canvas, s, x - type.measureText(s), y, size, color, face)
    }
}

private const val POSTER_W = 330f
private const val PICTURE_H = 200f
private const val GAP = 26f
private const val STEP = POSTER_W + GAP
private const val STRIP_TOP = 752f
private const val STRIP_BOTTOM = 900f
