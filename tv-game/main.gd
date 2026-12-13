extends Node2D
## CouchBox TV app, milestone 1: phones join over UDP and move a dot by tilting.
## Byte layouts are in protocol/PROTOCOL.md.

const Player = preload("res://player.gd")

const PORT := 47800
const PROTO := 1

const T_HELLO := 0x01
const T_WELCOME := 0x02
const T_DISCOVER := 0x03
const T_DISCOVER_REPLY := 0x04
const T_REJECT := 0x05
const T_REMOTE := 0x10
const T_HAPTIC := 0x30
const T_PING := 0x40
const T_PONG := 0x41

const BTN_A := 1
const BTN_B := 2
const BTN_RECENTER := 4
const BTN_PAUSE := 8

const MAX_PLAYERS := 4
const FREEZE_MS := 250
const TIMEOUT_MS := 3000
const MAX_TILT_DEG := 30.0
const DEAD_ZONE_DEG := 3.0

const COLORS := [Color("#ff5a5f"), Color("#3fa7ff"), Color("#ffd23f"), Color("#3fd17a")]
const BG := Color("#14161c")
const INK := Color("#e8eaf0")
const QUIET := Color("#8a90a0")
const ACCENT := Color("#ffd23f")

var udp := PacketPeerUDP.new()
var bind_error := OK
var room_code := 0
var tv_name := "CouchBox TV"
var local_ip := "unknown"
var players := {}   # "ip:port" -> Player
var seq := 0
var show_debug := true
var second_timer := 0.0
var font: Font


func _ready() -> void:
	RenderingServer.set_default_clear_color(BG)
	font = ThemeDB.fallback_font
	randomize()
	room_code = randi_range(1000, 9999)
	var fixed_code := OS.get_environment("COUCHBOX_ROOM_CODE")
	if fixed_code.is_valid_int():
		room_code = fixed_code.to_int()   # used by the CI smoke test
	local_ip = _find_local_ip()
	bind_error = udp.bind(PORT, "*")
	print("CouchBox TV ready: port %d, room code %d, bind %s" % [PORT, room_code, error_string(bind_error)])


func _find_local_ip() -> String:
	var fallback := ""
	for addr in IP.get_local_addresses():
		if addr.find(":") != -1:
			continue
		if addr.begins_with("127.") or addr.begins_with("169.254."):
			continue
		if addr.begins_with("192.168.") or addr.begins_with("10."):
			return addr
		if fallback == "":
			fallback = addr
	return fallback if fallback != "" else "unknown"


func _process(delta: float) -> void:
	_poll_network()
	var now := Time.get_ticks_msec()

	var gone: Array = []
	for key in players:
		if now - players[key].last_rx_ms > TIMEOUT_MS:
			gone.append(key)
	for key in gone:
		players.erase(key)

	second_timer += delta
	if second_timer >= 1.0:
		second_timer -= 1.0
		for key in players:
			var p = players[key]
			p.pps = p.pkt_window
			p.pkt_window = 0
			_send_ping(p)
			if OS.has_environment("COUCHBOX_ROOM_CODE"):   # CI smoke test only
				print("PLAYER %d roll=%.1f pitch=%.1f pps=%d" % [p.slot + 1,
					_dead_zone(p.roll - p.neutral_roll, DEAD_ZONE_DEG),
					_dead_zone(wrapf(p.pitch - p.neutral_pitch, -180.0, 180.0), DEAD_ZONE_DEG), p.pps])

	var vs := get_viewport_rect().size
	for key in players:
		_update_player(players[key], delta, vs, now)
	queue_redraw()


# ---------------------------------------------------------------- network in

func _poll_network() -> void:
	while udp.get_available_packet_count() > 0:
		var pkt: PackedByteArray = udp.get_packet()
		var ip := udp.get_packet_ip()
		var port := udp.get_packet_port()
		if pkt.size() < 8 or pkt.decode_u8(0) != PROTO:
			continue
		var mtype := pkt.decode_u8(1)
		var pseq := pkt.decode_u32(4)
		var key := "%s:%d" % [ip, port]

		if mtype == T_DISCOVER:
			_send_discover_reply(ip, port)
			continue
		if mtype == T_HELLO:
			_handle_hello(pkt, ip, port, key)
			continue
		if not players.has(key):
			continue

		var p = players[key]
		var newest := _track_seq(p, pseq)
		p.last_rx_ms = Time.get_ticks_msec()
		p.pkt_window += 1
		if mtype == T_REMOTE:
			if newest:
				_handle_remote(p, pkt)
		elif mtype == T_PING:
			_send_pong(p, pkt)
		elif mtype == T_PONG:
			_handle_pong(p, pkt)


