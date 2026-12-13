# CouchBox protocol

Phones and the TV talk over plain UDP on the home Wi-Fi. This file is the
source of truth for the byte layouts; both apps follow it. The Kotlin
implementation lives in `android/core` (`Proto.kt`, `TvServer.kt`, `Tilt.kt`).

- TV listens on **UDP port 47800**.
- All numbers are **little-endian**. Floats are IEEE 754 32-bit.
- Every packet starts with the 8-byte header below.
- A lost input packet is never resent; the next one replaces it.

## Header (8 bytes)

| Offset | Field   | Type | Meaning                                         |
|-------:|---------|------|-------------------------------------------------|
| 0      | version | u8   | Protocol version, currently `1`                 |
| 1      | type    | u8   | Message type (table below)                      |
| 2      | player  | u8   | Player slot 0-3 (from WELCOME), 0 before joining |
| 3      | flags   | u8   | Reserved, send 0                                 |
| 4      | seq     | u32  | Counts up on every packet from that sender      |

The receiver keeps the newest `seq` per sender. A REMOTE packet older than the
newest one is ignored. Gaps in `seq` are counted as dropped packets.

## Messages in milestone 1

| Type           | Code | Direction        | When                          | Payload after header                                            | Size |
|----------------|------|------------------|-------------------------------|-----------------------------------------------------------------|------|
| HELLO          | 0x01 | phone -> TV      | Join; resent every 250 ms until answered | room code u32, device name 16 B UTF-8 (zero padded), mode u8 | 29 B |
| WELCOME        | 0x02 | TV -> phone      | Reply to a valid HELLO        | player slot u8, colour index u8                                 | 10 B |
| DISCOVER       | 0x03 | phone -> broadcast | "Find TV" button            | none                                                            | 8 B  |
| DISCOVER_REPLY | 0x04 | TV -> phone      | Reply to DISCOVER             | TV name 16 B UTF-8 (zero padded)                                | 24 B |
| REJECT         | 0x05 | TV -> phone      | Reply to a bad HELLO          | reason u8: 1 = wrong room code, 2 = TV full                     | 9 B  |
| REMOTE         | 0x10 | phone -> TV      | ~60 per second                | quaternion x,y,z,w 4 x f32; gyro rate x,y,z 3 x f32 (rad/s); buttons u32; 4 axes x f32 | 56 B |
| HAPTIC         | 0x30 | TV -> phone      | Game event                    | duration u16 (ms), strength u8 (1-255)                          | 11 B |
| STATE          | 0x31 | TV -> phone      | On join, on change, every second | screen id u8 (0 lobby, 1 Marble Maze, 2 Gubbare), score u32 | 13 B |
| PING           | 0x40 | both ways        | Once a second                 | sender time u32 (ms)                                            | 12 B |
| PONG           | 0x41 | both ways        | Reply to PING                 | the PING's time u32, echoed                                     | 12 B |

DISCOVER, DISCOVER_REPLY and REJECT are additions to the design doc's table,
needed until QR pairing exists.

The phone sends DISCOVER twice over: as a broadcast, and as an ordinary packet to every
address in its own /24 (for example 192.168.1.1 to .254). Many home routers drop
broadcasts between Wi-Fi devices; the address sweep still reaches the TV.

HELLO `mode`: 0 = Gyro Remote, 1 = Camera, 2 = TV Remote, 3 = Game Pad.

Colour index: 0 = red, 1 = blue, 2 = yellow, 3 = green.

### REMOTE details

- **Quaternion**: the phone's orientation from `TYPE_GAME_ROTATION_VECTOR`,
  remapped to the *screen* frame for the current display rotation: x points to
  the right edge of the screen, y to the top edge, z out of the screen. The
  quaternion rotates screen-frame vectors into the world frame (z = up).
- **Gyro rate**: `TYPE_GYROSCOPE` in rad/s, remapped to the same screen frame.
- **Buttons** (Gyro Remote layout): bit 0 = A, bit 1 = B, bit 2 = Recenter,
  bit 3 = Pause. In Game Pad mode the current LAYOUT assigns bits and axes.
- **Axes**: unused in milestone 1, sent as 0.

### How the TV turns REMOTE into tilt

```
g      = inverse(q) * (0, 0, -1)        # gravity in screen frame
roll   = asin(g.x)                      # right edge down = positive
pitch  = atan2(g.z, -g.y)               # top edge away from you = negative
```

Both angles are taken relative to the neutral pose stored at join and on every
Recenter press, then pass a 3-degree dead zone and a one-euro filter.

## Timing rules

- No packet from a player for 250 ms: the TV freezes that player's input.
- No packet for 3 s: the TV drops the player; the phone shows "Lost the TV".
- The phone gives up on HELLO after 5 s without WELCOME or REJECT.

## Coming in later milestones

KEY 0x12, TEXT 0x13, POSE 0x20, LAYOUT 0x32, LAYOUT_ACK 0x33, as described in
the design doc. Until LAYOUT exists, the phone picks its screen from STATE: on
screen 2 (Gubbare) it shows one giant button that sends A.
