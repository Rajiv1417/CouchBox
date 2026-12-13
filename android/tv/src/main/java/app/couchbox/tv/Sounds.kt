package app.couchbox.tv

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Short game sounds, synthesised at start-up so the app needs no audio files. */
class Sounds {
    private val rate = 22_050
    private val thudTrack = make(synth(0.09f) { t -> (sin(2 * PI * 95 * t) * exp(-t / 0.022)).toFloat() })
    private val plopTrack = make(synth(0.32f) { t ->
        val f = 620 - 1500 * t   // falling pitch
        (sin(2 * PI * f * t) * exp(-t / 0.12)).toFloat() * 0.8f
    })
    private val dingTrack = make(synth(0.42f) { t ->
        val f = if (t < 0.12) 880.0 else 1318.5
        val local = if (t < 0.12) t else t - 0.12
        (sin(2 * PI * f * t) * exp(-local / 0.15)).toFloat() * 0.6f
    })

    fun thud(volume: Float) = play(thudTrack, volume)
    fun plop() = play(plopTrack, 0.9f)
    fun ding() = play(dingTrack, 0.8f)

    fun release() {
        for (t in listOf(thudTrack, plopTrack, dingTrack)) {
            try {
                t?.release()
            } catch (e: Exception) {
                // already released
            }
        }
    }

    private fun synth(seconds: Float, wave: (Double) -> Float): ShortArray {
        val n = (seconds * rate).toInt()
        return ShortArray(n) { i ->
            val v = wave(i.toDouble() / rate).coerceIn(-1f, 1f)
            (v * Short.MAX_VALUE * 0.9f).toInt().toShort()
        }
    }

    private fun make(pcm: ShortArray): AudioTrack? = try {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
            .also { it.write(pcm, 0, pcm.size) }
    } catch (e: Exception) {
        null   // no sound is better than a crash
    }

    private fun play(track: AudioTrack?, volume: Float) {
        val t = track ?: return
        try {
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
            t.reloadStaticData()
            t.setVolume(volume.coerceIn(0f, 1f))
            t.play()
        } catch (e: Exception) {
            // ignore
        }
    }
}
