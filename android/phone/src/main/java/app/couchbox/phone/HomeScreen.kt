package app.couchbox.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.couchbox.core.Game
import app.couchbox.core.Proto
import kotlinx.coroutines.launch

/** Colours shared by the phone's screens; the same family as the TV home screen. */
object Look {
    val top = Color(0xFFF4F3FF)
    val bottom = Color(0xFFDCD9F8)
    val navy = Color(0xFF1B1F63)
    val mute = Color(0xFF5B5F8A)
    val gold = Color(0xFFFFC62E)
    val soft = Color(0xFFECEBFA)
    val onNavy = Color(0xFFC9CBF7)
    val warn = Color(0xFFB3261E)
    val card = Brush.linearGradient(listOf(Color(0xFF4A52D6), Color(0xFF22277F)))
    val page = Brush.verticalGradient(listOf(top, bottom))
    val players = listOf(Color(0xFFFF5A5F), Color(0xFF3FA7FF), Color(0xFFFFC62E), Color(0xFF2FC46F))

    /** Text that stays readable on a player's colour (yellow needs dark text). */
    fun on(player: Color): Color = if (player == players[2]) navy else Color.White
}

@Composable
fun rememberHeading(): FontFamily {
    val assets = LocalContext.current.assets
    return remember { FontFamily(Font("baloo.ttf", assets, FontWeight.Bold)) }
}

@Composable
internal fun Heading(text: String, size: TextUnit, color: Color = Look.navy, modifier: Modifier = Modifier, align: TextAlign? = null, lines: Int = 1) {
    Text(
        text, modifier = modifier, color = color, fontSize = size, lineHeight = size * 1.15f, fontFamily = rememberHeading(),
        fontWeight = FontWeight.Bold, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis,
    )
}

/** The rows at the top or bottom about app updates. */
class UpdateLine(val text: String, val action: String?, val urgent: Boolean, val onAction: () -> Unit)

/** The TV this phone is connected to. */
class LinkedTv(val name: String, val slot: Int, val pingMs: Int)

/** Everything the home screen needs, without the network behind it. */
class HomeUi(
    val linked: LinkedTv?,
    val opening: Game?,
    val tvs: List<FoundTv>,
    val searching: Boolean,
    val connecting: Boolean,
    val message: String,
    val ip: String,
    val code: String,
    val hasMotion: Boolean,
    val update: UpdateLine,
)

/** The one home screen: connected or not, the same games in the same order as on the TV. */
@Composable
fun HomeScreen(
    ui: HomeUi,
    onIp: (String) -> Unit,
    onCode: (String) -> Unit,
    onSearch: () -> Unit,
    onConnect: () -> Unit,
    onLeave: () -> Unit,
    onGame: (Game) -> Unit,
    onMagicRemote: () -> Unit,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var askToConnect by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.logo), contentDescription = null, modifier = Modifier.size(54.dp))
                Spacer(Modifier.width(10.dp))
                Heading("CouchBox", 32.sp)
            }
            if (ui.update.urgent) UpdateCard(ui.update)
            if (ui.linked != null) {
                LinkedCard(ui.linked, onLeave)
            } else {
                ConnectCard(ui, askToConnect && ui.message.isEmpty(), onIp, onCode, onSearch, onConnect)
            }
            RemoteCard(onMagicRemote)
            Games(
                linked = ui.linked != null,
                opening = ui.opening,
                onGame = { g ->
                    if (ui.linked != null) {
                        onGame(g)
                    } else {
                        askToConnect = true
                        scope.launch { scroll.animateScrollTo(0) }
                    }
                },
            )
            if (!ui.hasMotion) {
                Text("Is phone mein tilt sensor nahi hai, isliye Marble Maze aur Gubbare nahi chalenge.", color = Look.warn, fontSize = 14.sp)
            }
            if (!ui.update.urgent) UpdateFooter(ui.update)
        }
    }
}

