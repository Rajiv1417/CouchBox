package app.couchbox.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import app.couchbox.core.Game
import app.couchbox.core.PlayerView
import app.couchbox.core.Proto
import app.couchbox.core.TvServer
import app.couchbox.updater.UpdateManager
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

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

    /** The real view with a pretend phone: joins over UDP, asks for a game, and the screen is drawn. */
    private fun game(name: String, game: Game) {
        val app = RuntimeEnvironment.getApplication()
        val port = 47_950 + game.id
        val server = TvServer(4827, port = port).also { it.start() }
        val socket = DatagramSocket()
        fun send(type: Int, size: Int, fill: (java.nio.ByteBuffer) -> Unit) {
            val b = Proto.packet(type, 0, ++seq, size).also(fill).array()
            socket.send(DatagramPacket(b, b.size, InetAddress.getByName("127.0.0.1"), port))
            Thread.sleep(150)
        }
        try {
            val controller = GameController(server, app.getSharedPreferences("t", 0), Sounds())
            val view = GameView(app, server, "192.168.1.34", null, UpdateManager(app, "none.apk"), controller)
            view.layout(0, 0, 1920, 1080)
            send(Proto.HELLO, Proto.HELLO_SIZE) {
                it.putInt(4827)
                Proto.putName(it, "Rajeev", 16)
            }
            send(Proto.REMOTE, Proto.REMOTE_SIZE) {
                it.putFloat(0f).putFloat(0f).putFloat(0f).putFloat(1f)
            }
            send(Proto.LAUNCH, Proto.LAUNCH_SIZE) { it.put(game.id.toByte()).put(1) }
            val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
            repeat(3) { view.draw(Canvas(bmp)) }
            File("build/shots/$name.png").apply { parentFile?.mkdirs() }.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            socket.close()
            server.close()
        }
    }

    private var seq = 0

    @Test fun maze() = game("tv_maze", Game.MAZE)

    @Test fun gubbare() = game("tv_gubbare", Game.GUBBARE)

    /** The Magic Remote's arrow clicks as a touch: posters open, cut-off ones scroll in first. */
    @Test fun arrowClicks() {
        val app = RuntimeEnvironment.getApplication()
        val server = TvServer(4827, port = 47_990)
        try {
            val controller = GameController(server, app.getSharedPreferences("t", 0), Sounds())
            val opened = mutableListOf<Game>()
            controller.onWebGame = { opened.add(it) }
            val view = GameView(app, server, "192.168.1.34", null, UpdateManager(app, "none.apk"), controller)
            var settingClicks = 0
            view.onOk = { if (controller.focusSetting != null) settingClicks++ else controller.onOk(emptyList()) }
            view.layout(0, 0, 960, 540)
            val canvas = Canvas(Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888))
            fun click(x: Float, y: Float) {
                for (a in intArrayOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                    val e = android.view.MotionEvent.obtain(0L, 0L, a, x / 2f, y / 2f, 0)
                    view.onTouchEvent(e)
                    e.recycle()
                }
            }
            click(600f, 280f)
            org.junit.Assert.assertEquals(listOf(Game.LUDO), opened)
            click(1880f, 280f)
            org.junit.Assert.assertEquals(listOf(Game.LUDO), opened)
            org.junit.Assert.assertEquals(GameController.ROWS[0][5], controller.focusGame)
            repeat(80) { view.draw(canvas); Thread.sleep(10) }
            click(1700f, 280f)
            org.junit.Assert.assertEquals(listOf(Game.LUDO, GameController.ROWS[0][6]), opened)
            click(200f, 965f)
            org.junit.Assert.assertEquals(GameController.Setting.UPDATE, controller.focusSetting)
            org.junit.Assert.assertEquals(1, settingClicks)
            click(500f, 60f)
            org.junit.Assert.assertEquals(2, opened.size)
        } finally {
            server.close()
        }
    }
}
