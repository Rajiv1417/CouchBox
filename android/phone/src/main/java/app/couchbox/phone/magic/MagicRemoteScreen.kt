package app.couchbox.phone.magic

import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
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

private val BG = Color.Transparent
private val PANEL = Color.White
private val KEY = Color(0xFFE8E7F3)
private val INK = Color(0xFF1B1F63)
private val QUIET = Color(0xFF5B5F8A)
private val ACCENT = Color(0xFFA84300)
private val GOOD = Color(0xFF157A43)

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

    if (linked) {
        Controls(hub, pointer, onClose)
        return
    }
    Column(modifier = Modifier.fillMaxSize().background(BG).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Magic Remote", color = INK, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close", color = INK) }
        }
        StatusLine(hub)
        Spacer(Modifier.height(12.dp))
        Setup(hub, onAllowBluetooth, onMakeVisible)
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

// Google TV remote look.
private val G_BG = Color(0xFFF8F7FD)
private val G_PAD = Color(0xFFE8E7F3)
private val G_KEY = Color(0xFFE8E7F3)
private val G_LIGHT = Color(0xFF1B1C24)     // icons and text
private val G_DIM = Color(0xFF5F6170)
private val G_OK = Color(0xFF1B1C24)
private val G_DARK = Color(0xFF14151C)      // the round mic key

private enum class Glyph { POINTER, MIC, CLOSE, MORE, POWER, KEYBOARD, GAMEPAD, BACK, HOME, PLAY_PAUSE, MUTE, VOL_DOWN, VOL_UP, CHEVRON }

