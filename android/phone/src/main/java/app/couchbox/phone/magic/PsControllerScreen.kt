package app.couchbox.phone.magic

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.couchbox.core.Air
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val PS_BG_TOP = Color(0xFF1A1D2B)
private val PS_BG_BOT = Color(0xFF0C0E16)
private val PS_WELL = Color(0xFF0B0D14)
private val PS_BTN = Color(0xFF232738)
private val PS_BTN_HI = Color(0xFF333952)
private val PS_RIM = Color(0xFF3A405C)
private val PS_TEXT = Color(0xFFE6ECFF)
private val PS_MUT = Color(0xFF8C96BA)

private val C_TRI = Color(0xFF2EE69A)   // PlayStation Triangle — green
private val C_CIR = Color(0xFFFF5A6E)   // PlayStation Circle — coral red
private val C_CRO = Color(0xFF4DA6FF)   // PlayStation Cross — electric blue
private val C_SQU = Color(0xFFF062C8)   // PlayStation Square — pink
private val C_OK = Color(0xFF2EE69A)

/**
 * Full-screen landscape PlayStation / PSP wireless controller. Sends native HID Gamepad reports
 * over Bluetooth (best for PPSSPP analog + zero setup) or Air.PAD UDP snapshots over Wi-Fi
 * (via CouchBox keyboard on the TV).
 */