@Composable
private fun LinkedCard(tv: LinkedTv, onLeave: () -> Unit) {
    val color = Look.players[tv.slot.coerceIn(0, 3)]
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(8.dp, RoundedCornerShape(26.dp), ambientColor = Look.navy, spotColor = Look.navy)
            .clip(RoundedCornerShape(26.dp))
            .background(Look.card)
            .padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Heading("${tv.slot + 1}", 27.sp, Look.on(color))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Heading(tv.name, 22.sp, Color.White)
            Text("Jude ho  ·  Player ${tv.slot + 1}" + if (tv.pingMs >= 0) "  ·  ${tv.pingMs} ms" else "", color = Look.onNavy, fontSize = 14.sp)
        }
        CardLink("Alag karo", enabled = true, onClick = onLeave)
    }
}

// -------------------------------------------------------------------- connect

@Composable
private fun ConnectCard(ui: HomeUi, nudge: Boolean, onIp: (String) -> Unit, onCode: (String) -> Unit, onSearch: () -> Unit, onConnect: () -> Unit) {
    var typeAddress by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val chosen = ui.tvs.firstOrNull { it.address == ui.ip }
    val ready = !ui.connecting && ui.ip.isNotBlank() && ui.code.length == 4
    val connect = {
        focus.clearFocus()
        onConnect()
    }
    Panel(Look.card) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvGlyph(on = chosen != null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Heading(
                    when {
                        chosen != null -> chosen.name
                        ui.searching -> "TV dhoondh rahe hain"
                        ui.tvs.isNotEmpty() -> "Apna TV chuno"
                        ui.ip.isNotBlank() -> "TV ${ui.ip}"
                        else -> "TV nahi mila"
                    },
                    23.sp, Color.White,
                )
                Text(
                    when {
                        chosen != null -> "Mil gaya, bas code daalo"
                        else -> "TV par CouchBox kholo, dono same Wi-Fi par"
                    },
                    color = Look.onNavy, fontSize = 14.sp,
                )
            }
        }
        if (ui.tvs.size > 1) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (tv in ui.tvs) {
                    val on = tv.address == ui.ip
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = if (on) 0.26f else 0.1f))
                            .border(2.dp, if (on) Look.gold else Color.Transparent, RoundedCornerShape(14.dp))
                            .clickable { onIp(tv.address) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(tv.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text(tv.address, color = Look.onNavy, fontSize = 14.sp)
                    }
                }
            }
        }
        Column {
            Text("TV par dikh raha code", color = Look.onNavy, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            CodeBoxes(ui.code, onCode, onDone = { if (ready) connect() })
        }
        if (typeAddress) {
            BasicTextField(
                value = ui.ip,
                onValueChange = { onIp(it.trim()) },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 17.sp),
                cursorBrush = SolidColor(Look.gold),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { field ->
                    Box(
                        Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 15.dp),
                    ) {
                        if (ui.ip.isEmpty()) Text("TV ka address, jaise 192.168.1.20", color = Look.onNavy, fontSize = 16.sp)
                        field()
                    }
                },
            )
        }
        BigButton(if (ui.connecting) "Jud rahe hain..." else "TV se jodo", enabled = ready, onClick = connect)
        val note = if (nudge) "Pehle TV se jodo, phir game khulega" else ui.message
        if (note.isNotEmpty()) Text(note, color = Look.gold, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            CardLink(if (ui.searching) "Dhoondh rahe hain" else "Dobara dhoondho", enabled = !ui.searching && !ui.connecting, onClick = onSearch)
            CardLink(if (typeAddress) "Address chhupao" else "Address khud daalo", enabled = !ui.connecting) { typeAddress = !typeAddress }
        }
    }
}

