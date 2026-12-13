# CouchBox

Phone-controlled games for Android TV. Phones are the controllers (tilt, buttons,
later a camera); the TV runs the games. Everything talks over home Wi-Fi.

| Folder | What it is |
|---|---|
| `tv-game/` | TV app, Godot 4.6 (GDScript) |
| `phone-app/` | Phone app, Kotlin + Jetpack Compose |
| `protocol/PROTOCOL.md` | Byte layouts both apps follow |
| `.github/workflows/` | Builds both APKs on every push |

## Current milestone: 1, "Pipe works"

The phone sends its tilt to the TV 60 times a second, and the TV moves a dot.
A debug panel on the TV shows ping, packets per second, dropped packets and tilt.

**Passes when** median ping is under 20 ms on home Wi-Fi and nothing stutters over 10 minutes.

## Get the APKs

1. On GitHub, open **Actions**, then the latest green run of **Build TV app** and of **Build phone app**.
2. Under **Artifacts**, download `couchbox-tv-debug` and `couchbox-phone-debug`. Each is a zip with one APK inside.

## Install

**Phone:** unzip and open `app-debug.apk`; allow installing from this source when asked.

**TV**, any one of these:

- **USB pen drive:** copy `couchbox-tv-debug.apk` to the drive, plug it into the TV, and open it with a file manager app on the TV (for example File Commander or X-plore from the Play Store). Allow installing unknown apps for that file manager when asked.
- **Send Files to TV:** install that app on both phone and TV, send the APK from the phone, then open it on the TV.
- **ADB over Wi-Fi** (from a laptop): turn on Developer options on the TV (Settings > System > About > tap *Android TV OS build* 7 times), enable USB debugging / wireless debugging, then `adb connect <TV-IP>` and `adb install -r couchbox-tv-debug.apk`.

## Test

1. Open **CouchBox** on the TV. It shows a 4-digit room code and the TV address. If it is not on the home screen, open it from Settings > Apps.
2. Open **CouchBox** on the phone, tap **Find TV**, pick the TV (or type the TV address), type the room code, tap **Connect**.
3. Hold the phone in landscape like a steering wheel and press **Recenter**.
4. Tilt: right edge down moves the dot right, top edge away moves it up. The small faint dot is the raw tilt; the big dot is smoothed.
5. **A** pulses your dot and buzzes the phone. **B** hides or shows the debug panel. **Pause** freezes your dot. Hitting a screen edge buzzes the phone.

### Report back

- Ping median and last, from the debug panel (and the phone's top bar)
- Dropped and Late counts after about 10 minutes
- Does the big dot feel instant? Do all four tilt directions go the right way?
- TV model, and whether the app showed up on the TV home screen

## Build notes

- TV: Godot 4.6.3, GL Compatibility renderer, exported without Gradle. The export preset is `tv-game/export_presets.cfg` ("Android TV"), with the Android TV launcher entry turned on.
- Phone: AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01, min SDK 26.
- Both builds are debug-signed, which is fine for home use.
