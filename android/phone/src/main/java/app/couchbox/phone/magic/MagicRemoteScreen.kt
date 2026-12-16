package app.couchbox.phone.magic

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BG = Color(0xFF14161C)
private val PANEL = Color(0xFF232733)
private val KEY = Color(0xFF2E3340)
private val INK = Color(0xFFE8EAF0)
private val QUIET = Color(0xFFB0B6C3)
private val ACCENT = Color(0xFFFFD23F)
private val GOOD = Color(0xFF3FD17A)

/**
 * LG Magic Remote style controls: point and move the phone for the cursor, tap the pad to click,
 * swipe it to scroll, plus Back, Home, D-pad, volume and play/pause. Goes over Wi-Fi when the TV's
 * CouchBox Wi-Fi remote answers, otherwise over Bluetooth (no TV app needed).
 */
@Composable
fun MagicRemoteScreen(
    hub: MagicHub,
    pointer: AirPointer,
    onClose: () -> Unit,
    onAllowBluetooth: () -> Unit,
    onMakeVisible: () -> Unit,
) {
    val context = LocalContext.current
    BackHandler(onBack = onClose)

    // A remote is held upright, so this screen is portrait.
    DisposableEffect(Unit) {
        val activity = context as? Activity
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
    }

    // Look for the TV on Wi-Fi only while this screen is open.
    DisposableEffect(Unit) {
        hub.wifi.start()
        onDispose { hub.wifi.stop() }
    }

    // The gyro pointer runs while either link is up.
    val linked = hub.mode != MagicHub.Mode.NONE
    DisposableEffect(linked) {
        if (linked) pointer.start()
        onDispose { pointer.stop() }
    }

    Column(modifier = Modifier.fillMaxSize().background(BG).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Magic Remote", color = INK, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = INK) }
        }
        StatusLine(hub)
        Spacer(Modifier.height(12.dp))
        if (linked) {
            Controls(hub, pointer)
        } else {
            Setup(hub, onAllowBluetooth, onMakeVisible)
        }
    }
}

@Composable
private fun StatusLine(hub: MagicHub) {
    val wifi = hub.wifi
    val bt = hub.bluetooth
    val (text, color) = when (hub.mode) {
        MagicHub.Mode.WIFI -> {
            val ping = if (wifi.pingMs >= 0) "  ·  ${wifi.pingMs} ms" else ""
            "Wi-Fi  ·  ${wifi.tvName ?: "TV"}$ping" to GOOD
        }
        MagicHub.Mode.BLUETOOTH -> "Bluetooth  ·  ${bt.connectedName ?: "TV"}" to GOOD
        MagicHub.Mode.NONE -> when {
            bt.status == BluetoothRemote.Status.CONNECTING -> "Connecting over Bluetooth..." to ACCENT
            wifi.status == WifiRemote.Status.WRONG_CODE -> "TV found on Wi-Fi, but the room code is wrong" to ACCENT
            else -> "Looking for the TV..." to QUIET
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(text, color = color, fontSize = 15.sp)
        if (hub.mode == MagicHub.Mode.BLUETOOTH) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { bt.disconnect() }) { Text("Disconnect", color = QUIET, fontSize = 13.sp) }
        }
    }
}

