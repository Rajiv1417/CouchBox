#!/usr/bin/env python3
"""Pretend to be a phone and check that the TV app answers correctly.

Used by CI against a headless TV app on localhost. Exits non-zero on failure.
Byte layouts: protocol/PROTOCOL.md.
"""
import math
import socket
import struct
import sys
import time

HOST = sys.argv[1] if len(sys.argv) > 1 else "127.0.0.1"
CODE = int(sys.argv[2]) if len(sys.argv) > 2 else 4242
PORT = 47800

HELLO, WELCOME, DISCOVER, DISCOVER_REPLY, REJECT = 0x01, 0x02, 0x03, 0x04, 0x05
REMOTE, HAPTIC, STATE, PING, PONG = 0x10, 0x30, 0x31, 0x40, 0x41

sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
sock.settimeout(0.2)
seq = 0
failures = []


def packet(mtype, slot, payload=b""):
    global seq
    seq += 1
    return struct.pack("<BBBBI", 1, mtype, slot, 0, seq) + payload


def send(data):
    sock.sendto(data, (HOST, PORT))


def wait_for(mtype, timeout=2.0, resend=None):
    """Wait for a packet of mtype; optionally resend something every 250 ms meanwhile."""
    end = time.time() + timeout
    last = 0.0
    while time.time() < end:
        if resend is not None and time.time() - last > 0.25:
            send(resend())
            last = time.time()
        try:
            data, _ = sock.recvfrom(2048)
        except socket.timeout:
            continue
        if len(data) >= 8 and data[0] == 1 and data[1] == mtype:
            return data
    return None


def check(name, ok, detail=""):
    print(("PASS " if ok else "FAIL ") + name + (f" ({detail})" if detail else ""))
    if not ok:
        failures.append(name)


def hello(code):
    name = b"CI fake phone".ljust(16, b"\0")
    return packet(HELLO, 0, struct.pack("<I", code) + name + bytes([0]))


def remote(q, buttons=0):
    payload = struct.pack("<4f3fI4f", q[0], q[1], q[2], q[3], 0.0, 0.0, 0.0, buttons, 0, 0, 0, 0)
    return packet(REMOTE, 0, payload)


# Wait for the TV app to come up.
reply = None
for _ in range(40):
    reply = wait_for(DISCOVER_REPLY, timeout=0.5, resend=lambda: packet(DISCOVER, 0))
    if reply:
        break
check("DISCOVER gets DISCOVER_REPLY", reply is not None and len(reply) == 24)
if reply is None:
    sys.exit(1)
print("  TV name:", reply[8:24].split(b"\0")[0].decode())

r = wait_for(REJECT, resend=lambda: hello(CODE + 1))
check("wrong room code gets REJECT 1", r is not None and len(r) == 9 and r[8] == 1)

w = wait_for(WELCOME, resend=lambda: hello(CODE))
check("right room code gets WELCOME", w is not None and len(w) == 10, f"slot {w[8] if w else '-'}")

# Phone held upright in landscape: screen frame x right, y up, z towards the user.
# World z is up, so the screen's y axis points at world z: rotate +90 deg about x.
upright = (math.sin(math.pi / 4), 0.0, 0.0, math.cos(math.pi / 4))
for _ in range(30):
    send(remote(upright))
    time.sleep(1 / 60)

# Tilt right edge down by 20 degrees (rotate about the screen z axis), then press A.
tilt = math.radians(-20)
qz = (0.0, 0.0, math.sin(tilt / 2), math.cos(tilt / 2))


def qmul(a, b):
    ax, ay, az, aw = a
    bx, by, bz, bw = b
    return (aw * bx + ax * bw + ay * bz - az * by,
            aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw,
            aw * bw - ax * bx - ay * by - az * bz)


tilted = qmul(upright, qz)
for _ in range(30):
    send(remote(tilted))
    time.sleep(1 / 60)

h = wait_for(HAPTIC, timeout=1.0, resend=lambda: remote(tilted, buttons=1))
check("pressing A gets HAPTIC", h is not None and len(h) == 11)

p = wait_for(PONG, timeout=2.0, resend=lambda: packet(PING, 0, struct.pack("<I", 123456)))
check("PING gets PONG with the same time", p is not None and struct.unpack("<I", p[8:12])[0] == 123456)

tv_ping = wait_for(PING, timeout=2.5, resend=lambda: remote(tilted))
check("TV sends PING every second", tv_ping is not None and len(tv_ping) == 12)

state = wait_for(STATE, timeout=2.5, resend=lambda: remote(tilted))
check("TV sends STATE (lobby)", state is not None and len(state) == 13 and state[8] == 0)

# ---- Wi-Fi Magic Remote, UDP 47801 ----
AIR_PORT = 47801
A_DISCOVER, A_HERE, A_HELLO, A_STATUS, A_MOVE, A_SCROLL, A_KEY = range(0x50, 0x57)
air = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
air.settimeout(0.2)


def air_send(data):
    air.sendto(data, (HOST, AIR_PORT))


def air_wait(mtype, resend, timeout=2.0):
    end = time.time() + timeout
    while time.time() < end:
        air_send(resend())
        try:
            data, _ = air.recvfrom(1500)
        except socket.timeout:
            continue
        if len(data) >= 8 and data[1] == mtype:
            return data
    return None


here = air_wait(A_HERE, lambda: packet(A_DISCOVER, 0))
check("Wi-Fi remote: DISCOVER gets HERE", here is not None and len(here) == 24)
st = air_wait(A_STATUS, lambda: packet(A_HELLO, 0, struct.pack("<II", CODE + 1, 77)))
check("Wi-Fi remote: wrong code gets STATUS 1", st is not None and len(st) == 29 and st[8] == 1)
st = air_wait(A_STATUS, lambda: packet(A_HELLO, 0, struct.pack("<II", CODE, 555)))
check("Wi-Fi remote: right code gets STATUS 0 with the time echoed",
      st is not None and st[8] == 0 and struct.unpack("<I", st[9:13])[0] == 555)
air_send(packet(A_MOVE, 0, struct.pack("<hh", 7, -7)))
for _ in range(3):  # a key goes out 3 times with one event id; the TV acts once
    air_send(packet(A_KEY, 0, struct.pack("<BH", 2, 99)))
air_send(packet(A_SCROLL, 0, struct.pack("<b", -2)))
print("  sent: move 7 -7, Back key x3 (one event), scroll -2")

if failures:
    print(f"{len(failures)} check(s) failed")
    sys.exit(1)
print("All checks passed")
