extends RefCounted
## State the TV keeps for one connected phone.

const OneEuro = preload("res://one_euro.gd")

var key := ""            # "ip:port"
var ip := ""
var port := 0
var slot := 0
var display_name := ""

# Link health
var last_seq := -1
var last_rx_ms := 0
var pkt_window := 0      # packets received in the current second
var pps := 0             # packets per second, last full second
var dropped := 0         # gaps in seq
var late := 0            # packets older than the newest seen
var rtts: Array[int] = []

# Latest input
var got_remote := false
var quat := Quaternion.IDENTITY
var gyro := Vector3.ZERO
var buttons := 0

# Tilt, in degrees
var roll := 0.0
var pitch := 0.0
var neutral_roll := 0.0
var neutral_pitch := 0.0
var needs_calibration := true
var filt_roll = OneEuro.new()
var filt_pitch = OneEuro.new()

# Drawing
var raw_pos := Vector2.ZERO
var pos := Vector2.ZERO
var at_edge := false
var pulse := 0.0
var paused := false
