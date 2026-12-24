package com.speedo.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

object SoundEngine {
    @Volatile var enabled = true
    private var lastSpeed = 0f
    private var lastPlayedAt = 0L

    fun reset() {
        lastSpeed = 0f
        lastPlayedAt = 0L
    }

    fun playPreview(digital: Boolean, mode: Int) {
        if (!enabled) return
        val ratio = if (mode == 0) 0.45f else 0.35f
        if (digital) playDigitalRise(ratio) else playAnalogRise(ratio)
    }

    fun onSpeedUpdate(newSpeedKmh: Float, digital: Boolean, mode: Int) {
        if (!enabled) {
            lastSpeed = newSpeedKmh
            return
        }
        val minStep = if (mode == 0) 0.25f else 0.5f
        val delta = newSpeedKmh - lastSpeed
        if (newSpeedKmh < 0.5f || delta < minStep) {
            if (newSpeedKmh < lastSpeed) lastSpeed = newSpeedKmh
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastPlayedAt < 140L) return
        lastSpeed = newSpeedKmh
        lastPlayedAt = now

        val maxScale = if (mode == 0) 40f else 200f
        val ratio = (newSpeedKmh / maxScale).coerceIn(0f, 1f)
        if (digital) playDigitalRise(ratio) else playAnalogRise(ratio)
    }

    private fun playAnalogRise(ratio: Float) {
        thread(isDaemon = true) {
            val sr = 22050
            val durMs = 145
            val count = sr * durMs / 1000
            val buf = ShortArray(count)
            val f0 = 160.0 + ratio * 300.0
            val f1 = f0 * 1.28
            var phase = 0.0
            for (i in 0 until count) {
                val t = i.toDouble() / count
                val freq = f0 + (f1 - f0) * t
                phase += 2.0 * PI * freq / sr
                val env = (if (t < 0.14) t / 0.14 else exp(-(t - 0.14) * 3.8))
                val wave = sin(phase) * 0.72 + sin(phase * 2.0) * 0.22
                buf[i] = (wave * env * 12000.0).toInt().coerceIn(-32767, 32767).toShort()
            }
            playPcm(buf, sr)
        }
    }

    private fun playDigitalRise(ratio: Float) {
        thread(isDaemon = true) {
            val sr = 22050
            val durMs = 95
            val count = sr * durMs / 1000
            val buf = ShortArray(count)
            val f1 = 480.0 + ratio * 460.0
            val f2 = f1 * 1.25
            val f3 = f1 * 1.5
            var phase = 0.0
            for (i in 0 until count) {
                val t = i.toDouble() / count
                val freq = when { t < 0.33 -> f1; t < 0.66 -> f2; else -> f3 }
                phase += 2.0 * PI * freq / sr
                val env = if (t < 0.08) t / 0.08 else (1.0 - (t - 0.08) / 0.92).coerceAtLeast(0.0)
                buf[i] = (sin(phase) * env * 11500.0).toInt().coerceIn(-32767, 32767).toShort()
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
            Thread.sleep(160)
            track.release()
        } catch (_: Exception) { }
    }
}