/** Simple line icons, drawn so the app needs no icon library. */
@Composable
private fun GlyphIcon(glyph: Glyph, color: Color, size: Dp, rotation: Float = 0f) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val st = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * w, y * w)
        when (glyph) {
            Glyph.CLOSE -> {
                drawLine(color, p(0.2f, 0.2f), p(0.8f, 0.8f), st.width, StrokeCap.Round)
                drawLine(color, p(0.8f, 0.2f), p(0.2f, 0.8f), st.width, StrokeCap.Round)
            }
            Glyph.POINTER -> drawPath(
                Path().apply {
                    moveTo(0.28f * w, 0.12f * w); lineTo(0.28f * w, 0.78f * w); lineTo(0.44f * w, 0.62f * w)
                    lineTo(0.56f * w, 0.88f * w); lineTo(0.66f * w, 0.83f * w); lineTo(0.54f * w, 0.58f * w)
                    lineTo(0.76f * w, 0.58f * w); close()
                },
                color,
            )
            Glyph.MIC -> {
                drawRoundRect(color, p(0.36f, 0.1f), androidx.compose.ui.geometry.Size(w * 0.28f, w * 0.48f), androidx.compose.ui.geometry.CornerRadius(w * 0.14f))
                drawArc(color, 0f, 180f, false, p(0.24f, 0.3f), androidx.compose.ui.geometry.Size(w * 0.52f, w * 0.42f), style = Stroke(w * 0.07f, cap = StrokeCap.Round))
                drawLine(color, p(0.5f, 0.72f), p(0.5f, 0.88f), w * 0.07f, StrokeCap.Round)
            }
            Glyph.POWER -> {
                drawArc(color, -60f, 300f, false, p(0.2f, 0.22f), androidx.compose.ui.geometry.Size(w * 0.6f, w * 0.6f), style = Stroke(w * 0.08f, cap = StrokeCap.Round))
                drawLine(color, p(0.5f, 0.12f), p(0.5f, 0.48f), w * 0.08f, StrokeCap.Round)
            }
            Glyph.MORE -> for (y in listOf(0.2f, 0.5f, 0.8f)) drawCircle(color, w * 0.08f, p(0.5f, y))
            Glyph.KEYBOARD -> {
                drawRoundRect(color, p(0.08f, 0.25f), androidx.compose.ui.geometry.Size(w * 0.84f, w * 0.5f), androidx.compose.ui.geometry.CornerRadius(w * 0.08f), style = Stroke(w * 0.07f))
                for (row in 0..1) for (col in 0..3) drawCircle(color, w * 0.035f, p(0.24f + col * 0.17f, 0.4f + row * 0.13f))
                drawLine(color, p(0.32f, 0.64f), p(0.68f, 0.64f), w * 0.06f, StrokeCap.Round)
            }
            Glyph.BACK -> {
                drawLine(color, p(0.2f, 0.5f), p(0.8f, 0.5f), st.width, StrokeCap.Round)
                drawPath(Path().apply { moveTo(0.45f * w, 0.25f * w); lineTo(0.2f * w, 0.5f * w); lineTo(0.45f * w, 0.75f * w) }, color, style = st)
            }
            Glyph.HOME -> drawPath(
                Path().apply {
                    moveTo(0.2f * w, 0.85f * w); lineTo(0.2f * w, 0.45f * w); lineTo(0.5f * w, 0.18f * w)
                    lineTo(0.8f * w, 0.45f * w); lineTo(0.8f * w, 0.85f * w); lineTo(0.6f * w, 0.85f * w)
                    lineTo(0.6f * w, 0.62f * w); lineTo(0.4f * w, 0.62f * w); lineTo(0.4f * w, 0.85f * w); close()
                },
                color, style = st,
            )
            Glyph.PLAY_PAUSE -> {
                drawPath(Path().apply { moveTo(0.15f * w, 0.25f * w); lineTo(0.5f * w, 0.5f * w); lineTo(0.15f * w, 0.75f * w); close() }, color)
                drawLine(color, p(0.65f, 0.27f), p(0.65f, 0.73f), w * 0.1f, StrokeCap.Round)
                drawLine(color, p(0.85f, 0.27f), p(0.85f, 0.73f), w * 0.1f, StrokeCap.Round)
            }
            Glyph.MUTE, Glyph.VOL_DOWN, Glyph.VOL_UP -> {
                drawPath(
                    Path().apply {
                        moveTo(0.12f * w, 0.4f * w); lineTo(0.3f * w, 0.4f * w); lineTo(0.5f * w, 0.22f * w)
                        lineTo(0.5f * w, 0.78f * w); lineTo(0.3f * w, 0.6f * w); lineTo(0.12f * w, 0.6f * w); close()
                    },
                    color, style = Stroke(w * 0.07f, join = StrokeJoin.Round),
                )
                if (glyph != Glyph.MUTE) {
                    drawArc(color, -45f, 90f, false, p(0.42f, 0.36f), androidx.compose.ui.geometry.Size(w * 0.28f, w * 0.28f), style = Stroke(w * 0.07f, cap = StrokeCap.Round))
                }
                if (glyph == Glyph.VOL_UP) {
                    drawArc(color, -45f, 90f, false, p(0.36f, 0.24f), androidx.compose.ui.geometry.Size(w * 0.52f, w * 0.52f), style = Stroke(w * 0.07f, cap = StrokeCap.Round))
                }
                if (glyph == Glyph.MUTE) {
                    drawLine(color, p(0.62f, 0.38f), p(0.86f, 0.62f), w * 0.07f, StrokeCap.Round)
                    drawLine(color, p(0.86f, 0.38f), p(0.62f, 0.62f), w * 0.07f, StrokeCap.Round)
                }
            }
            Glyph.CHEVRON -> rotate(rotation, pivot = center) {
                drawPath(Path().apply { moveTo(0.25f * w, 0.62f * w); lineTo(0.5f * w, 0.37f * w); lineTo(0.75f * w, 0.62f * w) }, color, style = st)
            }
            Glyph.GAMEPAD -> {
                drawRoundRect(color, p(0.08f, 0.28f), androidx.compose.ui.geometry.Size(w * 0.84f, w * 0.46f), androidx.compose.ui.geometry.CornerRadius(w * 0.22f), style = Stroke(w * 0.08f))
                drawLine(color, p(0.24f, 0.51f), p(0.40f, 0.51f), w * 0.08f, StrokeCap.Round)
                drawLine(color, p(0.32f, 0.43f), p(0.32f, 0.59f), w * 0.08f, StrokeCap.Round)
                drawCircle(color, w * 0.055f, p(0.68f, 0.45f))
                drawCircle(color, w * 0.055f, p(0.76f, 0.56f))
            }
        }
    }
}

