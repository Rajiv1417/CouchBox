package app.couchbox.phone.magic

import app.couchbox.core.Air

/** Buttons on the Magic Remote screen, whichever way (Wi-Fi or Bluetooth) they reach the TV. */
enum class RemoteKey(val air: Int) {
    BACK(Air.KEY_BACK),
    HOME(Air.KEY_HOME),
    UP(Air.KEY_UP),
    DOWN(Air.KEY_DOWN),
    LEFT(Air.KEY_LEFT),
    RIGHT(Air.KEY_RIGHT),
    OK(Air.KEY_OK),
    VOL_UP(Air.KEY_VOL_UP),
    VOL_DOWN(Air.KEY_VOL_DOWN),
    MUTE(Air.KEY_MUTE),
    PLAY_PAUSE(Air.KEY_PLAY_PAUSE),
    BACKSPACE(Air.KEY_BACKSPACE),
    ENTER(Air.KEY_ENTER),
    POWER(Air.KEY_POWER),
}

/** One way of steering the TV: the Wi-Fi link to the CouchBox cursor service, or Bluetooth HID. */
interface RemoteLink {
    /** Pointer movement in counts (about one pixel each on a 1920-wide screen). */
    fun move(dx: Int, dy: Int)

    /** Wheel steps; positive scrolls up. */
    fun wheel(steps: Int)

    fun click()

    fun key(k: RemoteKey)

    /** Types into the TV's focused text box (Wi-Fi only; Bluetooth ignores it). */
    fun text(s: String) {}

    /** Spoken words: typed into the TV's text box, or used to search there (Wi-Fi only). */
    fun voice(s: String) {}

    /** Full PlayStation / PSP gamepad state snapshot (buttons bitmask, hat -1..7, sticks -127..127). */
    fun pad(buttons: Int, hat: Int, lx: Int, ly: Int, rx: Int = 0, ry: Int = 0) {}
}
