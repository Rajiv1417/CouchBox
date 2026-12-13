package app.couchbox.core

import app.couchbox.core.maze.Level
import app.couchbox.core.maze.Levels
import app.couchbox.core.maze.MazeEvent
import app.couchbox.core.maze.MazeGame
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MazeTest {
    private val dt = 1f / 60f

    private fun skipIntro(g: MazeGame) {
        var t = 0f
        while (t < MazeGame.INTRO_SEC + 0.05f) {
            g.update(dt, 0f, 0f)
            t += dt
        }
        assertEquals(MazeGame.State.PLAYING, g.state)
    }

    @Test
    fun everyLevelIsWellFormedAndSolvable() {
        assertEquals(5, Levels.all.size)
        for (level in Levels.all) {
            assertEquals(11, level.rowCount, level.name)
            assertTrue(level.rows.all { it.length == 20 }, "${level.name}: every row is 20 wide")
            assertTrue(level.rows.first().all { it == '#' } && level.rows.last().all { it == '#' }, "${level.name}: closed top and bottom")
            assertTrue(level.rows.all { it.first() == '#' && it.last() == '#' }, "${level.name}: closed sides")
            assertEquals(1, level.cellsOf('S').size, "${level.name}: one start")
            assertEquals(1, level.cellsOf('G').size, "${level.name}: one goal")

            // Breadth-first search from start to goal, never stepping on a wall or a hole.
            val start = level.cellsOf('S').first()
            val goal = level.cellsOf('G').first()
            val seen = mutableSetOf(start)
            val queue = ArrayDeque(listOf(start))
            while (queue.isNotEmpty()) {
                val (x, y) = queue.removeFirst()
                for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                    val n = (x + dx) to (y + dy)
                    if (n !in seen && level.at(n.first, n.second) !in "#O") {
                        seen += n
                        queue += n
                    }
                }
            }
            assertTrue(goal in seen, "${level.name}: goal reachable from start")
        }
    }

    @Test
    fun tiltRightRollsRight() {
        val g = MazeGame(Level("open", listOf("#######", "#.....#", "#..S..#", "#.....#", "#....G#", "#######")))
        skipIntro(g)
        val x0 = g.x
        repeat(15) { g.update(dt, 1f, 0f) }
        assertTrue(g.x > x0 + 20f, "moved right: ${g.x - x0}")
        assertTrue(g.vx > 0f)
    }

    @Test
    fun wallsHoldUnderWildTilting() {
        val rnd = Random(7)
        for (level in Levels.all) {
            val g = MazeGame(level)
            skipIntro(g)
            var tx = 0f
            var ty = 0f
            repeat(60 * 30) { i ->
                if (i % 20 == 0) {
                    tx = rnd.nextFloat() * 2f - 1f
                    ty = rnd.nextFloat() * 2f - 1f
                }
                g.update(dt, tx, ty)
                // The marble's centre must never be inside a wall cell, and must stay on the board.
                val cx = (g.x / g.cell).toInt()
                val cy = (g.y / g.cell).toInt()
                assertTrue(!level.isWall(cx, cy), "${level.name}: marble inside a wall at frame $i")
                assertTrue(g.x in 0f..g.boardWidth && g.y in 0f..g.boardHeight, "${level.name}: marble left the board")
            }
        }
    }

    @Test
    fun holeSendsMarbleBackToStart() {
        val g = MazeGame(Level("hole", listOf("#######", "#S.O.G#", "#######")))
        skipIntro(g)
        var fell = false
        var frames = 0
        while (!fell && frames < 120) {
            fell = g.update(dt, 1f, 0f).any { it is MazeEvent.Fell }
            frames++
        }
        assertTrue(fell, "fell into the hole")
        assertEquals(1, g.falls)
        repeat(40) { g.update(dt, 0f, 0f) }
        assertEquals(MazeGame.State.PLAYING, g.state)
        assertEquals(g.startX, g.x, 0.01f)
    }

    @Test
    fun reachingGoalFinishesWithTime() {
        val g = MazeGame(Level("corridor", listOf("#######", "#S...G#", "#######")))
        skipIntro(g)
        var finished: MazeEvent.Finished? = null
        repeat(300) {
            if (finished == null) finished = g.update(dt, 1f, 0f).filterIsInstance<MazeEvent.Finished>().firstOrNull()
        }
        val f = assertNotNull(finished, "reached the goal")
        assertTrue(f.seconds > 0.2f && f.seconds < 5f, "time ${f.seconds}")
        assertEquals(MazeGame.State.DONE, g.state)
    }

    @Test
    fun pauseFreezesTimeAndMarble() {
        val g = MazeGame(Levels.all.first())
        skipIntro(g)
        repeat(10) { g.update(dt, 1f, 1f) }
        val t = g.elapsed
        val x = g.x
        repeat(60) { g.update(dt, 1f, 1f, paused = true) }
        assertEquals(t, g.elapsed)
        assertEquals(x, g.x)
    }
}