@Composable
private fun GKey(size: Dp, background: Color = G_KEY, onTap: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(background).clickable(onClick = onTap),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * The remote, laid out like Google's TV remote: touchpad (or D-pad) in the middle, Back / Home /
 * play-pause under it, mute and volume at the bottom. The phone still works as an air mouse:
 * point it at the TV to move the arrow.
 */
@Composable
private fun Controls(hub: MagicHub, pointer: AirPointer, onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("couchbox", Context.MODE_PRIVATE) }
    val view = LocalView.current
    val buzz: () -> Unit = { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
    var pointerOn by remember { mutableStateOf(pointer.enabled) }
    var speed by remember { mutableFloatStateOf(pointer.sensitivity) }
    var dpad by remember { mutableStateOf(prefs.getBoolean("remote_dpad2", true)) }
    var menuOpen by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var psPadOpen by remember { mutableStateOf(false) }
    if (typing) {
        LiveTyping(hub, name = if (hub.mode == MagicHub.Mode.WIFI) hub.wifi.tvName ?: "TV" else hub.bluetooth.connectedName ?: "TV") { typing = false }
        return
    }
    if (psPadOpen) {
        DisposableEffect(Unit) {
            val was = pointer.enabled
            pointer.enabled = false
            onDispose { pointer.enabled = was }
        }
        PsControllerScreen(hub) { psPadOpen = false }
        return
    }

    val name = when (hub.mode) {
        MagicHub.Mode.WIFI -> hub.wifi.tvName ?: "TV"
        else -> hub.bluetooth.connectedName ?: "TV"
    }
    val via = when (hub.mode) {
        MagicHub.Mode.WIFI -> "Wi-Fi" + if (hub.wifi.pingMs >= 0) " · ${hub.wifi.pingMs} ms" else ""
        else -> "Bluetooth"
    }

    Column(modifier = Modifier.fillMaxSize().background(G_BG).padding(horizontal = 20.dp, vertical = 12.dp)) {
        // Top bar: X, TV name, PSP gamepad, keyboard, menu.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.CLOSE, G_LIGHT, 22.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = G_LIGHT, fontSize = 20.sp, maxLines = 1)
                Text(via, color = G_DIM, fontSize = 12.sp)
            }
            Box(Modifier.size(44.dp).clip(CircleShape).clickable { buzz(); psPadOpen = true }, contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.GAMEPAD, G_LIGHT, 28.dp)
            }
            if (hub.mode == MagicHub.Mode.WIFI) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable { typing = !typing }, contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.KEYBOARD, G_LIGHT, 28.dp)
                }
            }
            Box(Modifier.size(44.dp).clip(CircleShape).clickable { buzz(); hub.key(RemoteKey.POWER) }, contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.POWER, G_LIGHT, 26.dp)
            }
            Box {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable { menuOpen = true }, contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.MORE, G_LIGHT, 24.dp)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("PlayStation / PSP controller") }, onClick = { psPadOpen = true; menuOpen = false })
                    DropdownMenuItem(text = { Text("Play / pause") }, onClick = { hub.key(RemoteKey.PLAY_PAUSE); menuOpen = false })
                    DropdownMenuItem(
                        text = { Text(if (dpad) "Use touchpad" else "Use D-pad") },
                        onClick = {
                            dpad = !dpad
                            prefs.edit().putBoolean("remote_dpad2", dpad).apply()
                            menuOpen = false
                        },
                    )
                    for ((label, value) in listOf("Pointer speed: slow" to 0.6f, "Pointer speed: normal" to 1f, "Pointer speed: fast" to 1.5f)) {
                        DropdownMenuItem(
                            text = { Text(if (speed == value) "✓ $label" else label) },
                            onClick = {
                                speed = value
                                pointer.sensitivity = value
                                menuOpen = false
                            },
                        )
                    }
                    if (hub.mode == MagicHub.Mode.BLUETOOTH) {
                        DropdownMenuItem(text = { Text("Disconnect Bluetooth") }, onClick = { hub.bluetooth.disconnect(); menuOpen = false })
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (dpad) DPad(hub, buzz) else TouchPad(hub, pointer, pointerOn, buzz)
        }
        Spacer(Modifier.height(20.dp))

        // Back, Home, play/pause.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            GKey(68.dp, onTap = { buzz(); hub.key(RemoteKey.BACK) }) { GlyphIcon(Glyph.BACK, G_LIGHT, 28.dp) }
            GKey(86.dp, onTap = { buzz(); hub.key(RemoteKey.HOME) }) { GlyphIcon(Glyph.HOME, G_LIGHT, 30.dp) }
            // Pointer on/off: dark when the air-mouse arrow is on, light (crossed out) when off.
            GKey(68.dp, background = if (pointerOn) G_DARK else G_KEY, onTap = {
                buzz()
                pointerOn = !pointerOn
                pointer.enabled = pointerOn
            }) {
                Box(contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.POINTER, if (pointerOn) Color.White else G_LIGHT, 30.dp)
                    if (!pointerOn) {
                        Canvas(Modifier.size(34.dp)) {
                            drawLine(G_LIGHT, Offset(size.width * 0.15f, size.height * 0.15f), Offset(size.width * 0.85f, size.height * 0.85f), size.width * 0.08f, StrokeCap.Round)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        // Mute, and the volume pill.
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GKey(64.dp, onTap = { buzz(); hub.key(RemoteKey.MUTE) }) { GlyphIcon(Glyph.MUTE, G_LIGHT, 28.dp) }
            Spacer(Modifier.width(14.dp))
            Row(Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(32.dp)).background(G_KEY)) {
                Box(Modifier.weight(1f).fillMaxSize().clickable { buzz(); hub.key(RemoteKey.VOL_DOWN) }, contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.VOL_DOWN, G_LIGHT, 28.dp)
                }
                Box(Modifier.width(2.dp).fillMaxSize().background(G_BG))
                Box(Modifier.weight(1f).fillMaxSize().clickable { buzz(); hub.key(RemoteKey.VOL_UP) }, contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.VOL_UP, G_LIGHT, 28.dp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * "Start typing": the phone keyboard opens by itself and every letter goes to the TV as it is
 * typed; deleting here deletes on the TV, and the keyboard's ✓ presses Enter.
 */
@Composable
private fun LiveTyping(hub: MagicHub, name: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val focus = remember { FocusRequester() }
    var value by remember { mutableStateOf(TextFieldValue("")) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().background(G_BG).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.CLOSE, G_LIGHT, 22.dp)
            }
            Spacer(Modifier.width(12.dp))
            Text(name, color = G_LIGHT, fontSize = 20.sp, maxLines = 1, modifier = Modifier.weight(1f))
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.KEYBOARD, Color(0xFF1A73E8), 28.dp)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            BasicTextField(
                value = value,
                onValueChange = { next ->
                    val old = value.text
                    val new = next.text
                    var same = 0
                    while (same < old.length && same < new.length && old[same] == new[same]) same++
                    repeat(old.length - same) { hub.key(RemoteKey.BACKSPACE) }
                    if (new.length > same) hub.text(new.substring(same))
                    value = next
                },
                singleLine = true,
                textStyle = TextStyle(color = G_LIGHT, fontSize = 26.sp, textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { hub.key(RemoteKey.ENTER) }),
                cursorBrush = SolidColor(G_LIGHT),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.Center) {
                        if (value.text.isEmpty()) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Start typing", color = G_LIGHT, fontSize = 30.sp)
                                Spacer(Modifier.height(10.dp))
                                Text("What you type will display\non your TV", color = G_LIGHT, fontSize = 18.sp, textAlign = TextAlign.Center)
                            }
                        }
                        inner()
                    }
                },
            )
        }
    }
}

