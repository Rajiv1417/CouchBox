package app.couchbox.tv

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Short game sounds, synthesised at start-up so the app needs no audio files. */
class Sounds {
    private val rate = 22_050
    private val noise = java.util.Random(1)

    // A wooden knock: a short click for the attack, then a body at 210 Hz and 140 Hz.
    // (Below about 120 Hz small TV speakers play almost nothing, so no deep bass here.)
    private val thudTrack = make(synth(0.13f) { t ->
        val body = sin(2 * PI * 210 * t) * exp(-t / 0.035) + 0.6 * sin(2 * PI * 140 * t) * exp(-t / 0.05)
        val click = if (t < 0.006) (noise.nextDouble() * 2 - 1) * (1 - t / 0.006) * 0.7 else 0.0
        (body * 0.7 + click).toFloat()
    })
    // A balloon pop: a burst of noise and a quick rising chirp.
    private val popTrack = make(synth(0.12f) { t ->
        val burst = if (t < 0.005) (noise.nextDouble() * 2 - 1) * 0.9 else 0.0
        val f = 900 + 2600 * t
        (burst + sin(2 * PI * f * t) * exp(-t / 0.03) * 0.6).toFloat()
    })

    // "Shabash!": C-E-G-C going up, the last note held.
    private val melodyTrack = make(synth(1.0f) { t ->
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.5)
        val i = min(3, (t / 0.16).toInt())
        val local = t - i * 0.16
        val env = if (i < 3) exp(-local / 0.12) else exp(-local / 0.35)
        ((sin(2 * PI * notes[i] * t) * 0.55 + sin(2 * PI * notes[i] * 2 * t) * 0.2) * env).toFloat()
    })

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
    fun pop() = play(popTrack, 0.9f)
    fun melody() = play(melodyTrack, 0.9f)

    fun release() {
        for (t in listOf(thudTrack, plopTrack, dingTrack, popTrack, melodyTrack)) {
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
