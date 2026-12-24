package com.speedo.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

object SoundEngine {
    @Volatile var enabled = true

    fun reset() {}

    // Gauge rise-up sweep is muted per user preference (voice alerts remain active in Tracker)
    fun onSpeedUpdate(newSpeedKmh: Float, digital: Boolean, mode: Int) {}

    fun playClick() {
        if (!enabled) return
        thread(isDaemon = true) {
            val sr = 22050
            val count = sr * 26 / 1000
            val buf = ShortArray(count)
            var phase = 0.0
            for (i in 0 until count) {
                val t = i.toDouble() / count
                val freq = 1050.0 - 600.0 * t
                phase += 2.0 * PI * freq / sr
                val env = if (t < 0.12) t / 0.12 else exp(-(t - 0.12) * 8.0)
                buf[i] = (sin(phase) * env * 9500.0).toInt().coerceIn(-32767, 32767).toShort()
            }
            playPcm(buf, sr)
        }
    }

    fun playStart() {
        if (!enabled) return
        playSequence(doubleArrayOf(523.25, 659.25, 783.99), 80, 140)
    }

    fun playFinish() {
        if (!enabled) return
        playSequence(doubleArrayOf(523.25, 659.25, 783.99, 1046.5), 90, 220)
    }

    private fun playSequence(freqs: DoubleArray, stepMs: Int, noteMs: Int) {
        thread(isDaemon = true) {
            val sr = 22050
            val totalMs = (freqs.size - 1) * stepMs + noteMs
            val totalSamples = sr * totalMs / 1000
            val mix = DoubleArray(totalSamples)
            for ((idx, freq) in freqs.withIndex()) {
                val offset = sr * (idx * stepMs) / 1000
                val nCount = sr * noteMs / 1000
                var phase = 0.0
                for (i in 0 until nCount) {
                    if (offset + i >= totalSamples) break
                    val t = i.toDouble() / nCount
                    phase += 2.0 * PI * freq / sr
                    val env = if (t < 0.1) t / 0.1 else exp(-(t - 0.1) * 4.0)
                    mix[offset + i] += sin(phase) * env * 9000.0
                }
            }
            val buf = ShortArray(totalSamples) { i ->
                mix[i].toInt().coerceIn(-32767, 32767).toShort()
            }
            playPcm(buf, sr)
        }
    }

    private fun playPcm(samples: ShortArray, sampleRate: Int) {
        try {
            val track = AudioTrack.Builder()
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
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep((samples.size * 1000L / sampleRate) + 40L)
            track.release()
        } catch (_: Exception) { }
    }
}
