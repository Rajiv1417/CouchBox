package app.couchbox.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import app.couchbox.core.Game
import app.couchbox.core.PlayerView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the TV home screen in its main states to build/shots, to look at without a TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeShots {
    private fun player(slot: Int, name: String, x: Float, y: Float, frozen: Boolean = false, paused: Boolean = false) = PlayerView(
        slot, name, 8 + slot * 5, 9, 60, 0, 0, 0f, 0f, 0f, 5, true, x, y, x, y, 0f, paused, frozen,
    )

    private fun shot(name: String, s: HomeState) {
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val painter = HomePainter(RuntimeEnvironment.getApplication())
        repeat(40) { painter.draw(Canvas(bmp), s, 0.05f) }
        val f = File("build/shots/$name.png").apply { parentFile?.mkdirs() }
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun state(
        players: List<PlayerView> = emptyList(),
        game: Game? = Game.MAZE,
        setting: GameController.Setting? = null,
        update: String = "Update check",
        primary: Boolean = false,
        on: Boolean = false,
        status: String = "Marble Maze: pehle phone jodo",
        error: String? = null,
    ) = HomeState("4827", "192.168.1.34", error, players, game, setting, "8:45 PM", update, primary, on, on, status)

    @Test fun empty() = shot("tv_empty", state())

    @Test fun carrom() = shot(
        "tv_carrom",
        state(
            listOf(player(0, "Rajeev", 0.6f, -0.4f), player(1, "samsung SM-S911B", -0.7f, 0.5f)), Game.CARROM, on = true,
            status = "Carrom: Phone se nishana lagao  ·  OK dabao, ya phone par tap karo",
        ),
    )

    @Test fun scrolled() = shot("tv_scrolled", state(listOf(player(0, "Rajeev", 0f, 0f)), Game.DOTS, status = "Dots & Boxes: Dibbe banao  ·  OK dabao, ya phone par tap karo"))

    @Test fun full() = shot(
        "tv_full",
        state(
            listOf(player(0, "Rajeev", 0f, 0f), player(1, "Priya", 0.9f, 0.9f), player(2, "Amit", -0.4f, 0f), player(3, "Papa", 0f, 0f, frozen = true)),
            null, GameController.Setting.UPDATE, "Update karo", true, true, "Naya build 1031 taiyar hai (abhi 1027)  ·  OK dabao",
        ),
    )

    @Test fun error() = shot("tv_error", state(error = "UDP port 47800: address already in use"))
}