/** Four big digit boxes over one hidden text field. */
@Composable
private fun CodeBoxes(code: String, onCode: (String) -> Unit, onDone: () -> Unit) {
    val heading = rememberHeading()
    BasicTextField(
        value = code,
        onValueChange = { v -> onCode(v.filter { it.isDigit() }.take(4)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (i in 0 until 4) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(66.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                            .border(2.dp, if (i == code.length) Look.gold else Color.Transparent, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(code.getOrNull(i)?.toString() ?: "", color = Look.gold, fontSize = 36.sp, fontFamily = heading, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
    )
}

@Composable
private fun TvGlyph(on: Boolean) {
    Canvas(Modifier.size(width = 58.dp, height = 50.dp)) {
        val w = size.width
        val h = size.height
        drawRoundRect(Color.White, size = Size(w, h * 0.78f), cornerRadius = CornerRadius(w * 0.13f))
        drawRoundRect(
            if (on) Color(0xFF2FC46F) else Color(0xFF9FA4EE),
            topLeft = Offset(w * 0.08f, w * 0.08f),
            size = Size(w * 0.84f, h * 0.78f - w * 0.16f),
            cornerRadius = CornerRadius(w * 0.07f),
        )
        drawRoundRect(Color.White, topLeft = Offset(w * 0.26f, h * 0.88f), size = Size(w * 0.48f, h * 0.1f), cornerRadius = CornerRadius(h * 0.05f))
        val stroke = w * 0.075f
        if (on) {
            drawLine(Color.White, Offset(w * 0.36f, h * 0.4f), Offset(w * 0.46f, h * 0.52f), stroke, StrokeCap.Round)
            drawLine(Color.White, Offset(w * 0.46f, h * 0.52f), Offset(w * 0.66f, h * 0.27f), stroke, StrokeCap.Round)
        } else {
            for (i in 0..2) drawCircle(Color.White, w * 0.05f, Offset(w * (0.34f + i * 0.16f), h * 0.39f))
        }
    }
}

// -------------------------------------------------------------------- the other cards

@Composable
private fun RemoteCard(onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(5.dp, RoundedCornerShape(24.dp), ambientColor = Look.navy, spotColor = Look.navy)
            .clip(RoundedCornerShape(24.dp))
            .background(Color.White)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painterResource(R.drawable.cover_remote),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(width = 118.dp, height = 78.dp).clip(RoundedCornerShape(16.dp)),
        )
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Heading("Magic Remote", 21.sp)
            Text("Phone se TV chalao", color = Look.mute, fontSize = 14.sp)
        }
    }
}

/** Every game, in the TV's order. */
@Composable
private fun Games(linked: Boolean, opening: Game?, onGame: (Game) -> Unit) {
    Column {
        Heading("Kya khelein?", 24.sp)
        Text(if (linked) "Tap karo, TV par khul jayega" else "TV se jodo, phir yahin se game kholo", color = Look.mute, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))
        for (pair in Game.values().toList().chunked(2)) {
            Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (g in pair) GameTile(g, opening == g, Modifier.weight(1f)) { onGame(g) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GameTile(g: Game, opening: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .shadow(4.dp, shape, ambientColor = Look.navy, spotColor = Look.navy)
            .clip(shape)
            .background(if (opening) Look.gold else Color.White)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Image(painterResource(g.cover), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(1.65f))
        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Heading(if (opening) "Khul raha hai" else g.title, 16.sp, modifier = Modifier.weight(1f))
            if (!opening) Text(g.players, color = Look.mute, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

val Game.cover: Int
    get() = when (this) {
        Game.MAZE -> R.drawable.cover_maze
        Game.GUBBARE -> R.drawable.cover_gubbare
        Game.LUDO -> R.drawable.cover_ludo
        Game.CARROM -> R.drawable.cover_carrom
        Game.NAGAR_SETH -> R.drawable.cover_nagarseth
        Game.SNAKES -> R.drawable.cover_snakes
        Game.CHESS -> R.drawable.cover_chess
        Game.TEEN_PATTI -> R.drawable.cover_teenpatti
        Game.CALL_BREAK -> R.drawable.cover_callbreak
        Game.BINGO -> R.drawable.cover_bingo
        Game.WORD -> R.drawable.cover_word
        Game.TIC_TAC_TOE -> R.drawable.cover_ttt
        Game.DOTS -> R.drawable.cover_dots
        Game.BOWLING -> R.drawable.cover_bowling
        Game.CYBER_DRIFT -> R.drawable.cover_cyberdrift
    }

@Composable
private fun UpdateCard(u: UpdateLine) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Look.gold).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(u.text, color = Look.navy, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (u.action != null) {
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier.clip(CircleShape).background(Look.navy).clickable(role = Role.Button, onClick = u.onAction).padding(horizontal = 18.dp, vertical = 11.dp),
            ) { Heading(u.action, 16.sp, Color.White) }
        }
    }
}

@Composable
private fun UpdateFooter(u: UpdateLine) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(u.text, color = Look.mute, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (u.action != null) {
            Text(
                u.action, color = Look.navy, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = u.onAction).padding(horizontal = 12.dp, vertical = 14.dp),
            )
        }
    }
}

// -------------------------------------------------------------------- Marble Maze controller

/** Held sideways: A on one side, pause and level on the other. */
@Composable
fun MazePad(slot: Int, pingMs: Int, onPress: (Int) -> Unit, onRelease: (Int) -> Unit, onHome: () -> Unit) {
    val color = Look.players[slot.coerceIn(0, 3)]
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.clip(CircleShape).background(Color.White).clickable(role = Role.Button, onClick = onHome).padding(horizontal = 20.dp, vertical = 12.dp),
            ) { Heading("Home", 17.sp) }
            Spacer(Modifier.weight(1f))
            Heading("Marble Maze", 22.sp)
            Spacer(Modifier.weight(1f))
            Text("Player ${slot + 1}" + if (pingMs >= 0) "  ·  $pingMs ms" else "", color = Look.mute, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(0.5f))
            HoldButton(Proto.BTN_A, onPress, onRelease, Modifier.size(176.dp), CircleShape, color) { Heading("A", 74.sp, Look.on(color)) }
            Column(Modifier.weight(1.6f), horizontalAlignment = Alignment.CenterHorizontally) {
                Heading("Phone jhukao", 23.sp)
                Text("A: agla level", color = Look.mute, fontSize = 15.sp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                HoldButton(Proto.BTN_PAUSE, onPress, onRelease, Modifier.size(width = 190.dp, height = 76.dp), RoundedCornerShape(24.dp), Look.navy) { Heading("Pause", 24.sp, Color.White) }
                HoldButton(Proto.BTN_RECENTER, onPress, onRelease, Modifier.size(width = 190.dp, height = 76.dp), RoundedCornerShape(24.dp), Color.White) { Heading("Seedha karo", 22.sp) }
            }
            Spacer(Modifier.weight(0.5f))
        }
    }
}

