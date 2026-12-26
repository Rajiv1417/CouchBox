package app.couchbox.tv

import android.content.ComponentName
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager

/**
 * "CouchBox keyboard": a keyboard with no on-screen keys. Android lets a keyboard send real
 * button presses to whatever app is on screen, which the accessibility service can't do on
 * Android 11, so this is how the Wi-Fi remote's arrows, OK and scroll reach apps like YouTube
 * that ignore touch. Typing comes from the phone (TEXT messages).
 */
class KeyService : InputMethodService() {

    companion object {
        /** The running keyboard, when it is the TV's current keyboard. */
        @Volatile var instance: KeyService? = null
            private set

        /** True when CouchBox keyboard is the TV's current keyboard. */
        fun isCurrent(context: Context): Boolean {
            val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return false
            val c = ComponentName.unflattenFromString(id) ?: return false
            return c.packageName == context.packageName && c.className == KeyService::class.java.name
        }

        /** True when it is switched on in the keyboard list (it can then be picked). */
        fun isEnabled(context: Context): Boolean {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
            return imm.enabledInputMethodList.any { it.packageName == context.packageName }
        }

        private var cachedAt = 0L
        private var cached = 0   // 0 off, 1 enabled, 2 current

        /** For drawing code: asks the system at most every 2 seconds. */
        fun state(context: Context): Int {
            val now = SystemClock.elapsedRealtime()
            if (now - cachedAt > 2_000) {
                cached = when {
                    isCurrent(context) -> 2
                    isEnabled(context) -> 1
                    else -> 0
                }
                cachedAt = now
            }
            return cached
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    private val heldKeys = HashMap<Int, Long>()

    override fun onDestroy() {
        releaseAllGamepadKeys()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** True while a real text box (search etc.) on the TV has the keyboard. */
    @Volatile var editing = false
        private set

    override fun onStartInput(attribute: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        editing = attribute != null && attribute.inputType != android.text.InputType.TYPE_NULL
    }

    override fun onFinishInput() {
        editing = false
        super.onFinishInput()
    }

    /** No keys on screen, ever: the phone is the keyboard. */
    override fun onEvaluateInputViewShown(): Boolean = false

    override fun onEvaluateFullscreenMode(): Boolean = false

    /** Presses and releases [code] in the app on screen. False if there is nothing to send to. */
    fun key(code: Int): Boolean {
        val ic = currentInputConnection ?: return false
        val t = SystemClock.uptimeMillis()
        val down = KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        val up = KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        return ic.sendKeyEvent(down) && ic.sendKeyEvent(up)
    }

    /** Sends a holdable ACTION_DOWN or ACTION_UP gamepad/D-pad key event for PSP/emulator games. */
    fun gamepadKey(code: Int, down: Boolean): Boolean {
        val ic = currentInputConnection ?: run {
            if (!down) heldKeys.remove(code)
            return false
        }
        val t = SystemClock.uptimeMillis()
        val isDpad = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
        val src = if (isDpad) InputDevice.SOURCE_DPAD or InputDevice.SOURCE_GAMEPAD else InputDevice.SOURCE_GAMEPAD
        return if (down) {
            if (heldKeys.containsKey(code)) return true
            heldKeys[code] = t
            ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, src))
        } else {
            val downTime = heldKeys.remove(code) ?: t
            ic.sendKeyEvent(KeyEvent(downTime, t, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, src))
        }
    }

    fun releaseAllGamepadKeys() {
        val ic = currentInputConnection
        val t = SystemClock.uptimeMillis()
        val snapshot = heldKeys.entries.toList()
        heldKeys.clear()
        if (ic != null) {
            for ((code, downTime) in snapshot) {
                ic.sendKeyEvent(KeyEvent(downTime, t, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD))
            }
        }
    }

    /** Types [text] into the focused text box. */
    fun text(text: String): Boolean = currentInputConnection?.commitText(text, 1) ?: false
}
