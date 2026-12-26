package app.couchbox.core

/**
 * Every CouchBox game, in the order both home screens show them. [id] travels in LAUNCH packets, so
 * never reuse or renumber one. Games with a [web] id run from Neon Arcade's pages in CouchBox mode.
 */
enum class Game(val id: Int, val title: String, val tag: String, val players: String, val web: String? = null) {
    MAZE(1, "Marble Maze", "Phone jhukao, goli bachao", "1"),
    LUDO(3, "Ludo", "Chaar gotiyan, ek daud", "2-4", "ludo"),
    CARROM(4, "Carrom", "Phone se nishana lagao", "2-4", "carrom"),
    NAGAR_SETH(5, "Nagar Seth", "Shehar khareedo, ameer bano", "2-6", "nagarseth"),
    TEEN_PATTI(8, "Teen Patti", "Patte sirf aapke phone par", "3-6", "teenpatti"),
    CHESS(7, "Chess", "Do log, ek badshah", "2", "chess"),
    BINGO(10, "Bingo", "Paanch line, sabse pehle", "2-6", "bingo"),
    GUBBARE(2, "Gubbare", "Chhote bachchon ke liye", "1-4"),
    SNAKES(6, "Saanp Seedhi", "Seedhi chadho, saanp se bacho", "2-6", "snakes"),
    CALL_BREAK(9, "Call Break", "Hukum ka khel", "4", "callbreak"),
    WORD(11, "Word Guess", "Chhupa shabd pehchano", "1-6", "word"),
    TIC_TAC_TOE(12, "Tic-Tac-Toe", "Teen ek line mein", "2", "ttt"),
    DOTS(13, "Dots & Boxes", "Dibbe banao", "2-4", "dots"),
    BOWLING(14, "3D Bowling", "Swipe karke strike maro", "1-8", "bowling"),
    CYBER_DRIFT(15, "3D Cyber Drift", "Neon highway drift racing", "1", "cyberdrift"),
    ;

    companion object {
        /** LAUNCH id that means "back to the home screen". */
        const val HOME = 0

        fun byId(id: Int): Game? = values().firstOrNull { it.id == id }
    }
}

/** The party room's four letters, carried in STATE's 32-bit value while [Proto.SCREEN_PARTY] shows. */
object PartyCode {
    private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ"

    fun new(random: java.util.Random = java.security.SecureRandom()): String =
        (1..4).map { LETTERS[random.nextInt(LETTERS.length)] }.joinToString("")

    fun pack(code: String): Int = code.fold(0) { acc, c -> (acc shl 8) or c.code }

    fun unpack(value: Int): String? {
        val s = (3 downTo 0).map { ((value ushr (it * 8)) and 0xFF).toChar() }.joinToString("")
        return if (s.all { it in 'A'..'Z' }) s else null
    }
}
