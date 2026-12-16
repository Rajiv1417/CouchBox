package app.couchbox.tv

import android.content.Context
import kotlin.random.Random

/** The TV's room code: made once and kept, shared by the games screen and the Wi-Fi remote. */
object RoomCode {
    @Synchronized
    fun get(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences("couchbox", Context.MODE_PRIVATE)
        var code = prefs.getInt("room_code", 0)
        if (code !in 1000..9999) {
            code = Random.nextInt(1000, 10000)
            prefs.edit().putInt("room_code", code).apply()
        }
        return code
    }
}
