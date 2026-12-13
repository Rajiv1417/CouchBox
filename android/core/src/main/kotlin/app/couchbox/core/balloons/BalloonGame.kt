package app.couchbox.core.balloons

import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** One balloon. [colorIndex] picks from the TV's palette. */
class Balloon(
    val id: Int,
    var x: Float,
    var y: Float,
    val radius: Float,
    val colorIndex: Int,
    val riseSpeed: Float,
    val swayPhase: Float,
)

/** A player's bird on screen. */
data class Bird(val slot: Int, val x: Float, val y: Float)

sealed class BalloonEvent {
    data class Popped(val balloon: Balloon, val bySlot: Int) : BalloonEvent()
    /** Every [BalloonGame.CELEBRATE_EVERY] pops. */
    data class Celebrate(val total: Int) : BalloonEvent()
}

/**
 * "Gubbare", for small children: balloons float up, birds pop them by touching them,
 * and a button press pops the nearest one. There is no way to lose and no timer.
 */
class BalloonGame(
    val width: Float = 1920f,
    val height: Float = 1080f,
    seed: Long = System.nanoTime(),
) {
    companion object {
        const val COLORS = 6
        const val MAX_BALLOONS = 8
        const val SPAWN_EVERY_SEC = 1.1f
        const val BIRD_RADIUS = 70f
        const val MAGNET_RANGE = 260f
        const val MAGNET_SPEED = 45f
        const val CELEBRATE_EVERY = 10
    }

    private val rnd = Random(seed)
    private var nextId = 1
    private var spawnTimer = 0.3f
    private var time = 0f

    val balloons = mutableListOf<Balloon>()
    var popped = 0
        private set

    fun update(dt: Float, birds: List<Bird>): List<BalloonEvent> {
        if (dt <= 0f) return emptyList()
        time += dt
        val events = mutableListOf<BalloonEvent>()

        spawnTimer -= dt
        if (spawnTimer <= 0f) {
            spawnTimer += SPAWN_EVERY_SEC
            if (balloons.size < MAX_BALLOONS) spawn()
        }

        for (b in balloons) {
            b.y -= b.riseSpeed * dt
            b.x += sin(time * 1.3f + b.swayPhase) * 18f * dt
            // Gently pull nearby balloons towards the closest bird, so small hands still succeed.
            val near = birds.minByOrNull { hypot(it.x - b.x, it.y - b.y) }
            if (near != null) {
                val d = hypot(near.x - b.x, near.y - b.y)
                if (d in 1f..MAGNET_RANGE) {
                    b.x += (near.x - b.x) / d * MAGNET_SPEED * dt
                    b.y += (near.y - b.y) / d * MAGNET_SPEED * dt
                }
            }
        }

        // Touching pops.
        val iter = balloons.iterator()
        while (iter.hasNext()) {
            val b = iter.next()
            val hit = birds.firstOrNull { hypot(it.x - b.x, it.y - b.y) < BIRD_RADIUS + b.radius * 0.85f }
            if (hit != null) {
                iter.remove()
                pop(b, hit.slot, events)
            } else if (b.y < -b.radius * 2.5f) {
                iter.remove()   // floated away; nothing bad happens
            }
        }
        return events
    }

    /** A button press: pops the balloon nearest to ([x], [y]) that is on screen, if any. */
    fun popNearest(slot: Int, x: Float, y: Float): List<BalloonEvent> {
        val target = balloons
            .filter { it.y < height + it.radius * 0.2f && it.y > -it.radius }
            .minByOrNull { hypot(it.x - x, it.y - y) } ?: return emptyList()
        balloons.remove(target)
        val events = mutableListOf<BalloonEvent>()
        pop(target, slot, events)
        return events
    }

    private fun pop(b: Balloon, slot: Int, events: MutableList<BalloonEvent>) {
        popped++
        events += BalloonEvent.Popped(b, slot)
        if (popped % CELEBRATE_EVERY == 0) events += BalloonEvent.Celebrate(popped)
    }

    private fun spawn() {
        val radius = 62f + rnd.nextFloat() * 20f
        balloons += Balloon(
            id = nextId++,
            x = 150f + rnd.nextFloat() * (width - 300f),
            y = height + radius,
            radius = radius,
            colorIndex = rnd.nextInt(COLORS),
            riseSpeed = 80f + rnd.nextFloat() * 50f,
            swayPhase = rnd.nextFloat() * 6.28f,
        )
    }
}
