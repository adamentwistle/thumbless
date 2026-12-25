package dev.agentphone

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Two soft finger taps, to say "I'm listening" to someone who isn't looking. */
object Chime {
    private const val RATE = 24_000

    fun play() {
        val sound = sound()
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(sound.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        track.write(sound, 0, sound.size)
        track.notificationMarkerPosition = sound.size - 1
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(done: AudioTrack) = done.release()
            override fun onPeriodicNotification(track: AudioTrack) {}
        })
        track.play()
    }

    private fun sound(): ShortArray {
        val out = ShortArray(RATE * 3 / 10)
        for ((start, pitch) in listOf(0.0 to 330.0, 0.11 to 494.0)) {
            for (i in (start * RATE).toInt() until out.size) {
                val t = i.toDouble() / RATE - start
                val tap = sin(2 * PI * pitch * t) * exp(-t * 30) + 0.4 * sin(2 * PI * pitch * 2.71 * t) * exp(-t * 60)
                out[i] = (out[i] + tap * 5200).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }
}
