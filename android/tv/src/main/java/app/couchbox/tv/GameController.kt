package app.couchbox.tv

import android.content.SharedPreferences
import app.couchbox.core.Game
import app.couchbox.core.PlayerView
import app.couchbox.core.Proto
import app.couchbox.core.TvServer
import app.couchbox.core.balloons.BalloonEvent
import app.couchbox.core.balloons.BalloonGame
import app.couchbox.core.balloons.Bird
import app.couchbox.core.maze.Levels
import app.couchbox.core.maze.MazeEvent
import app.couchbox.core.maze.MazeGame
import kotlin.math.max
import kotlin.math.min

/**
 * Which screen the TV shows and the rules around it: the lobby, Marble Maze
 * (one phone tilts the board) and Gubbare (every phone flies a bird and pops balloons).
 */
class GameController(
    private val server: TvServer,
    private val prefs: SharedPreferences,
    private val sounds: Sounds,
) {
    enum class Screen { LOBBY, MAZE, BALLOONS }

    /** The row of buttons under the games. */
    enum class Setting { UPDATE, WIFI, KEYS, PAIR }

    companion object {
        /** The games as the home screen lays them out: two rows that scroll sideways together. */
        val ROWS: List<List<Game>> = Game.values().toList().let { it.chunked((it.size + 1) / 2) }
    }

    data class LevelResult(val seconds: Float, val best: Float, val newBest: Boolean)

    /** A bird on screen: position, facing (1 right, -1 left). */
    class BirdState(var x: Float, var y: Float, var facing: Float = 1f)

    /** A balloon that just popped, for the burst drawn on screen. */
    class PopFx(val x: Float, val y: Float, val colorIndex: Int, var age: Float = 0f)

    var screen = Screen.LOBBY
        private set

    // What the TV remote's OK acts on: a game, or one of the settings below them.
    private var row = 0
    private var gameCol = 0
    private var settingCol = 0
    val focusGame: Game? get() = ROWS.getOrNull(row)?.let { it[gameCol.coerceAtMost(it.size - 1)] }
    val focusSetting: Setting? get() = if (row >= ROWS.size) Setting.values()[settingCol] else null

    fun focusUpdate() {
        row = ROWS.size
        settingCol = Setting.UPDATE.ordinal
    }

    /** Arrow keys on the home screen. */
    fun moveFocus(dx: Int, dy: Int) {
        row = (row + dy).coerceIn(0, ROWS.size)
        if (dx == 0) return
        if (row < ROWS.size) {
            gameCol = (gameCol.coerceAtMost(ROWS[row].size - 1) + dx).coerceIn(0, ROWS[row].size - 1)
        } else {
            settingCol = (settingCol + dx).coerceIn(0, Setting.values().size - 1)
        }
    }

    /** Puts the focus on [game], as when the Magic Remote's arrow clicks its poster. */
    fun focusOn(game: Game) {
        row = ROWS.indexOfFirst { game in it }
        gameCol = ROWS[row].indexOf(game)
    }

    fun focusOn(setting: Setting) {
        row = ROWS.size
        settingCol = setting.ordinal
    }

    /** Opens a game that runs from Neon Arcade's pages; set by the activity. */
    var onWebGame: (Game) -> Unit = {}

    /** Line under the "Make TV visible" button; set by the activity. */
    @Volatile var pairStatus: String? = null
    /** Line under the "Wi-Fi remote" button after it was pressed; set by the activity. */
    @Volatile var wifiStatus: String? = null
    /** Line under the "Arrow keys" button after it was pressed; set by the activity. */
    @Volatile var keysStatus: String? = null

    /** 0..1, how hard the screen is shaking right now. */
    var shake = 0f
        private set

    // ---------------------------------------------------------------- Marble Maze state

    var maze: MazeGame? = null
        private set
    var levelIndex = 0
        private set
    var controllerSlot = -1
        private set
    var result: LevelResult? = null
        private set
    var allDone = false
        private set
    var totalTime = 0f
        private set
    private var lastHitMs = 0L

    fun best(level: Int): Float = prefs.getFloat("maze_best_$level", 0f)

    // ---------------------------------------------------------------- Gubbare state

    var balloons: BalloonGame? = null
        private set
    val birds = LinkedHashMap<Int, BirdState>()
    val pops = mutableListOf<PopFx>()

    /** Seconds since the last "Shabash!", or -1 when none is showing. */
    var celebrateAge = -1f
        private set

    // ---------------------------------------------------------------- frame update

    fun update(dt: Float, players: List<PlayerView>) {
        val presses = server.drainPresses()
        for (r in server.drainLaunches()) {
            if (screen != Screen.LOBBY) onBack()
            Game.byId(r.gameId)?.let { open(it, r.slot) }
        }
        shake = max(0f, shake - dt * 3f)
        when (screen) {
            Screen.LOBBY -> presses.firstOrNull { it.bit == Proto.BTN_A }?.let {
                focusGame?.let { g -> open(g, it.slot) }
            }
            Screen.MAZE -> updateMaze(dt, players, presses.filter { it.bit == Proto.BTN_A }.map { it.slot })
            Screen.BALLOONS -> updateBalloons(dt, players, presses.filter { it.bit == Proto.BTN_A }.map { it.slot })
        }
    }

    /** OK on the TV remote (the update button is handled by the activity). */
    fun onOk(players: List<PlayerView>): Boolean {
        return when (screen) {
            Screen.LOBBY -> {
                val game = focusGame ?: return false
                open(game, players.firstOrNull()?.slot ?: -1)
                true
            }
            Screen.MAZE -> {
                advanceMaze()
                true
            }
            Screen.BALLOONS -> true
        }
    }

    /** Back on the TV remote. Returns false when the app should handle it (leave). */
    fun onBack(): Boolean {
        if (screen == Screen.LOBBY) return false
        screen = Screen.LOBBY
        maze = null
        balloons = null
        birds.clear()
        pops.clear()
        server.setScreen(Proto.SCREEN_LOBBY)
        return true
    }

    /** Starts [game]; the maze needs a phone to tilt it, so without one it does nothing. */
    private fun open(game: Game, slot: Int) {
        when (game) {
            Game.MAZE -> if (slot >= 0) startMaze(slot)
            Game.GUBBARE -> startBalloons()
            else -> onWebGame(game)
        }
    }

    // ---------------------------------------------------------------- Marble Maze

    private fun startMaze(slot: Int) {
        controllerSlot = slot
        levelIndex = 0
        totalTime = 0f
        allDone = false
        loadLevel()
        screen = Screen.MAZE
        server.recalibrateAll()
        server.setScreen(Proto.SCREEN_MAZE)
        // The phone turns sideways for the maze; level it again once it has turned.
        recalibrateIn = 1.0f
    }

    private fun loadLevel() {
        maze = MazeGame(Levels.all[levelIndex])
        result = null
    }

    private fun advanceMaze() {
        val g = maze ?: return
        if (g.state != MazeGame.State.DONE) return
        if (allDone) {
            startMaze(controllerSlot)
        } else {
            levelIndex++
            loadLevel()
        }
    }

    private var recalibrateIn = 0f

    private fun relevel(dt: Float) {
        if (recalibrateIn <= 0f) return
        recalibrateIn -= dt
        if (recalibrateIn <= 0f) server.recalibrateAll()
    }

    private fun updateMaze(dt: Float, players: List<PlayerView>, aPressedBy: List<Int>) {
        relevel(dt)
        val g = maze ?: return
        var me = players.firstOrNull { it.slot == controllerSlot }
        if (me == null && players.isNotEmpty()) {
            // The player left: hand the board to whoever is still connected.
            me = players.first()
            controllerSlot = me.slot
        }
        if (controllerSlot in aPressedBy) advanceMaze()
        if (me == null) return

        val now = System.currentTimeMillis()
        val events = g.update(dt, me.x, me.y, paused = me.paused || me.frozen)
        for (e in events) {
            when (e) {
                is MazeEvent.WallHit -> if (e.speed > 200f && now - lastHitMs > 90) {
                    lastHitMs = now
                    val k = ((e.speed - 200f) / 900f).coerceIn(0f, 1f)
                    server.haptic(controllerSlot, (15 + 25 * k).toInt(), (80 + 175 * k).toInt())
                    sounds.thud(0.55f + 0.45f * k)
                    if (k > 0.5f) shake = max(shake, k * 0.5f)
                }
                MazeEvent.Fell -> {
                    server.haptic(controllerSlot, 160, 255)
                    sounds.plop()
                    shake = 0.7f
                }
                is MazeEvent.Finished -> {
                    val prev = best(levelIndex)
                    val newBest = prev <= 0f || e.seconds < prev
                    if (newBest) prefs.edit().putFloat("maze_best_$levelIndex", e.seconds).apply()
                    totalTime += e.seconds
                    result = LevelResult(e.seconds, if (newBest) e.seconds else prev, newBest)
                    allDone = levelIndex == Levels.all.lastIndex
                    server.haptic(controllerSlot, 80, 220)
                    sounds.ding()
                }
            }
        }
    }

    // ---------------------------------------------------------------- Gubbare

    private fun startBalloons() {
        balloons = BalloonGame()
        birds.clear()
        pops.clear()
        celebrateAge = -1f
        screen = Screen.BALLOONS
        server.recalibrateAll()
        server.setScreen(Proto.SCREEN_BALLOONS, 0)
        recalibrateIn = 1.0f   // the phone turns sideways here too
    }

    private fun updateBalloons(dt: Float, players: List<PlayerView>, aPressedBy: List<Int>) {
        relevel(dt)
        val g = balloons ?: return

        // Birds follow each phone's tilt, a bit more sensitive than the maze and softly smoothed.
        val live = players.filter { it.hasInput }
        birds.keys.retainAll(live.map { it.slot }.toSet())
        for (p in live) {
            val tx = 960f + (p.x * 1.5f).coerceIn(-1f, 1f) * 820f
            val ty = 560f + (p.y * 1.5f).coerceIn(-1f, 1f) * 400f
            val b = birds.getOrPut(p.slot) { BirdState(tx, ty) }
            if (p.paused || p.frozen) continue
            val k = min(1f, dt * 8f)
            val nx = b.x + (tx - b.x) * k
            if (nx > b.x + 0.5f) b.facing = 1f else if (nx < b.x - 0.5f) b.facing = -1f
            b.x = nx
            b.y += (ty - b.y) * k
        }

        val events = g.update(dt, birds.map { (slot, b) -> Bird(slot, b.x, b.y) }).toMutableList()
        for (slot in aPressedBy) {
            val b = birds[slot]
            events += g.popNearest(slot, b?.x ?: 960f, b?.y ?: 540f)
        }

        for (e in events) {
            when (e) {
                is BalloonEvent.Popped -> {
                    pops += PopFx(e.balloon.x, e.balloon.y, e.balloon.colorIndex)
                    sounds.pop()
                    server.haptic(e.bySlot, 40, 180)
                }
                is BalloonEvent.Celebrate -> {
                    celebrateAge = 0f
                    sounds.melody()
                    for (p in players) server.haptic(p.slot, 250, 255)
                }
            }
        }
        if (events.isNotEmpty()) server.setScreen(Proto.SCREEN_BALLOONS, g.popped)

        for (fx in pops) fx.age += dt
        pops.removeAll { it.age > 0.9f }
        if (celebrateAge >= 0f) {
            celebrateAge += dt
            if (celebrateAge > 2.8f) celebrateAge = -1f
        }
    }
}