/**
 * Touchpad: swipe for the arrow keys (one key per finger-length step, so long swipes repeat),
 * tap to click where the arrow points (or OK when the pointer is off). The dot follows the finger.
 */
@Composable
private fun TouchPad(hub: MagicHub, pointer: AirPointer, pointerOn: Boolean, buzz: () -> Unit) {
    var dot by remember { mutableStateOf<Offset?>(null) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(36.dp))
            .background(G_PAD)
            .pointerInput(pointerOn) {
                detectTapGestures(
                    onPress = {
                        pointer.touching = true
                        tryAwaitRelease()
                        pointer.touching = false
                    },
                    onTap = {
                        buzz()
                        if (pointerOn) hub.click() else hub.key(RemoteKey.OK)
                    },
                )
            }
            .pointerInput(Unit) {
                var accX = 0f
                var accY = 0f
                val step = 70.dp.toPx()
                detectDragGestures(
                    onDragStart = { start ->
                        pointer.touching = true
                        accX = 0f
                        accY = 0f
                        dot = start
                    },
                    onDragEnd = { pointer.touching = false; dot = null },
                    onDragCancel = { pointer.touching = false; dot = null },
                ) { change, drag ->
                    change.consume()
                    dot = change.position
                    accX += drag.x
                    accY += drag.y
                    // Whichever direction is clearly bigger wins; the other is forgotten.
                    if (kotlin.math.abs(accX) > kotlin.math.abs(accY)) {
                        accY = 0f
                        while (accX >= step) { hub.key(RemoteKey.RIGHT); buzz(); accX -= step }
                        while (accX <= -step) { hub.key(RemoteKey.LEFT); buzz(); accX += step }
                    } else {
                        accX = 0f
                        while (accY >= step) { hub.key(RemoteKey.DOWN); buzz(); accY -= step }
                        while (accY <= -step) { hub.key(RemoteKey.UP); buzz(); accY += step }
                    }
                }
            },
    ) {
        val d = dot
        val density = LocalDensity.current
        if (d != null) {
            with(density) {
                Box(
                    Modifier
                        .offset((d.x).toDp() - 28.dp, (d.y).toDp() - 28.dp)
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(G_OK),
                )
            }
        } else {
            Box(Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(G_OK))
        }
        Text(
            if (pointerOn) "Swipe for arrows · tap to click\nPoint the phone at the TV to move the arrow" else "Swipe for arrows · tap for OK",
            color = G_DIM,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
        )
    }
}

