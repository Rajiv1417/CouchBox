package app.couchbox.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.couchbox.core.Game
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the phone's home screens to build/shots, to look at without a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w392dp-h1700dp-440dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeShots {
    private fun shot(name: String, content: @Composable () -> Unit) = captureRoboImage("build/shots/$name.png") {
        MaterialTheme { Box(Modifier.fillMaxSize().background(Look.page)) { content() } }
    }

    private fun ui(
        tvs: List<FoundTv> = listOf(FoundTv("Hisense A4G", "192.168.1.34")),
        code: String = "4827",
        ip: String = "192.168.1.34",
        searching: Boolean = false,
        message: String = "",
        linked: LinkedTv? = null,
        opening: Game? = null,
        update: UpdateLine = UpdateLine("Build 1027  ·  sabse naya", "Update check", false) {},
    ) = HomeUi(linked, opening, tvs, searching, false, message, ip, code, true, update)

    @Composable
    private fun Home(ui: HomeUi) = HomeScreen(ui, {}, {}, {}, {}, {}, {}, {})

    @Test fun found() = shot("ph_found") { Home(ui()) }

    @Test fun searching() = shot("ph_searching") { Home(ui(emptyList(), "48", "", true)) }

    @Test fun twoTvs() = shot("ph_two") {
        Home(
            ui(
                listOf(FoundTv("Hisense A4G", "192.168.1.34"), FoundTv("Bedroom TV", "192.168.1.51")),
                message = "Code galat hai. TV par dekh kar daalo.",
                update = UpdateLine("Naya build 1031 taiyar hai", "Update", true) {},
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-420dpi")
    fun small() = shot("ph_small") { Home(ui()) }

    @Test fun linked() = shot("ph_linked") { Home(ui(linked = LinkedTv("Hisense A4G", 0, 9), opening = Game.CARROM)) }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-440dpi")
    fun maze() = shot("ph_maze") { MazePad(2, 9, {}, {}, {}) }
}