func _track_seq(p, pseq: int) -> bool:
	if p.last_seq < 0:
		p.last_seq = pseq
		return true
	if pseq > p.last_seq:
		if pseq > p.last_seq + 1:
			p.dropped += pseq - p.last_seq - 1
		p.last_seq = pseq
		return true
	p.late += 1
	return false


func _read_name(pkt: PackedByteArray, start: int, length: int) -> String:
	var b := pkt.slice(start, start + length)
	var end := b.find(0)
	if end >= 0:
		b = b.slice(0, end)
	return b.get_string_from_utf8().strip_edges()


func _handle_hello(pkt: PackedByteArray, ip: String, port: int, key: String) -> void:
	if pkt.size() < 29:
		return
	var code := pkt.decode_u32(8)
	if code != room_code:
		_send_reject(ip, port, 1)
		return
	var p
	if players.has(key):
		p = players[key]
	else:
		var slot := _free_slot()
		if slot < 0:
			_send_reject(ip, port, 2)
			return
		p = Player.new()
		p.key = key
		p.ip = ip
		p.port = port
		p.slot = slot
		players[key] = p
	var pname := _read_name(pkt, 12, 16)
	p.display_name = pname if pname != "" else "Phone %d" % (p.slot + 1)
	p.last_rx_ms = Time.get_ticks_msec()
	_send_welcome(p)


func _free_slot() -> int:
	var used := {}
	for key in players:
		used[players[key].slot] = true
	for s in MAX_PLAYERS:
		if not used.has(s):
			return s
	return -1


func _handle_remote(p, pkt: PackedByteArray) -> void:
	if pkt.size() < 56:
		return
	var q := Quaternion(pkt.decode_float(8), pkt.decode_float(12), pkt.decode_float(16), pkt.decode_float(20))
	if q.length_squared() < 0.5:
		return
	p.quat = q.normalized()
	p.gyro = Vector3(pkt.decode_float(24), pkt.decode_float(28), pkt.decode_float(32))
	var btn := pkt.decode_u32(36)
	var pressed: int = btn & ~int(p.buttons)
	p.buttons = btn
	p.got_remote = true
	_compute_angles(p)

	if p.needs_calibration or (pressed & BTN_RECENTER) != 0:
		_calibrate(p)
	if (pressed & BTN_A) != 0:
		p.pulse = 1.0
		_send_haptic(p, 25, 160)
	if (pressed & BTN_B) != 0:
		show_debug = not show_debug
	if (pressed & BTN_PAUSE) != 0:
		p.paused = not p.paused


func _handle_pong(p, pkt: PackedByteArray) -> void:
	if pkt.size() < 12:
		return
	var sent := pkt.decode_u32(8)
	var rtt := (Time.get_ticks_msec() & 0xFFFFFFFF) - sent
	if rtt >= 0 and rtt < 5000:
		p.rtts.append(rtt)
		if p.rtts.size() > 10:
			p.rtts.pop_front()


# ---------------------------------------------------------------- tilt

func _compute_angles(p) -> void:
	# Gravity in the phone's screen frame (x right, y up, z out of the screen).
	var g: Vector3 = p.quat.inverse() * Vector3(0, 0, -1)
	p.roll = rad_to_deg(asin(clampf(g.x, -1.0, 1.0)))
	p.pitch = rad_to_deg(atan2(g.z, -g.y))


func _calibrate(p) -> void:
	p.neutral_roll = p.roll
	p.neutral_pitch = p.pitch
	p.needs_calibration = false
	p.filt_roll.reset()
	p.filt_pitch.reset()


func _dead_zone(v: float, dz: float) -> float:
	if absf(v) <= dz:
		return 0.0
	return signf(v) * (absf(v) - dz)


