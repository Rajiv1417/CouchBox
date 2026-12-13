extends RefCounted
## One-euro filter: steady when the input moves slowly, quick when it moves fast.
## https://gery.casiez.net/1euro/

var min_cutoff := 1.5   # Hz. Lower = smoother at rest.
var beta := 0.05        # Higher = less lag on fast moves.
var d_cutoff := 1.0     # Hz, for the speed estimate.

var _x_prev := 0.0
var _dx_prev := 0.0
var _has_prev := false


func _alpha(cutoff: float, dt: float) -> float:
	var tau := 1.0 / (TAU * cutoff)
	return 1.0 / (1.0 + tau / dt)


func filter(x: float, dt: float) -> float:
	if not _has_prev or dt <= 0.0:
		_has_prev = true
		_x_prev = x
		_dx_prev = 0.0
		return x
	var dx := (x - _x_prev) / dt
	var dx_hat := lerpf(_dx_prev, dx, _alpha(d_cutoff, dt))
	var cutoff := min_cutoff + beta * absf(dx_hat)
	var x_hat := lerpf(_x_prev, x, _alpha(cutoff, dt))
	_x_prev = x_hat
	_dx_prev = dx_hat
	return x_hat


func reset() -> void:
	_has_prev = false
