package app.couchbox.core.maze

import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A level drawn as text rows: # wall, . floor, O hole, S start, G goal. */
class Level(val name: String, val rows: List<String>) {
    val cols: Int = rows.first().length
    val rowCount: Int = rows.size

    fun at(cx: Int, cy: Int): Char =
        if (cy in 0 until rowCount && cx in 0 until rows[cy].length) rows[cy][cx] else '#'

    fun isWall(cx: Int, cy: Int): Boolean = at(cx, cy) == '#'

    fun cellsOf(c: Char): List<Pair<Int, Int>> =
        rows.flatMapIndexed { y, row -> row.mapIndexedNotNull { x, ch -> if (ch == c) x to y else null } }
}

sealed class MazeEvent {
    /** The marble hit a wall at [speed] px/s (the part of its speed going into the wall). */
    data class WallHit(val speed: Float) : MazeEvent()
    object Fell : MazeEvent()
    data class Finished(val seconds: Float) : MazeEvent()
}

/**
 * Physics and rules for one Marble Maze level. Units are pixels on the board,
 * which is [Level.cols] x [Level.rowCount] cells of [cell] pixels each.
 *
 * Call [update] every frame with the tilt (-1..1 on each axis, x right, y down).
 */
class MazeGame(val level: Level, val cell: Float = 80f) {

    enum class State { INTRO, PLAYING, FALLING, DONE }

    companion object {
        const val INTRO_SEC = 1.2f
        const val FALL_SEC = 0.45f
        const val MAX_ACCEL = 2400f    // px/s² at full tilt (30 degrees)
        const val DAMPING = 0.9f       // share of speed lost per second while rolling
        const val MAX_SPEED = 1300f    // px/s
        const val RESTITUTION = 0.35f  // bounce off walls
        const val SUBSTEPS = 3
    }

    val radius = cell * 0.31f
    val holeRadius = cell * 0.36f
    val boardWidth = level.cols * cell
    val boardHeight = level.rowCount * cell

    private val startCell = level.cellsOf('S').first()
    private val goalCell = level.cellsOf('G').first()
    val startX = (startCell.first + 0.5f) * cell
    val startY = (startCell.second + 0.5f) * cell
    val goalX = (goalCell.first + 0.5f) * cell
    val goalY = (goalCell.second + 0.5f) * cell
    val holes: List<FloatArray> = level.cellsOf('O').map { floatArrayOf((it.first + 0.5f) * cell, (it.second + 0.5f) * cell) }

    var x = startX
        private set
    var y = startY
        private set
    var vx = 0f
        private set
    var vy = 0f
        private set
    var state = State.INTRO
        private set
    var stateTime = 0f
        private set
    var elapsed = 0f
        private set
    var falls = 0
        private set

    /** 0 while rolling, rising to 1 as the marble drops into a hole. */
    val fallProgress: Float
        get() = if (state == State.FALLING) (stateTime / FALL_SEC).coerceIn(0f, 1f) else 0f

    fun update(dt: Float, tiltX: Float, tiltY: Float, paused: Boolean = false): List<MazeEvent> {
        if (paused || dt <= 0f) return emptyList()
        val events = mutableListOf<MazeEvent>()
        stateTime += dt
        when (state) {
            State.INTRO -> if (stateTime >= INTRO_SEC) setState(State.PLAYING)
            State.FALLING -> {
                elapsed += dt
                if (stateTime >= FALL_SEC) {
                    x = startX
                    y = startY
                    vx = 0f
                    vy = 0f
                    setState(State.PLAYING)
                }
            }
            State.PLAYING -> {
                elapsed += dt
                step(dt, tiltX, tiltY, events)
            }
            State.DONE -> Unit
        }
        return events
    }

    private fun setState(s: State) {
        state = s
        stateTime = 0f
    }

    private fun step(dt: Float, tiltX: Float, tiltY: Float, events: MutableList<MazeEvent>) {
        val h = dt / SUBSTEPS
        val ax = tiltX.coerceIn(-1f, 1f) * MAX_ACCEL
        val ay = tiltY.coerceIn(-1f, 1f) * MAX_ACCEL
        var hardestHit = 0f
        repeat(SUBSTEPS) {
            vx += ax * h
            vy += ay * h
            val keep = max(0f, 1f - DAMPING * h)
            vx *= keep
            vy *= keep
            val speed = hypot(vx, vy)
            if (speed > MAX_SPEED) {
                vx *= MAX_SPEED / speed
                vy *= MAX_SPEED / speed
            }
            x += vx * h
            y += vy * h
            hardestHit = max(hardestHit, collide())
        }
        if (hardestHit > 0f) events += MazeEvent.WallHit(hardestHit)

        for (hole in holes) {
            if (hypot(x - hole[0], y - hole[1]) < holeRadius * 0.75f) {
                x = hole[0]
                y = hole[1]
                vx = 0f
                vy = 0f
                falls++
                setState(State.FALLING)
                events += MazeEvent.Fell
                return
            }
        }
        if (hypot(x - goalX, y - goalY) < cell * 0.35f) {
            x = goalX
            y = goalY
            vx = 0f
            vy = 0f
            setState(State.DONE)
            events += MazeEvent.Finished(elapsed)
        }
    }

    /** Pushes the marble out of any wall it overlaps and bounces it; returns the hardest impact speed. */
    private fun collide(): Float {
        var hardest = 0f
        val minCx = floor((x - radius) / cell).toInt()
        val maxCx = floor((x + radius) / cell).toInt()
        val minCy = floor((y - radius) / cell).toInt()
        val maxCy = floor((y + radius) / cell).toInt()
        for (cy in minCy..maxCy) {
            for (cx in minCx..maxCx) {
                if (!level.isWall(cx, cy)) continue
                val left = cx * cell
                val right = left + cell
                val top = cy * cell
                val bottom = top + cell
                val dx = x - x.coerceIn(left, right)
                val dy = y - y.coerceIn(top, bottom)
                val d = hypot(dx, dy)
                if (d >= radius) continue

                val nx: Float
                val ny: Float
                val push: Float
                if (d > 1e-4f) {
                    nx = dx / d
                    ny = dy / d
                    push = radius - d
                } else {
                    // Centre inside the wall cell: leave by the nearest side.
                    val toL = x - left
                    val toR = right - x
                    val toT = y - top
                    val toB = bottom - y
                    val m = min(min(toL, toR), min(toT, toB))
                    when (m) {
                        toL -> { nx = -1f; ny = 0f }
                        toR -> { nx = 1f; ny = 0f }
                        toT -> { nx = 0f; ny = -1f }
                        else -> { nx = 0f; ny = 1f }
                    }
                    push = m + radius
                }
                x += nx * push
                y += ny * push
                val vn = vx * nx + vy * ny
                if (vn < 0f) {
                    vx -= (1f + RESTITUTION) * vn * nx
                    vy -= (1f + RESTITUTION) * vn * ny
                    hardest = max(hardest, -vn)
                }
            }
        }
        return hardest
    }
}
