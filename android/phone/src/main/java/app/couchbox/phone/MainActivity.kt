package app.couchbox.phone

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.sp
import app.couchbox.core.Proto
import app.couchbox.phone.magic.AirPointer
import app.couchbox.phone.magic.BluetoothRemote
import app.couchbox.phone.magic.MagicHub
import app.couchbox.phone.magic.MagicRemoteScreen
import app.couchbox.phone.magic.RemoteKey
import app.couchbox.phone.magic.WifiRemote
import app.couchbox.updater.UpdateManager
import kotlinx.coroutines.delay

private val PLAYER_COLORS = Look.players

class MainActivity : ComponentActivity() {
    private lateinit var motion: MotionInput
    private lateinit var client: CouchClient
    private lateinit var updates: UpdateManager
    private val updateTick = mutableIntStateOf(0)

    // Magic Remote (Wi-Fi or Bluetooth air mouse), created when first opened.
    private val magicOpen = mutableStateOf(false)
    private val psPadOpen = mutableStateOf(false)
    /** The remote gave way to a game and returns when that ends. */
    private val backToMagic = mutableStateOf(false)
    private var bluetoothRemote: BluetoothRemote? = null
    private var magicHub: MagicHub? = null
    private var airPointer: AirPointer? = null
    private val bluetoothPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        bluetoothRemote?.start()
    }
    private val discoverable = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        bluetoothRemote?.refreshPaired()
    }

    private fun openMagicRemote() {
        val remote = bluetoothRemote ?: BluetoothRemote(this).also { bluetoothRemote = it }
        val hub = magicHub ?: MagicHub(remote, WifiRemote(this)).also { magicHub = it }
        if (airPointer == null) airPointer = AirPointer(this) { dx, dy -> hub.move(dx, dy) }
        magicOpen.value = true
        // No permission pop-up here: Wi-Fi may be all that's needed. The Bluetooth part of the
        // screen has its own "Allow Bluetooth" button.
        remote.start()
    }

    private fun askBluetoothPermission() {
        val needed = bluetoothRemote?.neededPermissions() ?: emptyArray()
        if (needed.isEmpty()) bluetoothRemote?.start() else bluetoothPermissions.launch(needed)
    }

    private fun makeVisible() {
        try {
            discoverable.launch(
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180),
            )
        } catch (e: Exception) {
            // Some phones block this; pairing from the phone's Bluetooth settings still works.
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        motion = MotionInput(this)
        client = CouchClient(this, motion)
        client.playerName = getSharedPreferences("couchbox", Context.MODE_PRIVATE).getString("name", "") ?: ""
        updates = UpdateManager(this, "couchbox-phone.apk")
        updates.onChange = { runOnUiThread { updateTick.intValue++ } }
        updates.check(force = true)
        val prefs = getSharedPreferences("couchbox", Context.MODE_PRIVATE)
        val savedIp = prefs.getString("ip", "") ?: ""
        val savedCode = prefs.getString("code", "") ?: ""

        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Look.navy, surface = Look.top, background = Look.top, onSurface = Look.navy)) {
                val hub = magicHub
                val pointer = airPointer
                // Behind Magic Remote the phone also joins CouchBox's games, so opening one on the TV
                // turns the remote into that game's controller by itself.
                LaunchedEffect(magicOpen.value) {
                    client.forgetRefusal()
                    while (magicOpen.value && hub != null) {
                        val code = hub.wifi.code.toIntOrNull()
                        if (code != null && hub.wifi.address.isNotBlank()) client.join(hub.wifi.address, code)
                        delay(500)
                    }
                }
                LaunchedEffect(client.gamesOpened) {
                    if (client.gamesOpened > 0 && magicOpen.value && !psPadOpen.value) {
                        magicOpen.value = false
                        backToMagic.value = true
                    }
                }
                // The game the remote opened is over: the phone is the remote again.
                LaunchedEffect(client.screenId, client.state) {
                    if (backToMagic.value && (client.state != LinkState.CONNECTED || client.screenId == Proto.SCREEN_LOBBY)) {
                        backToMagic.value = false
                        openMagicRemote()
                    }
                }
                val padShowing = psPadOpen.value && magicOpen.value && hub != null && pointer != null
                val remoteLinked = magicOpen.value && hub != null && hub.mode != MagicHub.Mode.NONE
                // Portrait everywhere except while playing a game that wants the phone sideways
                // (PS/PSP Controller, Marble Maze, Gubbare).
                val wantOrientation = when {
                    padShowing -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    magicOpen.value -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    client.state == LinkState.CONNECTED && (client.screenId == Proto.SCREEN_MAZE || client.screenId == Proto.SCREEN_BALLOONS) ->
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                SideEffect {
                    if (requestedOrientation != wantOrientation) requestedOrientation = wantOrientation
                    if (Build.VERSION.SDK_INT >= 28) {
                        val targetMode = if (padShowing) {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        } else {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                        }
                        if (window.attributes.layoutInDisplayCutoutMode != targetMode) {
                            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = targetMode }
                        }
                    }
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !padShowing
                        isAppearanceLightNavigationBars = !padShowing
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = if (padShowing) Color(0xFF0C0E16) else if (remoteLinked) Color.White else Look.top,
                ) {
                  Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(if (remoteLinked) Modifier else Modifier.background(Look.page))
                            .windowInsetsPadding(WindowInsets.safeDrawing),
                    ) {
                      if (magicOpen.value && hub != null && pointer != null) {
                          MagicRemoteScreen(
                              hub = hub,
                              pointer = pointer,
                              onClose = {
                                  psPadOpen.value = false
                                  magicOpen.value = false
                              },
                              onAllowBluetooth = { askBluetoothPermission() },
                              onMakeVisible = { makeVisible() },
                              onOpenPsPad = { psPadOpen.value = true },
                          )
                      } else {
                        val on = client.state == LinkState.CONNECTED
                        val room = client.partyCode
                        when {
                            on && client.screenId == Proto.SCREEN_BALLOONS -> {
                                BackHandler { client.launch(null) }
                                KidsPad(client.playerSlot, { client.press(it) }, { client.release(it) }) { client.launch(null) }
                            }
                            on && client.screenId == Proto.SCREEN_MAZE -> {
                                BackHandler { client.launch(null) }
                                MazePad(client.playerSlot, client.pingMs, { client.press(it) }, { client.release(it) }) { client.launch(null) }
                            }
                            on && client.screenId == Proto.SCREEN_PARTY && room != null -> PartyPad(
                                code = room,
                                name = client.playerName.ifBlank { Build.MODEL ?: "" },
                                onName = {
                                    client.playerName = it
                                    prefs.edit().putString("name", it).apply()
                                },
                                onHome = { first ->
                                    if (first) client.launch(null)
                                    else Toast.makeText(this@MainActivity, "Game pehla player band karega", Toast.LENGTH_SHORT).show()
                                },
                            )
                            else -> Home(
                                client = client,
                                hasMotion = motion.hasRotation,
                                savedIp = savedIp,
                                savedCode = savedCode,
                                update = UpdateUi(updates, updateTick.intValue) { updates.openInstallPermission(this@MainActivity) },
                                onMagicRemote = { openMagicRemote() },
                                onSave = { ip, code ->
                                    prefs.edit().putString("ip", ip).putString("code", code).apply()
                                },
                            )
                        }
                    }
                    }
                    if (padShowing && hub != null && pointer != null) {
                        androidx.compose.runtime.DisposableEffect(Unit) {
                            val was = pointer.enabled
                            pointer.enabled = false
                            onDispose { pointer.enabled = was }
                        }
                        app.couchbox.phone.magic.PsControllerScreen(hub) { psPadOpen.value = false }
                    }
                  }
                }
            }
        }
    }

    /** With Magic Remote open and a TV connected, the phone's own volume buttons change the TV's volume. */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val hub = magicHub
        if (magicOpen.value && hub != null && hub.mode != MagicHub.Mode.NONE) {
            when (keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_UP -> {
                    hub.key(RemoteKey.VOL_UP)
                    return true
                }
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    hub.key(RemoteKey.VOL_DOWN)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (magicOpen.value && magicHub?.mode?.let { it != MagicHub.Mode.NONE } == true &&
            (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            return true   // swallow it so the phone's own volume doesn't change
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        motion.start()
        // Back from the phone's Bluetooth settings: pick up a newly paired TV.
        bluetoothRemote?.refreshPaired()
        // Back from the "install unknown apps" screen: carry on with the update if it is now allowed.
        if (updates.phase == UpdateManager.Phase.NEEDS_PERMISSION && updates.canInstall()) {
            updates.downloadAndInstall()
        } else {
            updates.check()
        }
    }

    override fun onPause() {
        super.onPause()
        motion.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        client.close()
        airPointer?.stop()
        magicHub?.wifi?.stop()
        bluetoothRemote?.stop()
    }
}

@Composable
private fun Home(
    client: CouchClient,
    hasMotion: Boolean,
    savedIp: String,
    savedCode: String,
    update: UpdateUi,
    onMagicRemote: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var ip by rememberSaveable { mutableStateOf(savedIp) }
    var code by rememberSaveable { mutableStateOf(savedCode) }
    val busy = client.state == LinkState.CONNECTING

    // Look for TVs as soon as the screen opens; fill in the address when exactly one answers.
    LaunchedEffect(Unit) { if (client.found.isEmpty()) client.discover() }
    LaunchedEffect(client.found.size) {
        if (client.found.size == 1 && client.found[0].address != ip) ip = client.found[0].address
    }

    HomeScreen(
        ui = HomeUi(
            tvs = client.found,
            searching = client.searching,
            linked = if (client.state == LinkState.CONNECTED) {
                LinkedTv(client.found.firstOrNull { it.address == ip }?.name ?: "TV", client.playerSlot, client.pingMs)
            } else {
                null
            },
            opening = client.opening,
            connecting = busy,
            message = if (client.searching) "" else client.statusText,
            ip = ip,
            code = code,
            hasMotion = hasMotion,
            update = updateLine(update),
        ),
        onIp = { ip = it },
        onCode = { code = it },
        onSearch = { client.discover() },
        onConnect = {
            onSave(ip, code)
            client.connect(ip, code.toIntOrNull() ?: 0)
        },
        onLeave = { client.disconnect() },
        onGame = { client.launch(it) },
        onMagicRemote = onMagicRemote,
    )
}

/** What the connect screen needs from the updater; [tick] changes whenever its state does. */
class UpdateUi(val manager: UpdateManager, val tick: Int, val openPermission: () -> Unit)

/** The updater's state as one line and at most one button. */
private fun updateLine(update: UpdateUi): UpdateLine {
    val m = update.manager
    val build = "Build ${m.currentBuild}"
    return when (m.phase) {
        UpdateManager.Phase.AVAILABLE -> UpdateLine("Naya build ${m.latestBuild} taiyar hai", "Update", true) { m.downloadAndInstall() }
        UpdateManager.Phase.NEEDS_PERMISSION -> UpdateLine("CouchBox ko update install karne do, phir wapas aao", "Allow", true, update.openPermission)
        UpdateManager.Phase.DOWNLOADING -> UpdateLine("Update download ho raha hai, ${m.progress}%", null, true) {}
        UpdateManager.Phase.INSTALLING -> UpdateLine("Jo screen khule us par Install dabao", null, true) {}
        UpdateManager.Phase.ERROR -> UpdateLine(m.message ?: "Update nahi hua", "Dobara", m.latestBuild > m.currentBuild) {
            if (m.latestBuild > m.currentBuild) m.downloadAndInstall() else m.check(force = true)
        }
        UpdateManager.Phase.UP_TO_DATE -> UpdateLine("$build  ·  sabse naya", "Update check", false) { m.check(force = true) }
        else -> UpdateLine("$build  ·  update check ho raha hai", null, false) {}
    }
}

/**
 * Gubbare's controller for small children: the whole screen is one button (A) with a
 * big balloon on it. Home sits in the corner and asks first, so a small hand can't end
 * the game by mistake; the phone's own back gesture leaves at once.
 */
@Composable
fun KidsPad(slot: Int, onPress: (Int) -> Unit, onRelease: (Int) -> Unit, onHome: () -> Unit) {
    val color = PLAYER_COLORS[slot.coerceIn(0, PLAYER_COLORS.size - 1)]
    var pressed by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(asking) {
        if (asking) {
            delay(5_000)
            asking = false
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Look.page)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        onPress(Proto.BTN_A)
                        try {
                            awaitRelease()
                        } finally {
                            pressed = false
                            onRelease(Proto.BTN_A)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight(if (pressed) 0.78f else 0.86f)
                .aspectRatio(1f)
                .clip(CircleShape)
                .background(if (pressed) color else color.copy(alpha = 0.75f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("\uD83C\uDF88", fontSize = 120.sp)
        }
        Column(
            Modifier.align(Alignment.TopStart).padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!asking) {
                PadPill("Home", Color.White, Look.navy) { asking = true }
            } else {
                PadPill("Game band karo", Look.navy, Color.White) { onHome() }
                PadPill("Khelte raho", Color.White, Look.navy) { asking = false }
            }
        }
    }
}

@Composable
private fun PadPill(text: String, back: Color, ink: Color, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(back).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
    ) { Heading(text, 17.sp, ink) }
}