/** Shown until the TV answers: the Wi-Fi way first, then Bluetooth. */
@Composable
private fun Setup(hub: MagicHub, onAllowBluetooth: () -> Unit, onMakeVisible: () -> Unit) {
    val wifi = hub.wifi
    val bt = hub.bluetooth
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text("Wi-Fi (easiest)", color = INK, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        val needCode = wifi.status == WifiRemote.Status.WRONG_CODE || wifi.code.toIntOrNull() == null
        Text(
            if (wifi.status == WifiRemote.Status.WRONG_CODE) {
                "${wifi.tvName ?: "The TV"} says this room code is wrong. Type the code shown in CouchBox on the TV:"
            } else {
                "Phone and TV on the same Wi-Fi. On the TV, open CouchBox and switch on \"Wi-Fi remote\" " +
                    "(one time). The phone finds the TV by itself."
            },
            color = QUIET,
            fontSize = 14.sp,
        )
        if (needCode) {
            Spacer(Modifier.height(8.dp))
            var typed by remember { mutableStateOf(wifi.code) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { v -> typed = v.filter { it.isDigit() }.take(4) },
                    label = { Text("Room code") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { wifi.setCode(typed) }, enabled = typed.length == 4) { Text("Save") }
            }
        }

        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = PANEL)
        Spacer(Modifier.height(14.dp))
        Text("Bluetooth (works without the TV app)", color = INK, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        when (bt.status) {
            BluetoothRemote.Status.NEEDS_PERMISSION -> {
                Text("CouchBox needs permission to use Bluetooth to act as a remote.", color = QUIET, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Button(onClick = onAllowBluetooth) { Text("Allow Bluetooth") }
            }
            BluetoothRemote.Status.BLUETOOTH_OFF -> {
                Text("Turn on Bluetooth on this phone, then come back.", color = QUIET, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { bt.start() }) { Text("Try again") }
            }
            BluetoothRemote.Status.READY, BluetoothRemote.Status.CONNECTING, BluetoothRemote.Status.CONNECTED ->
                Pairing(bt, onMakeVisible)
            BluetoothRemote.Status.UNSUPPORTED, BluetoothRemote.Status.ERROR -> {
                Text(bt.message ?: "Bluetooth remote mode is not available on this phone.", color = QUIET, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Text("Use Wi-Fi instead (above).", color = QUIET, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { bt.start() }) { Text("Try Bluetooth again", color = QUIET) }
            }
            BluetoothRemote.Status.STARTING -> Text("Starting Bluetooth remote...", color = QUIET, fontSize = 14.sp)
        }
    }
}

@Composable
private fun Pairing(remote: BluetoothRemote, onMakeVisible: () -> Unit) {
    val context = LocalContext.current
    Column {
        Text(
            "Android TV hides phones in its own Add accessory list, so pair from the phone:\n\n" +
                "1. Make the TV visible: open Settings > Remotes & Accessories > Add accessory on the TV and leave it open.\n" +
                "2. Tap \"Open Bluetooth settings\" below, then Pair new device, pick your TV and confirm the code on both.\n" +
                "3. Come back here and tap your TV in the list below.\n\n" +
                "After that it connects by itself every time.",
            color = QUIET,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                try {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                } catch (e: Exception) {
                    // No settings screen to open; the steps above still apply.
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Open Bluetooth settings") }
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = onMakeVisible, modifier = Modifier.fillMaxWidth()) {
            Text("Also make this phone visible (if the TV is searching)", color = QUIET, fontSize = 13.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Already paired? Tap your TV:", color = INK, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { remote.refreshPaired() }) { Text("Refresh", color = QUIET) }
        }
        if (remote.paired.isEmpty()) {
            Text("No paired devices yet.", color = QUIET, fontSize = 14.sp)
        }
        for (device in remote.paired) {
            val name = try {
                device.name
            } catch (e: SecurityException) {
                null
            } ?: device.address
            Text(
                text = name,
                color = INK,
                fontSize = 16.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(PANEL)
                    .clickable { remote.connect(device) }
                    .padding(14.dp),
            )
        }
        remote.message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = ACCENT, fontSize = 14.sp)
        }
    }
}

@Composable
private fun Controls(hub: MagicHub, pointer: AirPointer) {
    val view = LocalView.current
    val buzz = { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
    var pointerOn by remember { mutableStateOf(pointer.enabled) }
    var speed by remember { mutableFloatStateOf(pointer.sensitivity) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundKey("Back", 64.dp) { buzz(); hub.key(RemoteKey.BACK) }
            RoundKey("Home", 64.dp) { buzz(); hub.key(RemoteKey.HOME) }
            RoundKey("Mute", 64.dp) { buzz(); hub.key(RemoteKey.MUTE) }
        }
        Spacer(Modifier.height(12.dp))

        // Click and scroll pad.
        var scrollAcc by remember { mutableFloatStateOf(0f) }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(PANEL)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { pointer.touching = true; scrollAcc = 0f },
                        onDragEnd = { pointer.touching = false },
                        onDragCancel = { pointer.touching = false },
                    ) { change, dragAmount ->
                        change.consume()
                        scrollAcc += dragAmount
                        val step = 36f
                        while (scrollAcc >= step) {
                            hub.wheel(1)
                            scrollAcc -= step
                        }
                        while (scrollAcc <= -step) {
                            hub.wheel(-1)
                            scrollAcc += step
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            pointer.touching = true
                            tryAwaitRelease()
                            pointer.touching = false
                        },
                        onTap = {
                            buzz()
                            hub.click()
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (pointerOn) "Point the phone's top at the TV and move it\n\nTap here to click\nSwipe up or down to scroll" else "Pointer is off\n\nTap here to click\nSwipe up or down to scroll",
                color = QUIET,
                fontSize = 16.sp,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(12.dp))

        // D-pad.
        Box(modifier = Modifier.size(196.dp).align(Alignment.CenterHorizontally)) {
            RoundKey("▲", 58.dp, Modifier.align(Alignment.TopCenter)) { buzz(); hub.key(RemoteKey.UP) }
            RoundKey("▼", 58.dp, Modifier.align(Alignment.BottomCenter)) { buzz(); hub.key(RemoteKey.DOWN) }
            RoundKey("◀", 58.dp, Modifier.align(Alignment.CenterStart)) { buzz(); hub.key(RemoteKey.LEFT) }
            RoundKey("▶", 58.dp, Modifier.align(Alignment.CenterEnd)) { buzz(); hub.key(RemoteKey.RIGHT) }
            RoundKey("OK", 72.dp, Modifier.align(Alignment.Center), ACCENT, Color(0xFF14161C)) { buzz(); hub.key(RemoteKey.OK) }
        }
        Spacer(Modifier.height(12.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundKey("Vol −", 64.dp) { buzz(); hub.key(RemoteKey.VOL_DOWN) }
            RoundKey("⏯", 64.dp) { buzz(); hub.key(RemoteKey.PLAY_PAUSE) }
            RoundKey("Vol +", 64.dp) { buzz(); hub.key(RemoteKey.VOL_UP) }
        }
        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Speed", color = QUIET, fontSize = 14.sp)
            Spacer(Modifier.width(8.dp))
            for ((label, value) in listOf("Slow" to 0.6f, "Normal" to 1f, "Fast" to 1.5f)) {
                val selected = speed == value
                Text(
                    text = label,
                    color = if (selected) Color(0xFF14161C) else INK,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) ACCENT else KEY)
                        .clickable {
                            speed = value
                            pointer.sensitivity = value
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Text("Pointer", color = QUIET, fontSize = 14.sp)
            Spacer(Modifier.width(6.dp))
            Switch(checked = pointerOn, onCheckedChange = {
                pointerOn = it
                pointer.enabled = it
            })
        }

        // Typing into the TV's text boxes (search etc.) needs CouchBox keyboard on the TV.
        if (hub.mode == MagicHub.Mode.WIFI) {
            var typed by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it.take(100) },
                    placeholder = { Text("Type on TV") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                RoundKey("⌫", 48.dp) { buzz(); hub.key(RemoteKey.BACKSPACE) }
                Spacer(Modifier.width(6.dp))
                RoundKey("Send", 52.dp, background = ACCENT, textColor = Color(0xFF14161C)) {
                    buzz()
                    if (typed.isNotEmpty()) {
                        hub.text(typed)
                        typed = ""
                    } else {
                        hub.key(RemoteKey.ENTER)
                    }
                }
            }
        }
    }
}

@Composable
private fun RoundKey(
    label: String,
    size: Dp,
    modifier: Modifier = Modifier,
    background: Color = KEY,
    textColor: Color = INK,
    onTap: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onTap),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = textColor, fontSize = if (label.length > 3) 14.sp else 18.sp, fontWeight = FontWeight.Bold)
    }
}
