# CouchBox

Phone-controlled games for Android TV. Phones are the controllers (tilt, buttons,
later a camera); the TV runs the games. Everything talks over home Wi-Fi.

| Folder | What it is |
|---|---|
| `android/core/` | Plain Kotlin shared by both apps: protocol, tilt math, the TV-side game server. Unit-tested on the JVM. |
| `android/phone/` | Phone app, Kotlin + Jetpack Compose |
| `android/tv/` | TV app, Kotlin, draws with Android Canvas (no game engine, runs on any Android TV) |
| `protocol/PROTOCOL.md` | Byte layouts both apps follow |
| `tools/fake_phone.py` | Pretends to be a phone; CI uses it to test the TV server |
| `.github/workflows/build-android.yml` | Tests the core, builds both APKs, runs the fake-phone test |

The first TV app used Godot 4; it closed on launch on a Hisense A4G, so the TV app is now
native Kotlin. The Godot version is in the git history.

## Milestones

1. **Pipe works** (done): the phone sends its tilt 60 times a second and the TV moves a dot; ping 13-14 ms at home.
2. **Marble Maze** (current): tilt the phone to roll a marble from Start to the green goal on a wooden board.
   Five levels (`android/core/.../maze/Levels.kt`), holes send you back to Start, best time per level is saved on the TV.
   Walls thud on the TV and buzz the phone. **A** after a level for the next one,
   **Back** on the TV remote for the home screen. **Pause** and **Recenter** work mid-level.

3. **Gubbare** (for little ones): balloons float up a sunny sky; each phone flies a bird, touching a balloon pops it,
   and any tap on the phone pops the nearest one. No timer, no way to lose, "Shabash!" every 10 balloons.
   While it runs the phone shows one giant balloon button (sideways), with Home in the corner.

4. **Magic Remote**: the phone becomes an LG Magic Remote style air mouse + remote for the whole TV, not just
   CouchBox. Point the phone's top edge at the TV and move it; tap the pad to click, swipe to scroll; Back, Home,
   arrows, OK, volume, play/pause. Two ways to reach the TV, picked automatically:
   - **Wi-Fi (first choice)**: switch on "Wi-Fi remote" once in the CouchBox TV app (it opens the TV's
     Accessibility settings; pick "CouchBox Wi-Fi remote"). After that it works on every screen, even with
     the CouchBox app closed. Uses the TV's room code.
   - **Bluetooth (fallback)**: the phone acts as a Bluetooth mouse/keyboard. Android TV hides phones in its own
     Add accessory list, so pair from the phone's Bluetooth settings while the TV is on Settings > Remotes &
     Accessories > Add accessory, then tap the TV in Magic Remote. Some TVs (and some phones) block this.

5. **The other games** (Ludo, Carrom, Nagar Seth, Teen Patti, Chess...) come from [Neon Arcade](https://github.com/Rajiv1417/Neon-Arcade)'s
   pages in CouchBox mode (`PartyActivity.kt` on the TV, `PartyPad.kt` on the phone, both WebViews on
   `https://rajiv1417.github.io/Neon-Arcade/?cb=1`). The TV makes a room and sends its code to connected phones in STATE, so
   they join by themselves; guests without the app scan the QR. Both devices need internet.

Both apps show the same games in the same order (`core/.../Games.kt`). Open one with the TV remote's arrows and OK, or by tapping
it on a connected phone (LAUNCH packet). **Back** or **Home** returns to the home screen.
While **Magic Remote** is open the phone joins the TV's games in the background, so opening a game on the TV turns the remote
into that game's controller. The remote's arrow and D-pad work on CouchBox's own screens without the CouchBox keyboard.
Pictures, logo and heading font are shared from `android/art`. `Screenshots of the home screens` in Actions draws the screens
without a device (runs on `design/**` branches or by hand).

**Milestone 2 passes when** two family members finish level 1 without help, Recenter works mid-level,
and the TV holds a steady 60 fps (shown in the debug line).

## Updates

Every push to `main` that passes CI publishes a GitHub Release named `build-<number>` with
`couchbox-phone.apk` and `couchbox-tv.apk`. Both apps check it on start and every 30 minutes, and either can be asked to check right away:

- **Phone:** a yellow card with an **Update** button appears on the home screen.
- **TV:** the first button under the games says **Update check**, or **Update karo** in yellow when a build is ready
  (the remote's focus jumps to it).

The first time, Android asks you to allow CouchBox to install apps; switch it on and come back.
The download goes to the app's cache and is deleted once installed, so nothing piles up.
The 10 newest releases are kept.

## Get the APKs by hand

Open the repo's **Releases** page and download `couchbox-phone.apk` and `couchbox-tv.apk`
from the newest build (or the artifacts of the latest **Build Android apps** run under **Actions**).

## Install

**First time only:** uninstall any older CouchBox app from the TV and the phone. Builds are now
signed with one fixed key, so from here on each new APK installs over the old one.

**Phone:** open `couchbox-phone.apk`; allow installing from this source when asked.

**TV**, any one of these:

- **USB pen drive:** copy `couchbox-tv.apk` to the drive, plug it into the TV, and open it with a file manager app on the TV (for example File Commander or X-plore from the Play Store). Allow installing unknown apps for that file manager when asked.
- **Send Files to TV:** install that app on both phone and TV, send the APK from the phone, then open it on the TV.
- **ADB over Wi-Fi** (from a laptop): turn on Developer options on the TV, enable USB debugging, then `adb connect <TV-IP>` and `adb install -r couchbox-tv.apk`.

## Test

1. Open **CouchBox** on the TV. It shows a 4-digit room code (it stays the same every time) and the TV address.
2. Open **CouchBox** on the phone. It looks for the TV by itself and fills in the address; type the room code once and tap **Connect**. Next time both are remembered.
3. Hold the phone in landscape like a steering wheel and press **Recenter**.
4. Tilt: right edge down moves the dot right, top edge away moves it up. The small faint dot is the raw tilt; the big dot is smoothed.
5. **A** pulses your dot and buzzes the phone. The debug panel is off by default; BTN_B in a REMOTE packet toggles it (`tools/fake_phone.py`), the phone app has no button for it. **Pause** freezes your dot. Hitting a screen edge buzzes the phone.

If the TV app ever crashes, the next time it opens it shows the error in a red box. Send a photo of it.

### Report back

- Ping median and last, from the debug panel (and the phone's top bar)
- Dropped and Late counts after about 10 minutes
- Does the big dot feel instant? Do all four tilt directions go the right way?
- Did CouchBox appear on the TV home screen?

## Build notes

- Gradle 8.11.1, AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01. Phone min SDK 26, TV min SDK 23.
- Both apps are debug-signed with `android/debug.keystore` (a throwaway key, fine for home use).
- `gradle :core:test` runs the unit tests; `gradle :core:headlessTv --args=4242` runs the TV server without a screen.