@Composable
fun PsControllerScreen(hub: MagicHub, onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val prefs = remember { context.getSharedPreferences("couchbox", Context.MODE_PRIVATE) }
    var psDualMode by remember { mutableStateOf(prefs.getBoolean("pad_dual_ps", false)) }
    var hapticsOn by remember { mutableStateOf(prefs.getBoolean("pad_haptics", true)) }
    var btHidMode by remember {
        mutableStateOf(prefs.getBoolean("pad_bt_hid", false)).also {
            hub.bluetooth.gamepadHidMode = it.value
        }
    }

    BackHandler(onBack = onClose)

    // Hide system bars & extend into camera cutout while open (MainActivity owns orientation).
    DisposableEffect(Unit) {
        val activity = context as? Activity
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setImmersive(activity, true)
        onDispose {
            hub.pad(0, -1, 0, 0, 0, 0)
            setImmersive(activity, false)
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Multi-touch controller state separated per zone so simultaneous inputs never collide.
    var shoulderMask by remember { mutableIntStateOf(0) }
    var centerMask by remember { mutableIntStateOf(0) }
    var faceMask by remember { mutableIntStateOf(0) }
    var dpadHat by remember { mutableIntStateOf(-1) }
    var leftStick by remember { mutableStateOf(Offset.Zero) }
    var rightStick by remember { mutableStateOf(Offset.Zero) }

    val buttons = shoulderMask or centerMask or faceMask
    val lx = (leftStick.x * 127f).roundToInt().coerceIn(-127, 127)
    val ly = (leftStick.y * 127f).roundToInt().coerceIn(-127, 127)
    val rx = (rightStick.x * 127f).roundToInt().coerceIn(-127, 127)
    val ry = (rightStick.y * 127f).roundToInt().coerceIn(-127, 127)

    val buzz: () -> Unit = {
        if (hapticsOn) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    fun push() = hub.pad(buttons, dpadHat, lx, ly, rx, ry)

    // Push immediately whenever any control changes.
    LaunchedEffect(buttons, dpadHat, lx, ly, rx, ry) {
        push()
    }

    // Lightweight keep-alive while controller is open (prevents Wi-Fi timeout & heals any lost UDP packet).
    val curBtns by rememberUpdatedState(buttons)
    val curHat by rememberUpdatedState(dpadHat)
    val curLx by rememberUpdatedState(lx)
    val curLy by rememberUpdatedState(ly)
    val curRx by rememberUpdatedState(rx)
    val curRy by rememberUpdatedState(ry)
    LaunchedEffect(Unit) {
        while (true) {
            delay(120)
            hub.pad(curBtns, curHat, curLx, curLy, curRx, curRy)
        }
    }

    val via = when (hub.mode) {
        MagicHub.Mode.BLUETOOTH -> "BT Gamepad"
        MagicHub.Mode.WIFI -> "Wi-Fi" + if (hub.wifi.pingMs >= 0) " · ${hub.wifi.pingMs} ms" else ""
        MagicHub.Mode.NONE -> "Disconnected"
    }
    val viaColor = if (hub.mode == MagicHub.Mode.NONE) C_CIR else C_OK

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(PS_BG_TOP, PS_BG_BOT)))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        ev.changes.forEach { if (!it.isConsumed) it.consume() }
                    }
                }
            }
            .padding(horizontal = 24.dp, vertical = 10.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            // ---------- TOP SHOULDER TRIGGERS + STATUS STRIP ----------
            Row(
                Modifier.fillMaxWidth().height(54.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (psDualMode) {
                    ShoulderButton(
                        label = "L2",
                        pressed = (shoulderMask and Air.BTN_L2) != 0,
                        modifier = Modifier.width(68.dp).fillMaxHeight(),
                        onChange = { down ->
                            if (down) buzz()
                            shoulderMask = if (down) shoulderMask or Air.BTN_L2 else shoulderMask and Air.BTN_L2.inv()
                        },
                    )
                }
                ShoulderButton(
                    label = if (psDualMode) "L1" else "L",
                    pressed = (shoulderMask and Air.BTN_L1) != 0,
                    accent = C_CRO,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onChange = { down ->
                        if (down) buzz()
                        shoulderMask = if (down) shoulderMask or Air.BTN_L1 else shoulderMask and Air.BTN_L1.inv()
                    },
                )

                // Center mini toolbar
                Row(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(PS_WELL)
                        .border(1.dp, PS_RIM.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(viaColor))
                        Spacer(Modifier.width(5.dp))
                        Text(via, color = viaColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    MiniPill(
                        label = if (psDualMode) "PS" else "PSP",
                        active = psDualMode,
                        onClick = {
                            buzz()
                            psDualMode = !psDualMode
                            if (!psDualMode) {
                                shoulderMask = shoulderMask and (Air.BTN_L2 or Air.BTN_R2).inv()
                                rightStick = Offset.Zero
                            }
                            prefs.edit().putBoolean("pad_dual_ps", psDualMode).apply()
                        },
                    )
                    if (hub.mode == MagicHub.Mode.BLUETOOTH) {
                        MiniPill(
                            label = if (btHidMode) "HID" else "KB",
                            active = btHidMode,
                            onClick = {
                                buzz()
                                hub.pad(0, -1, 0, 0, 0, 0)
                                btHidMode = !btHidMode
                                hub.bluetooth.gamepadHidMode = btHidMode
                                prefs.edit().putBoolean("pad_bt_hid", btHidMode).apply()
                            },
                        )
                    }
                    MiniPill(
                        label = if (hapticsOn) "VIB" else "OFF",
                        active = hapticsOn,
                        onClick = {
                            hapticsOn = !hapticsOn
                            prefs.edit().putBoolean("pad_haptics", hapticsOn).apply()
                        },
                    )
                    MiniPill(label = "✕", active = false, onClick = onClose)
                }

                ShoulderButton(
                    label = if (psDualMode) "R1" else "R",
                    pressed = (shoulderMask and Air.BTN_R1) != 0,
                    accent = C_CIR,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onChange = { down ->
                        if (down) buzz()
                        shoulderMask = if (down) shoulderMask or Air.BTN_R1 else shoulderMask and Air.BTN_R1.inv()
                    },
                )
                if (psDualMode) {
                    ShoulderButton(
                        label = "R2",
                        pressed = (shoulderMask and Air.BTN_R2) != 0,
                        modifier = Modifier.width(68.dp).fillMaxHeight(),
                        onChange = { down ->
                            if (down) buzz()
                            shoulderMask = if (down) shoulderMask or Air.BTN_R2 else shoulderMask and Air.BTN_R2.inv()
                        },
                    )
                }
            }

            // ---------- MAIN CONTROLLER BODY ----------
            Row(
                Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // LEFT SIDE: 8-way D-pad + Left Analog Nub
                Column(
                    Modifier.weight(1f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    DPad8Way(
                        hat = dpadHat,
                        size = if (psDualMode) 142.dp else 156.dp,
                        onHat = { h ->
                            if (h != dpadHat && h != -1) buzz()
                            dpadHat = h
                        },
                    )
                    AnalogStick(
                        label = "L",
                        size = if (psDualMode) 104.dp else 112.dp,
                        pos = leftStick,
                        accent = C_CRO,
                        onMove = { leftStick = it },
                    )
                }

                // CENTER: SELECT, PS/HOME, START
                Column(
                    Modifier.width(150.dp).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 18.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PillHoldButton(
                            label = "SELECT",
                            pressed = (centerMask and Air.BTN_SELECT) != 0,
                            onChange = { down ->
                                if (down) buzz()
                                centerMask = if (down) centerMask or Air.BTN_SELECT else centerMask and Air.BTN_SELECT.inv()
                            },
                        )
                        PillHoldButton(
                            label = "START",
                            pressed = (centerMask and Air.BTN_START) != 0,
                            onChange = { down ->
                                if (down) buzz()
                                centerMask = if (down) centerMask or Air.BTN_START else centerMask and Air.BTN_START.inv()
                            },
                        )
                    }
                    // Iconic round PS / Home button
                    Box(
                        Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(if ((centerMask and Air.BTN_HOME) != 0) PS_BTN_HI else PS_WELL)
                            .border(2.dp, if ((centerMask and Air.BTN_HOME) != 0) C_CRO else PS_RIM, CircleShape)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val any = ev.changes.any { it.pressed }
                                        val was = (centerMask and Air.BTN_HOME) != 0
                                        if (any != was) {
                                            if (any) buzz()
                                            centerMask = if (any) centerMask or Air.BTN_HOME else centerMask and Air.BTN_HOME.inv()
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("PS", color = if ((centerMask and Air.BTN_HOME) != 0) Color.White else PS_MUT, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        when {
                            hub.mode == MagicHub.Mode.BLUETOOTH && btHidMode -> "HID Gamepad (re-pair once)"
                            else -> "Arrows/IJKL · Z X A S · Q W"
                        },
                        color = PS_MUT.copy(alpha = 0.78f),
                        fontSize = 9.5.sp,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(12.dp))
                }

                // RIGHT SIDE: PlayStation Face Diamond (+ optional Right Analog in PS mode)
                Column(
                    Modifier.weight(1f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = if (psDualMode) Arrangement.SpaceEvenly else Arrangement.Center,
                ) {
                    PlayStationDiamond(
                        mask = faceMask,
                        size = if (psDualMode) 154.dp else 184.dp,
                        onMask = { m ->
                            if ((m and faceMask.inv()) != 0) buzz()
                            faceMask = m
                        },
                    )
                    if (psDualMode) {
                        AnalogStick(
                            label = "R",
                            size = 104.dp,
                            pos = rightStick,
                            accent = C_CIR,
                            onMove = { rightStick = it },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniPill(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) C_CRO.copy(alpha = 0.28f) else PS_BTN)
            .border(1.dp, if (active) C_CRO else PS_RIM.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(label, color = if (active) Color.White else PS_TEXT, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ShoulderButton(
    label: String,
    pressed: Boolean,
    modifier: Modifier = Modifier,
    accent: Color = PS_RIM,
    onChange: (Boolean) -> Unit,
) {
    val cb by rememberUpdatedState(onChange)
    Box(
        modifier
            .clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp, topStart = 8.dp, topEnd = 8.dp))
            .background(if (pressed) accent.copy(alpha = 0.42f) else PS_BTN)
            .border(
                width = if (pressed) 2.dp else 1.dp,
                color = if (pressed) accent else PS_RIM,
                shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp, topStart = 8.dp, topEnd = 8.dp),
            )
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var last = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val any = ev.changes.any { it.pressed }
                        if (any != last) {
                            last = any
                            cb(any)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (pressed) Color.White else PS_TEXT, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
    }
}

@Composable
private fun PillHoldButton(label: String, pressed: Boolean, onChange: (Boolean) -> Unit) {
    val cb by rememberUpdatedState(onChange)
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (pressed) PS_BTN_HI else PS_WELL)
            .border(1.5.dp, if (pressed) C_CRO else PS_RIM, RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var last = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val any = ev.changes.any { it.pressed }
                        if (any != last) {
                            last = any
                            cb(any)
                        }
                    }
                }
            }
            .padding(horizontal = 11.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (pressed) Color.White else PS_MUT, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp)
    }
}

/** 8-way slideable PlayStation D-pad supporting diagonals and multi-touch. */
@Composable
private fun DPad8Way(hat: Int, size: Dp, onHat: (Int) -> Unit) {
    val cb by rememberUpdatedState(onHat)
    val up = hat == 0 || hat == 1 || hat == 7
    val right = hat == 1 || hat == 2 || hat == 3
    val down = hat == 3 || hat == 4 || hat == 5
    val left = hat == 5 || hat == 6 || hat == 7

    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(PS_WELL.copy(alpha = 0.7f))
            .border(1.5.dp, PS_RIM.copy(alpha = 0.55f), CircleShape)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var last = -1
                    while (true) {
                        val ev = awaitPointerEvent()
                        val active = ev.changes.firstOrNull { it.pressed }
                        val next = if (active == null) {
                            -1
                        } else {
                            val cx = this.size.width / 2f
                            val cy = this.size.height / 2f
                            val dx = active.position.x - cx
                            val dy = active.position.y - cy
                            val dead = this.size.width * 0.13f
                            if (hypot(dx, dy) < dead) {
                                -1
                            } else {
                                val u = dy < -dead * 0.65f
                                val d = dy > dead * 0.65f
                                val l = dx < -dead * 0.65f
                                val r = dx > dead * 0.65f
                                Air.hatFromDpad(u, r, d, l)
                            }
                        }
                        if (next != last) {
                            last = next
                            cb(next)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val w = this.size.width
            val h = this.size.height
            val arm = w * 0.34f
            val half = arm / 2f
            val cx = w / 2f
            val cy = h / 2f
            val r = CornerRadius(10f, 10f)

            // Draw recessed cross arms
            drawRoundRect(if (up) PS_BTN_HI else PS_BTN, Offset(cx - half, 0f), Size(arm, cy - half * 0.2f), r)
            drawRoundRect(if (down) PS_BTN_HI else PS_BTN, Offset(cx - half, cy + half * 0.2f), Size(arm, cy - half * 0.2f), r)
            drawRoundRect(if (left) PS_BTN_HI else PS_BTN, Offset(0f, cy - half), Size(cx - half * 0.2f, arm), r)
            drawRoundRect(if (right) PS_BTN_HI else PS_BTN, Offset(cx + half * 0.2f, cy - half), Size(cx - half * 0.2f, arm), r)
            drawCircle(PS_WELL, arm * 0.28f, Offset(cx, cy))

            // Directional chevron pips
            fun tri(p1: Offset, p2: Offset, p3: Offset, on: Boolean) {
                val p = Path().apply { moveTo(p1.x, p1.y); lineTo(p2.x, p2.y); lineTo(p3.x, p3.y); close() }
                drawPath(p, if (on) C_CRO else PS_MUT)
            }
            val a = w * 0.08f
            val o = w * 0.14f
            tri(Offset(cx, o - a * 0.5f), Offset(cx - a, o + a * 0.7f), Offset(cx + a, o + a * 0.7f), up)
            tri(Offset(cx, h - o + a * 0.5f), Offset(cx - a, h - o - a * 0.7f), Offset(cx + a, h - o - a * 0.7f), down)
            tri(Offset(o - a * 0.5f, cy), Offset(o + a * 0.7f, cy - a), Offset(o + a * 0.7f, cy + a), left)
            tri(Offset(w - o + a * 0.5f, cy), Offset(w - o - a * 0.7f, cy - a), Offset(w - o - a * 0.7f, cy + a), right)
        }
    }
}

/** PlayStation diamond (Triangle, Circle, Cross, Square) with multi-touch & thumb-slide combos. */
@Composable
private fun PlayStationDiamond(mask: Int, size: Dp, onMask: (Int) -> Unit) {
    val cb by rememberUpdatedState(onMask)
    Box(
        Modifier
            .size(size)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var last = 0
                    while (true) {
                        val ev = awaitPointerEvent()
                        val w = this.size.width.toFloat()
                        val h = this.size.height.toFloat()
                        val centres = listOf(
                            Air.BTN_TRIANGLE to Offset(w * 0.50f, h * 0.19f),
                            Air.BTN_CIRCLE to Offset(w * 0.81f, h * 0.50f),
                            Air.BTN_CROSS to Offset(w * 0.50f, h * 0.81f),
                            Air.BTN_SQUARE to Offset(w * 0.19f, h * 0.50f),
                        )
                        val hitR = w * 0.24f
                        var next = 0
                        for (c in ev.changes) {
                            if (!c.pressed) continue
                            for ((bit, pos) in centres) {
                                if (hypot(c.position.x - pos.x, c.position.y - pos.y) <= hitR) {
                                    next = next or bit
                                }
                            }
                        }
                        if (next != last) {
                            last = next
                            cb(next)
                        }
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val br = w * 0.175f
            val stroke = Stroke(width = br * 0.17f, cap = StrokeCap.Round, join = StrokeJoin.Round)

            fun button(bit: Int, cx: Float, cy: Float, color: Color, glyph: () -> Unit) {
                val on = (mask and bit) != 0
                drawCircle(if (on) color.copy(alpha = 0.28f) else PS_BTN, br, Offset(cx, cy))
                drawCircle(if (on) color else PS_RIM, br, Offset(cx, cy), style = Stroke(if (on) 5f else 2.5f))
                glyph()
            }

            val s = br * 0.45f
            // △ Triangle
            button(Air.BTN_TRIANGLE, w * 0.50f, h * 0.19f, C_TRI) {
                val p = Path().apply {
                    moveTo(w * 0.50f, h * 0.19f - s)
                    lineTo(w * 0.50f - s * 1.08f, h * 0.19f + s * 0.82f)
                    lineTo(w * 0.50f + s * 1.08f, h * 0.19f + s * 0.82f)
                    close()
                }
                drawPath(p, C_TRI, style = stroke)
            }
            // ○ Circle
            button(Air.BTN_CIRCLE, w * 0.81f, h * 0.50f, C_CIR) {
                drawCircle(C_CIR, s * 0.94f, Offset(w * 0.81f, h * 0.50f), style = stroke)
            }
            // ✕ Cross
            button(Air.BTN_CROSS, w * 0.50f, h * 0.81f, C_CRO) {
                val cx = w * 0.50f
                val cy = h * 0.81f
                drawLine(C_CRO, Offset(cx - s * 0.82f, cy - s * 0.82f), Offset(cx + s * 0.82f, cy + s * 0.82f), stroke.width, StrokeCap.Round)
                drawLine(C_CRO, Offset(cx + s * 0.82f, cy - s * 0.82f), Offset(cx - s * 0.82f, cy + s * 0.82f), stroke.width, StrokeCap.Round)
            }
            // □ Square
            button(Air.BTN_SQUARE, w * 0.19f, h * 0.50f, C_SQU) {
                val cx = w * 0.19f
                val cy = h * 0.50f
                drawRect(C_SQU, Offset(cx - s * 0.82f, cy - s * 0.82f), Size(s * 1.64f, s * 1.64f), style = stroke)
            }
        }
    }
}

/** Smooth PSP/DualShock analog thumbstick with radial clamp, deadzone, and spring-back. */
@Composable
private fun AnalogStick(label: String, size: Dp, pos: Offset, accent: Color, onMove: (Offset) -> Unit) {
    val cb by rememberUpdatedState(onMove)
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(PS_WELL)
            .border(1.5.dp, if (hypot(pos.x, pos.y) > 0.1f) accent else PS_RIM, CircleShape)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var activeId: Long? = null
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id.value == activeId } ?: ev.changes.firstOrNull { it.pressed }
                        if (ch == null || !ch.pressed) {
                            activeId = null
                            cb(Offset.Zero)
                        } else {
                            activeId = ch.id.value
                            val cx = this.size.width / 2f
                            val cy = this.size.height / 2f
                            val maxR = this.size.width * 0.34f
                            var dx = ch.position.x - cx
                            var dy = ch.position.y - cy
                            val d = hypot(dx, dy)
                            if (d > maxR) {
                                dx = dx / d * maxR
                                dy = dy / d * maxR
                            }
                            val nx = dx / maxR
                            val ny = dy / maxR
                            val out = if (abs(nx) < 0.08f && abs(ny) < 0.08f) Offset.Zero else Offset(nx, ny)
                            cb(out)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val maxR = this.size.width * 0.31f
            val px = cx + pos.x * maxR
            val py = cy + pos.y * maxR
            drawCircle(PS_RIM.copy(alpha = 0.28f), maxR * 1.1f, Offset(cx, cy), style = Stroke(2f))
            drawCircle(PS_BTN_HI, this.size.width * 0.24f, Offset(px, py))
            drawCircle(if (hypot(pos.x, pos.y) > 0.1f) accent else PS_RIM, this.size.width * 0.24f, Offset(px, py), style = Stroke(3f))
            drawCircle(PS_WELL.copy(alpha = 0.6f), this.size.width * 0.11f, Offset(px, py))
        }
        Text(
            label,
            color = PS_MUT.copy(alpha = 0.4f),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
        )
    }
}

private fun setImmersive(activity: Activity?, hide: Boolean) {
    val window = activity?.window ?: return
    if (Build.VERSION.SDK_INT >= 30) {
        val c = window.insetsController ?: return
        if (hide) {
            c.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            c.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
        }
    } else {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (hide) {
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        } else {
            View.SYSTEM_UI_FLAG_VISIBLE
        }
    }
}
