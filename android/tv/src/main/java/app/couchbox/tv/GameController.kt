package app.couchbox.tv

import android.content.SharedPreferences
import app.couchbox.core.PlayerView
import app.couchbox.core.Proto
import app.couchbox.core.TvServer
import app.couchbox.core.maze.Levels
import app.couchbox.core.maze.MazeEvent
import app.couchbox.core.maze.MazeGame
import kotlin.math.max

/**
 * Which screen the TV shows and the rules around it: the lobby, and Marble Maze
 * (one phone tilts the board; A moves on after a level; Back returns to the lobby).
 */
class GameController(
    private val server: TvServer,
    private val prefs: SharedPreferences,
    private val sounds: Sounds,
) {
    enum class Screen { LOBBY, MAZE }

    /** Which lobby item the TV remote's OK acts on; the arrow keys move between them. */
    enum class Focus { GAME, UPDATE }

    data class LevelResult(val seconds: Float, val best: Float, val newBest: Boolean)

    var screen = Screen.LOBBY
        private set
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

    /** 0..1, how hard the board is shaking right now. */
    var shake = 0f
        private set

    private var lastHitMs = 0L

    var lobbyFocus = Focus.GAME

    fun moveFocus() {
        lobbyFocus = if (lobbyFocus == Focus.GAME) Focus.UPDATE else Focus.GAME
    }

    fun best(level: Int): Float = prefs.getFloat("maze_best_$level", 0f)

    fun update(dt: Float, players: List<PlayerView>) {
        val presses = server.drainPresses()
        shake = max(0f, shake - dt * 3f)
        when (screen) {
            Screen.LOBBY -> presses.firstOrNull { it.bit == Proto.BTN_A }?.let { startMaze(it.slot) }
            Screen.MAZE -> updateMaze(dt, players, presses.filter { it.bit == Proto.BTN_A }.map { it.slot })
        }
    }

    /** OK on the TV remote. Returns false when there was nothing for it to do. */
    fun onOk(players: List<PlayerView>): Boolean {
        return when (screen) {
            Screen.LOBBY -> {
                val first = players.firstOrNull() ?: return false
                startMaze(first.slot)
                true
            }
            Screen.MAZE -> {
                advance()
                true
            }
        }
    }

    /** Back on the TV remote. Returns false when the app should handle it (leave). */
    fun onBack(): Boolean {
        if (screen == Screen.LOBBY) return false
        screen = Screen.LOBBY
        maze = null
        return true
    }

    private fun startMaze(slot: Int) {
        controllerSlot = slot
        levelIndex = 0
        totalTime = 0f
        allDone = false
        loadLevel()
        screen = Screen.MAZE
    }

    private fun loadLevel() {
        maze = MazeGame(Levels.all[levelIndex])
        result = null
    }

    private fun advance() {
        val g = maze ?: return
        if (g.state != MazeGame.State.DONE) return
        if (allDone) {
            startMaze(controllerSlot)
        } else {
            levelIndex++
            loadLevel()
        }
    }

    private fun updateMaze(dt: Float, players: List<PlayerView>, aPressedBy: List<Int>) {
        val g = maze ?: return
        var me = players.firstOrNull { it.slot == controllerSlot }
        if (me == null && players.isNotEmpty()) {
            // The player left: hand the board to whoever is still connected.
            me = players.first()
            controllerSlot = me.slot
        }
        if (controllerSlot in aPressedBy) advance()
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
}
