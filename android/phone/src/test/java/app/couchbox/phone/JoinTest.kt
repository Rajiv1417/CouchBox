package app.couchbox.phone

import android.app.Activity
import app.couchbox.core.Proto
import app.couchbox.core.TvServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** Behind Magic Remote the phone joins quietly, and a game opened on the TV is noticed once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JoinTest {
    private fun run(server: TvServer, ms: Int) = repeat(ms / 20) {
        server.update(0.02f)
        server.snapshot()
        Thread.sleep(20)
        ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)   // also moves Android's clock on
    }

    @Test fun joinsQuietlyAndNoticesGames() {
        val app = Robolectric.buildActivity(Activity::class.java).setup().get()
        val client = CouchClient(app, MotionInput(app))
        val server = TvServer(4827, port = Proto.PORT)
        try {
            client.join("127.0.0.1", 1111)
            assertEquals("nothing shows while joining", LinkState.IDLE, client.state)
            server.start()
            run(server, 1_000)
            assertEquals("wrong code", LinkState.IDLE, client.state)
            client.join("127.0.0.1", 1111)
            assertTrue("does not keep asking with a refused code", !client.busy)

            client.join("127.0.0.1", 4827)
            run(server, 1_500)
            assertEquals(LinkState.CONNECTED, client.state)
            assertEquals(0, client.gamesOpened)
            server.setScreen(Proto.SCREEN_BALLOONS)
            run(server, 1_500)
            assertEquals(1, client.gamesOpened)

            // Joining while a game is already up must not count as opening one.
            client.disconnect()
            run(server, 300)
            client.join("127.0.0.1", 4827)
            run(server, 1_500)
            assertEquals(LinkState.CONNECTED, client.state)
            assertEquals(1, client.gamesOpened)
            server.setScreen(Proto.SCREEN_LOBBY)
            run(server, 1_500)
            server.setScreen(Proto.SCREEN_PARTY, 0)
            run(server, 1_500)
            assertEquals(2, client.gamesOpened)
        } finally {
            client.close()
            server.close()
        }
    }
}