/** A game button: reports press and release, and sinks a little while held. */
@Composable
private fun HoldButton(
    bit: Int,
    onPress: (Int) -> Unit,
    onRelease: (Int) -> Unit,
    modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape,
    color: Color,
    content: @Composable () -> Unit,
) {
    var down by remember { mutableStateOf(false) }
    val lift: Dp = if (down) 1.dp else 8.dp
    Box(
        modifier
            .padding(if (down) 4.dp else 0.dp)
            .shadow(lift, shape, ambientColor = Look.navy, spotColor = Look.navy)
            .clip(shape)
            .background(color)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.32f), Color.Transparent, Color.Black.copy(alpha = 0.10f))))
            .pointerInput(bit) {
                detectTapGestures(
                    onPress = {
                        down = true
                        onPress(bit)
                        try {
                            awaitRelease()
                        } finally {
                            down = false
                            onRelease(bit)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

// -------------------------------------------------------------------- building blocks

@Composable
private fun Panel(brush: Brush, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(8.dp, RoundedCornerShape(26.dp), ambientColor = Look.navy, spotColor = Look.navy)
            .clip(RoundedCornerShape(26.dp))
            .background(brush)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
private fun BigButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (enabled) Look.gold else Color.White.copy(alpha = 0.18f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Heading(text, 22.sp, if (enabled) Look.navy else Look.onNavy) }
}

@Composable
private fun CardLink(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = if (enabled) Color.White else Look.onNavy,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 6.dp, vertical = 12.dp),
    )
}