func _update_player(p, delta: float, vs: Vector2, _now: int) -> void:
	p.pulse = maxf(0.0, p.pulse - delta * 3.0)
	if not p.got_remote or p.paused:
		return
	var rel_roll := _dead_zone(p.roll - p.neutral_roll, DEAD_ZONE_DEG)
	var rel_pitch := _dead_zone(wrapf(p.pitch - p.neutral_pitch, -180.0, 180.0), DEAD_ZONE_DEG)
	var center := vs * 0.5
	var half := vs * 0.5 - Vector2(60, 60)

	var rx := clampf(rel_roll / MAX_TILT_DEG, -1.0, 1.0)
	var ry := clampf(rel_pitch / MAX_TILT_DEG, -1.0, 1.0)
	p.raw_pos = center + Vector2(rx * half.x, ry * half.y)

	var sr: float = p.filt_roll.filter(rel_roll, delta)
	var sp: float = p.filt_pitch.filter(rel_pitch, delta)
	var nx := clampf(sr / MAX_TILT_DEG, -1.0, 1.0)
	var ny := clampf(sp / MAX_TILT_DEG, -1.0, 1.0)
	p.pos = center + Vector2(nx * half.x, ny * half.y)

	var edge := absf(nx) >= 1.0 or absf(ny) >= 1.0
	if edge and not p.at_edge:
		_send_haptic(p, 40, 200)
	p.at_edge = edge


# ---------------------------------------------------------------- network out

func _packet(mtype: int, slot: int, size: int) -> PackedByteArray:
	var b := PackedByteArray()
	b.resize(size)
	b.fill(0)
	b.encode_u8(0, PROTO)
	b.encode_u8(1, mtype)
	b.encode_u8(2, slot)
	b.encode_u8(3, 0)
	seq += 1
	b.encode_u32(4, seq)
	return b


func _send(b: PackedByteArray, ip: String, port: int) -> void:
	udp.set_dest_address(ip, port)
	udp.put_packet(b)


func _send_discover_reply(ip: String, port: int) -> void:
	var b := _packet(T_DISCOVER_REPLY, 0, 24)
	var nb := tv_name.to_utf8_buffer()
	for i in mini(nb.size(), 16):
		b.encode_u8(8 + i, nb[i])
	_send(b, ip, port)


func _send_welcome(p) -> void:
	var b := _packet(T_WELCOME, p.slot, 10)
	b.encode_u8(8, p.slot)
	b.encode_u8(9, p.slot)
	_send(b, p.ip, p.port)


func _send_reject(ip: String, port: int, reason: int) -> void:
	var b := _packet(T_REJECT, 0, 9)
	b.encode_u8(8, reason)
	_send(b, ip, port)


func _send_ping(p) -> void:
	var b := _packet(T_PING, p.slot, 12)
	b.encode_u32(8, Time.get_ticks_msec() & 0xFFFFFFFF)
	_send(b, p.ip, p.port)


func _send_pong(p, ping: PackedByteArray) -> void:
	if ping.size() < 12:
		return
	var b := _packet(T_PONG, p.slot, 12)
	b.encode_u32(8, ping.decode_u32(8))
	_send(b, p.ip, p.port)


func _send_haptic(p, duration_ms: int, strength: int) -> void:
	var b := _packet(T_HAPTIC, p.slot, 11)
	b.encode_u16(8, duration_ms)
	b.encode_u8(10, strength)
	_send(b, p.ip, p.port)


# ---------------------------------------------------------------- drawing

func _text(s: String, at: Vector2, size: int, col: Color) -> void:
	draw_string(font, at, s, HORIZONTAL_ALIGNMENT_LEFT, -1, size, col)


func _sorted_players() -> Array:
	var list := players.values()
	list.sort_custom(func(a, b): return a.slot < b.slot)
	return list


func _median(a: Array[int]) -> int:
	if a.is_empty():
		return -1
	var s := a.duplicate()
	s.sort()
	return s[s.size() / 2]


