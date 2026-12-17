package app.couchbox.phone

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.couchbox.core.Proto
import app.couchbox.phone.magic.AirPointer
import app.couchbox.phone.magic.BluetoothRemote
import app.couchbox.phone.magic.MagicHub
import app.couchbox.phone.magic.MagicRemoteScreen
import app.couchbox.phone.magic.RemoteKey
import app.couchbox.phone.magic.WifiRemote
import app.couchbox.updater.UpdateManager

private val BG = Color(0xFF14161C)
private val PANEL = Color(0xFF232733)
private val INK = Color(0xFFE8EAF0)
private val QUIET = Color(0xFFB0B6C3)
private val ACCENT = Color(0xFFFFD23F)
private val GREY = Color(0xFF8A90A0)
private val PLAYER_COLORS = listOf(Color(0xFFFF5A5F), Color(0xFF3FA7FF), Color(0xFFFFD23F), Color(0xFF3FD17A))

class MainActivity : ComponentActivity() {
    private lateinit var motion: MotionInput
    private lateinit var client: CouchClient
    private lateinit var updates: UpdateManager
    private val updateTick = mutableIntStateOf(0)

    // Magic Remote (Wi-Fi or Bluetooth air mouse), created when first opened.
    private val magicOpen = mutableStateOf(false)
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
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        motion = MotionInput(this)
        client = CouchClient(this, motion)
        updates = UpdateManager(this, "couchbox-phone.apk")
        updates.onChange = { runOnUiThread { updateTick.intValue++ } }
        updates.check(force = true)
        val prefs = getSharedPreferences("couchbox", Context.MODE_PRIVATE)
        val savedIp = prefs.getString("ip", "") ?: ""
        val savedCode = prefs.getString("code", "") ?: ""

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val hub = magicHub
                val pointer = airPointer
                val remoteLinked = magicOpen.value && hub != null && hub.mode != MagicHub.Mode.NONE
                // Portrait everywhere except while playing a game that wants the phone sideways
                // (Marble Maze). Gubbare is played upright.
                val wantOrientation = when {
                    magicOpen.value -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    client.state == LinkState.CONNECTED && client.screenId == Proto.SCREEN_MAZE ->
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                SideEffect {
                    if (requestedOrientation != wantOrientation) requestedOrientation = wantOrientation
                    // Dark status-bar icons on the white remote, light ones elsewhere.
                    WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = remoteLinked
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = if (remoteLinked) Color.White else BG,
                ) {
                  // Keep everything clear of the status bar, the navigation bar and any notch.
                  Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    if (magicOpen.value && hub != null && pointer != null) {
                        MagicRemoteScreen(
                            hub = hub,
                            pointer = pointer,
                            onClose = { magicOpen.value = false },
                            onAllowBluetooth = { askBluetoothPermission() },
                            onMakeVisible = { makeVisible() },
                        )
                    } else if (client.state == LinkState.CONNECTED && client.screenId == Proto.SCREEN_BALLOONS) {
                        KidsPad(client)
                    } else if (client.state == LinkState.CONNECTED) {
                        ControllerScreen(client)
                    } else {
                        ConnectScreen(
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
fun ConnectScreen(
    client: CouchClient,
    hasMotion: Boolean,
    savedIp: String,
    savedCode: String,
    update: UpdateUi,
    onMagicRemote: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var ip by remember { mutableStateOf(savedIp) }
    var code by remember { mutableStateOf(savedCode) }
    val busy = client.state == LinkState.CONNECTING

    // Look for TVs as soon as the screen opens; fill in the address when exactly one answers.
    LaunchedEffect(Unit) { client.discover() }
    LaunchedEffect(client.found.size) {
        if (client.found.size == 1 && client.found[0].address != ip) ip = client.found[0].address
    }

    Row(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text("CouchBox", color = INK, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Keep the phone on the same Wi-Fi as the TV, and open CouchBox on the TV to see its room code.",
                color = QUIET,
                fontSize = 14.sp,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = { client.discover() }, enabled = !busy) { Text("Find TV") }
            Spacer(Modifier.height(10.dp))
            for (tv in client.found) {
                Text(
                    text = "${tv.name}  ·  ${tv.address}",
                    color = INK,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (tv.address == ip) PANEL.copy(alpha = 1f) else PANEL.copy(alpha = 0.6f))
                        .clickable { ip = tv.address }
                        .padding(14.dp),
                )
                Spacer(Modifier.height(6.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text("Magic Remote", color = INK, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                "Point the phone at the TV to move a cursor anywhere on the TV, LG style. Uses Wi-Fi when it can, Bluetooth otherwise.",
                color = QUIET,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(6.dp))
            Button(onClick = onMagicRemote) { Text("Open Magic Remote") }
            if (!hasMotion) {
                Spacer(Modifier.height(10.dp))
                Text("This phone has no orientation sensor, so tilt will not work.", color = PLAYER_COLORS[0], fontSize = 14.sp)
            }
        }

        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            OutlinedTextField(
                value = ip,
                onValueChange = { ip = it.trim() },
                label = { Text("TV address") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { v -> code = v.filter { it.isDigit() }.take(4) },
                label = { Text("Room code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    onSave(ip, code)
                    client.connect(ip, code.toIntOrNull() ?: 0)
                },
                enabled = !busy && ip.isNotBlank() && code.length == 4,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (busy) "Connecting..." else "Connect")
            }
            Spacer(Modifier.height(10.dp))
            if (client.statusText.isNotEmpty()) {
                Text(client.statusText, color = ACCENT, fontSize = 14.sp)
            }
            Spacer(Modifier.height(16.dp))
            UpdateRow(update)
        }
    }
}

/** What the connect screen needs from the updater; [tick] changes whenever its state does. */
class UpdateUi(val manager: UpdateManager, val tick: Int, val openPermission: () -> Unit)

@Composable
fun UpdateRow(update: UpdateUi) {
    val m = update.manager
    val build = "Build ${m.currentBuild}"
    when (m.phase) {
        UpdateManager.Phase.AVAILABLE -> {
            Button(onClick = { m.downloadAndInstall() }, modifier = Modifier.fillMaxWidth()) {
                Text("Update to build ${m.latestBuild}")
            }
            m.message?.let { Text(it, color = QUIET, fontSize = 13.sp) }
        }
        UpdateManager.Phase.NEEDS_PERMISSION -> {
            Text("Allow CouchBox to install updates, then come back.", color = ACCENT, fontSize = 14.sp)
            Button(onClick = update.openPermission, modifier = Modifier.fillMaxWidth()) { Text("Open setting") }
        }
        UpdateManager.Phase.DOWNLOADING -> Text("$build  ·  downloading update ${m.progress}%", color = QUIET, fontSize = 14.sp)
        UpdateManager.Phase.INSTALLING -> Text("$build  ·  confirm the install on screen", color = QUIET, fontSize = 14.sp)
        UpdateManager.Phase.ERROR -> {
            Text(m.message ?: "Update error", color = ACCENT, fontSize = 13.sp)
            TextButton(onClick = {
                if (m.latestBuild > m.currentBuild) m.downloadAndInstall() else m.check(force = true)
            }) { Text("Try again", color = INK) }
        }
        UpdateManager.Phase.UP_TO_DATE -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$build  ·  up to date", color = QUIET, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { m.check(force = true) }) { Text("Check again", color = INK) }
        }
        else -> Text("$build  ·  checking for updates...", color = QUIET, fontSize = 14.sp)
    }
}

@Composable
fun ControllerScreen(client: CouchClient) {
    val color = PLAYER_COLORS[client.playerSlot.coerceIn(0, PLAYER_COLORS.size - 1)]
    Box(modifier = Modifier.fillMaxSize().background(color.copy(alpha = 0.16f))) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Player ${client.playerSlot + 1}", color = color, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(18.dp))
            Text(
                if (client.pingMs >= 0) "Ping ${client.pingMs} ms" else "Ping ...",
                color = INK,
                fontSize = 16.sp,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { client.disconnect() }) { Text("Disconnect", color = INK) }
        }

        Row(
            modifier = Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 64.dp, bottom = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PadButton("A", color, Proto.BTN_A, client, Modifier.size(150.dp), round = true)
            Spacer(Modifier.weight(1f))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PadButton("Recenter", GREY, Proto.BTN_RECENTER, client, Modifier.size(width = 170.dp, height = 60.dp), round = false)
                PadButton("Pause", GREY, Proto.BTN_PAUSE, client, Modifier.size(width = 170.dp, height = 60.dp), round = false)
                Text("Tilt to play  ·  A to start a game", color = QUIET, fontSize = 13.sp)
            }
            Spacer(Modifier.weight(1f))
            PadButton("B", color, Proto.BTN_B, client, Modifier.size(150.dp), round = true)
        }
    }
}

@Composable
fun PadButton(label: String, color: Color, bit: Int, client: CouchClient, modifier: Modifier, round: Boolean) {
    var pressed by remember { mutableStateOf(false) }
    val shape = if (round) CircleShape else RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (pressed) color else color.copy(alpha = 0.5f))
            .pointerInput(bit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        client.press(bit)
                        try {
                            awaitRelease()
                        } finally {
                            pressed = false
                            client.release(bit)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = if (round) 40.sp else 20.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Gubbare's controller for small children: the whole screen is one button (A) with a
 * big balloon on it, so there are no small buttons to press by mistake. The screen
 * orientation is locked while it shows, so turning the phone over cannot flip the tilt.
 */
@Composable
fun KidsPad(client: CouchClient) {
    val color = PLAYER_COLORS[client.playerSlot.coerceIn(0, PLAYER_COLORS.size - 1)]
    val context = LocalContext.current

    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(color.copy(alpha = 0.22f))
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        client.press(Proto.BTN_A)
                        try {
                            awaitRelease()
                        } finally {
                            pressed = false
                            client.release(Proto.BTN_A)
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
    }
}
