package app.couchbox.core

import java.util.Locale

/**
 * Runs the TV server with no screen for about a minute. CI starts this, then
 * tools/fake_phone.py plays a phone against it.
 *
 * Usage: headlessTv [roomCode]
 */
fun main(args: Array<String>) {
    val code = args.firstOrNull()?.toIntOrNull() ?: 4242
    val server = TvServer(roomCode = code, tvName = "Headless TV")
    server.onSecond = { players ->
        for (p in players) {
            println(String.format(Locale.ROOT, "PLAYER %d roll=%.1f pitch=%.1f pps=%d", p.slot + 1, p.roll, p.pitch, p.pps))
        }
    }
    server.start()
    if (server.bindError != null) {
        println("CouchBox TV failed to open port ${Proto.PORT}: ${server.bindError}")
        return
    }
    println("CouchBox TV ready: port ${Proto.PORT}, room code $code")
    System.out.flush()

    var last = System.nanoTime()
    val end = System.currentTimeMillis() + 60_000
    while (System.currentTimeMillis() < end) {
        Thread.sleep(16)
        val now = System.nanoTime()
        server.update((now - last) / 1e9f)
        last = now
        System.out.flush()
    }
    server.close()
}
