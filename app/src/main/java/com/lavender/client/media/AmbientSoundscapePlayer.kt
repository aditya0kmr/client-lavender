package com.lavender.client.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight procedural ambient soundscape generator (zero asset bloat).
 * Supports NONE, ROOM_AMBIENCE, RAIN_AMBIENCE, and NATURE.
 */
class AmbientSoundscapePlayer {
    private val playing = AtomicBoolean(false)
    private var currentMode: String = "NONE"
    private var track: AudioTrack? = null
    private var worker: Thread? = null

    fun setSoundscape(mode: String, muted: Boolean) {
        val target = if (muted) "NONE" else mode.trim().uppercase()
        if (target == currentMode && (target == "NONE" || playing.get())) return
        stop()
        currentMode = target
        if (target == "NONE") return

        val sampleRate = 16_000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(2048)

        val audioTrack = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return

        track = audioTrack
        playing.set(true)
        worker = Thread {
            val buf = ShortArray(1024)
            var lp = 0.0
            var phase = 0.0
            val gain = when (target) {
                "RAIN_AMBIENCE" -> 0.045
                "NATURE" -> 0.035
                else -> 0.018 // ROOM_AMBIENCE
            }
            val alpha = when (target) {
                "RAIN_AMBIENCE" -> 0.22
                "NATURE" -> 0.10
                else -> 0.04
            }
            runCatching {
                audioTrack.play()
                while (playing.get()) {
                    for (i in buf.indices) {
                        val white = Random.nextDouble(-1.0, 1.0)
                        lp += alpha * (white - lp)
                        val mod = if (target == "NATURE") 0.65 + 0.35 * sin(phase) else 1.0
                        phase += 0.00025
                        val sample = (lp * mod * gain * Short.MAX_VALUE).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        buf[i] = sample.toShort()
                    }
                    audioTrack.write(buf, 0, buf.size)
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        playing.set(false)
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
        worker = null
    }
}