func _draw() -> void:
	var vs := get_viewport_rect().size
	var now := Time.get_ticks_msec()
	var c := vs * 0.5

	# Crosshair through the middle: where a calibrated, level phone puts its dot.
	draw_line(Vector2(c.x, 40), Vector2(c.x, vs.y - 40), Color(1, 1, 1, 0.06), 2.0)
	draw_line(Vector2(40, c.y), Vector2(vs.x - 40, c.y), Color(1, 1, 1, 0.06), 2.0)

	# Join info, top left.
	_text("CouchBox", Vector2(60, 90), 56, INK)
	if bind_error != OK:
		_text("Could not open UDP port %d (error %d). Restart the app." % [PORT, bind_error], Vector2(60, 150), 28, COLORS[0])
	else:
		_text("Room code", Vector2(60, 150), 26, QUIET)
		_text(str(room_code), Vector2(60, 215), 64, ACCENT)
		_text("TV address  %s" % local_ip, Vector2(60, 260), 28, INK)
		if players.is_empty():
			_text("On the phone: open CouchBox, tap Find TV, type the room code.", Vector2(60, 305), 26, QUIET)

	# Dots.
	for p in _sorted_players():
		if not p.got_remote:
			continue
		var col: Color = COLORS[p.slot]
		if now - p.last_rx_ms > FREEZE_MS:
			col = Color(0.45, 0.45, 0.5)
		if show_debug:
			draw_circle(p.raw_pos, 10.0, Color(col, 0.35))
		draw_circle(p.pos, 34.0 + 16.0 * p.pulse, col)
		_text(str(p.slot + 1), p.pos + Vector2(-10, 12), 34, BG)
		if p.paused:
			_text("PAUSED", p.pos + Vector2(-46, -48), 24, col)

	_draw_player_list(vs)
	if show_debug:
		_draw_debug(vs, now)


func _draw_player_list(vs: Vector2) -> void:
	var x := vs.x - 520
	var y := 90.0
	_text("Players %d/%d" % [players.size(), MAX_PLAYERS], Vector2(x, y), 28, INK)
	for p in _sorted_players():
		y += 46.0
		draw_circle(Vector2(x + 14, y - 9), 12.0, COLORS[p.slot])
		var ping := _median(p.rtts)
		var ping_txt := ("%d ms" % ping) if ping >= 0 else "..."
		_text("%s   %s" % [p.display_name, ping_txt], Vector2(x + 40, y), 26, INK)


func _draw_debug(vs: Vector2, now: int) -> void:
	var list := _sorted_players()
	var row_h := 34.0
	var top := vs.y - 60.0 - row_h * (list.size() + 1)
	draw_rect(Rect2(40, top - 46, 1500, row_h * (list.size() + 1) + 70), Color(0, 0, 0, 0.55))
	_text("DEBUG  ·  B on any phone hides this  ·  %d fps  ·  small faint dot = raw tilt, big dot = smoothed" % int(Engine.get_frames_per_second()), Vector2(60, top - 12), 22, QUIET)

	var cols := [60, 110, 400, 620, 760, 900, 1010, 1130, 1250, 1400]
	var heads := ["P", "Name", "Ping med / last", "Pkts/s", "Dropped", "Late", "Roll", "Pitch", "Gyro", "Age"]
	var y := top + row_h - 8
	for i in heads.size():
		_text(heads[i], Vector2(cols[i], y), 22, QUIET)

	for p in list:
		y += row_h
		var last: int = p.rtts.back() if not p.rtts.is_empty() else -1
		var med := _median(p.rtts)
		var rel_roll: float = p.roll - p.neutral_roll
		var rel_pitch: float = wrapf(p.pitch - p.neutral_pitch, -180.0, 180.0)
		var vals := [
			str(p.slot + 1),
			p.display_name.left(18),
			"%s / %s ms" % [str(med) if med >= 0 else "-", str(last) if last >= 0 else "-"],
			str(p.pps),
			str(p.dropped),
			str(p.late),
			"%+.1f°" % rel_roll,
			"%+.1f°" % rel_pitch,
			"%.2f" % p.gyro.length(),
			"%d ms" % (now - p.last_rx_ms),
		]
		for i in vals.size():
			_text(vals[i], Vector2(cols[i], y), 24, COLORS[p.slot] if i == 0 else INK)
