package app.couchbox.core

import app.couchbox.core.balloons.BalloonEvent
import app.couchbox.core.balloons.BalloonGame
import app.couchbox.core.balloons.Bird
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BalloonTest {
    private val dt = 1f / 60f

    @Test
    fun balloonsRiseAndNeverPileUp() {
        val g = BalloonGame(seed = 1)
        repeat(60 * 60) { g.update(dt, emptyList()) }   // a minute with nobody playing
        assertTrue(g.balloons.size in 1..BalloonGame.MAX_BALLOONS, "balloons on screen: ${g.balloons.size}")
        assertEquals(0, g.popped)
    }

    @Test
    fun birdPopsWhatItTouches() {
        val g = BalloonGame(seed = 2)
        repeat(90) { g.update(dt, emptyList()) }
        val target = g.balloons.first()
        val events = g.update(dt, listOf(Bird(slot = 1, x = target.x, y = target.y)))
        assertTrue(events.any { it is BalloonEvent.Popped && it.balloon.id == target.id && it.bySlot == 1 })
        assertTrue(g.balloons.none { it.id == target.id })
    }

    @Test
    fun buttonPopsNearestBalloon() {
        val g = BalloonGame(seed = 3)
        repeat(300) { g.update(dt, emptyList()) }
        val before = g.balloons.size
        val events = g.popNearest(slot = 0, x = 960f, y = 540f)
        assertEquals(1, events.filterIsInstance<BalloonEvent.Popped>().size)
        assertEquals(before - 1, g.balloons.size)
    }

    @Test
    fun celebratesEveryTenPops() {
        val g = BalloonGame(seed = 4)
        var celebrations = 0
        var frames = 0
        while (g.popped < 20 && frames < 60 * 120) {
            g.update(dt, emptyList())
            if (frames % 15 == 0) celebrations += g.popNearest(0, 960f, 540f).count { it is BalloonEvent.Celebrate }
            frames++
        }
        assertEquals(20, g.popped)
        assertEquals(2, celebrations)
    }

    @Test
    fun magnetPullsNearbyBalloonTowardsBird() {
        val g = BalloonGame(seed = 5)
        repeat(200) { g.update(dt, emptyList()) }
        val b = g.balloons.first()
        // Put a bird a little to the right of the balloon, out of touching range.
        val bird = Bird(0, b.x + 200f, b.y)
        val x0 = b.x
        g.update(dt, listOf(bird))
        assertTrue(b.x > x0, "balloon drifted towards the bird")
    }
}