/** D-pad: a big ring with four arrow zones and OK in the middle. */
@Composable
private fun DPad(hub: MagicHub, buzz: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val ring = minOf(maxWidth, maxHeight)
        Box(
            modifier = Modifier
                .size(ring)
                .clip(CircleShape)
                .background(G_PAD)
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        val c = size.width / 2f
                        val dx = pos.x - c
                        val dy = pos.y - c
                        val r = kotlin.math.sqrt(dx * dx + dy * dy)
                        buzz()
                        when {
                            r < c * 0.42f -> hub.key(RemoteKey.OK)
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) -> hub.key(if (dx > 0) RemoteKey.RIGHT else RemoteKey.LEFT)
                            else -> hub.key(if (dy > 0) RemoteKey.DOWN else RemoteKey.UP)
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(ring * 0.44f).clip(CircleShape).background(G_OK))
            val arrow = ring * 0.11f
            Box(Modifier.align(Alignment.TopCenter).padding(top = ring * 0.12f)) { GlyphIcon(Glyph.CHEVRON, G_DIM, arrow, 0f) }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = ring * 0.12f)) { GlyphIcon(Glyph.CHEVRON, G_DIM, arrow, 180f) }
            Box(Modifier.align(Alignment.CenterStart).padding(start = ring * 0.12f)) { GlyphIcon(Glyph.CHEVRON, G_DIM, arrow, -90f) }
            Box(Modifier.align(Alignment.CenterEnd).padding(end = ring * 0.12f)) { GlyphIcon(Glyph.CHEVRON, G_DIM, arrow, 90f) }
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
