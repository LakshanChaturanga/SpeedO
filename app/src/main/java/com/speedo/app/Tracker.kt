package com.speedo.app

import android.content.Context
import android.graphics.Color
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.math.*

data class Lap(val n: Int, val ms: Long, val m: Double, val maxKmh: Float)
data class RoutePt(val x: Double, val y: Double, val kmh: Float, val lapMarker: Int? = null)

object Tracker {
    enum class St { IDLE, RUN, PAUSE, DONE }
    val GREEN = Color.parseColor("#00E676")
    val ORANGE = Color.parseColor("#FF9100")
    val RED = Color.parseColor("#FF1744")

    @Volatile var state = St.IDLE
    @Volatile var mode = 0                 // 0 = Runner, 1 = Vehicle
    @Volatile var digitalStyle = false
    @Volatile var voiceEnabled = true
    @Volatile var kmh = 0f
    @Volatile var maxKmh = 0f
    @Volatile var distM = 0.0
    @Volatile var movingMs = 0L
    @Volatile var alt = Double.NaN
    @Volatile var gain = 0.0
    @Volatile var loss = 0.0
    @Volatile var minAlt = Double.NaN
    @Volatile var maxAlt = Double.NaN
    @Volatile var acc = 99f
    @Volatile var lastFix = 0L
    @Volatile var startWall = 0L
    @Volatile var endWall = 0L
    @Volatile var satsUsed = 0
    @Volatile var satsSeen = 0
    @Volatile var svcRunning = false
    @Volatile var hasBaro = false
    @Volatile var gyroActive = false
    @Volatile var fusedHeading: Float? = null

    val laps = ArrayList<Lap>()
    val splits = ArrayList<Long>()
    val routePoints = ArrayList<RoutePt>()

    private var acc0 = 0L
    private var t0 = 0L
    private var prevNs = 0L
    private var lastV = 0f
    private var kalmanV = 0f
    private var kalmanP = 1f
    private var linearAccMag = 0f
    private var altRef = Double.NaN
    private var refLoc: Location? = null
    private var pAvg = Float.NaN
    private var baroAlt = 0.0
    private var offset = Double.NaN
    private var lapMs = 0L
    private var lapM = 0.0
    private var lapMax = 0f

    private var originLat = Double.NaN
    private var originLon = Double.NaN
    private var lastDeadX = 0.0
    private var lastDeadY = 0.0
    private var lastDeadAt = 0L
    private var lastGyroNs = 0L

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lastSpokenTag: String? = null
    private var lastSpokenAt = 0L

    fun initVoice(context: Context) {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                ttsReady = true
            }
        }
    }

    private fun checkVoice(v: Float) {
        if (!voiceEnabled || !ttsReady) return
        val spoken = if (mode == 0) when {
            v > 30 -> "Speedster"
            v > 20 -> "Sprinter"
            v > 7 -> "Runner"
            else -> null
        } else when {
            v > 100 -> "Very Fast"
            v > 60 -> "High"
            v > 20 -> "Normal"
            else -> null
        }
        if (spoken == null) { lastSpokenTag = null; return }
        if (spoken == lastSpokenTag) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastSpokenAt < 1400L) return
        lastSpokenTag = spoken
        lastSpokenAt = now
        tts?.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "speedo_zone")
    }

    val gnssCb = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var u = 0
            for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) u++
            satsUsed = u
            satsSeen = status.satelliteCount
        }
    }

    fun elapsed(): Long = acc0 + if (state == St.RUN) SystemClock.elapsedRealtime() - t0 else 0L
    fun avgKmh(): Float = if (movingMs > 0) (distM / (movingMs / 1000.0) * 3.6).toFloat() else 0f
    fun avgOverallKmh(): Float {
        val e = elapsed()
        return if (e > 0) (distM / (e / 1000.0) * 3.6).toFloat() else 0f
    }

    fun liveKmh(): Float =
        if (lastFix == 0L || SystemClock.elapsedRealtime() - lastFix > 3500) 0f else kmh

    fun start() {
        if (state == St.IDLE) { clear(); startWall = System.currentTimeMillis() }
        if (state == St.IDLE || state == St.PAUSE) { t0 = SystemClock.elapsedRealtime(); state = St.RUN }
    }
    fun pause() { if (state == St.RUN) { acc0 = elapsed(); state = St.PAUSE } }
    fun finish() {
        if (state != St.RUN && state != St.PAUSE) return
        acc0 = elapsed(); state = St.DONE; endWall = System.currentTimeMillis()
        if (laps.isNotEmpty() && distM - lapM > 3) addLap(acc0)
    }
    fun reset() { clear(); state = St.IDLE }
    fun lap() { if (state == St.RUN) addLap(elapsed()) }

    private fun addLap(e: Long) {
        val n = laps.size + 1
        laps.add(Lap(n, e - lapMs, distM - lapM, lapMax))
        lapMs = e; lapM = distM; lapMax = 0f
        if (routePoints.isNotEmpty()) {
            val last = routePoints.last()
            routePoints.add(last.copy(lapMarker = n))
        }
    }

    private fun clear() {
        acc0 = 0; maxKmh = 0f; distM = 0.0; movingMs = 0; gain = 0.0; loss = 0.0
        minAlt = Double.NaN; maxAlt = Double.NaN; altRef = Double.NaN
        laps.clear(); splits.clear(); routePoints.clear()
        originLat = Double.NaN; originLon = Double.NaN
        lapMs = 0; lapM = 0.0; lapMax = 0f
        startWall = 0L; endWall = 0L; lastSpokenTag = null
        kalmanV = 0f; kalmanP = 1f; SoundEngine.reset()
    }

    fun statusFor(v: Float): Pair<String, Int> =
        if (mode == 0) when {
            v > 30 -> "SPEEDSTER" to RED
            v > 20 -> "SPRINTER" to ORANGE
            v > 7 -> "RUNNER" to GREEN
            v > 1.2f -> "WALKING" to GREEN
            else -> "STANDING" to GREEN
        } else when {
            v > 100 -> "VERY FAST" to RED
            v > 60 -> "HIGH" to ORANGE
            v > 20 -> "NORMAL" to GREEN
            v > 1.5f -> "SLOW" to GREEN
            else -> "STOPPED" to GREEN
        }

    fun onGyro(zRadPerSec: Float, timestampNs: Long) {
        gyroActive = true
        if (lastGyroNs != 0L) {
            val dt = ((timestampNs - lastGyroNs) / 1e9).coerceIn(0.0, 0.2)
            val degDelta = -(zRadPerSec * 180.0 / PI * dt).toFloat()
            fusedHeading = ((fusedHeading ?: 0f) + degDelta + 360f) % 360f
            val nowMs = SystemClock.elapsedRealtime()
            if (state == St.RUN && lastV > 0.7f && !originLat.isNaN() && nowMs - lastDeadAt >= 450L) {
                val stepDt = (nowMs - lastDeadAt) / 1000.0
                if (stepDt <= 2.5) {
                    val stepD = lastV * stepDt
                    val rad = Math.toRadians((fusedHeading ?: 0f).toDouble())
                    lastDeadX += sin(rad) * stepD
                    lastDeadY += cos(rad) * stepD
                    lastDeadAt = nowMs
                    routePoints.add(RoutePt(lastDeadX, lastDeadY, kmh))
                }
            }
        }
        lastGyroNs = timestampNs
    }

    fun onLinearAccel(mag: Float) {
        linearAccMag = linearAccMag * 0.7f + mag * 0.3f
    }

    fun onLocation(l: Location) {
        acc = l.accuracy
        lastFix = SystemClock.elapsedRealtime()
        val tNs = l.elapsedRealtimeNanos

        var v = lastV
        if (l.hasSpeed()) {
            v = l.speed
        } else {
            val r = refLoc
            if (r == null) refLoc = l
            else {
                val s = (tNs - r.elapsedRealtimeNanos) / 1e9f
                if (s >= 0.8f) {
                    v = if (s <= 10f && l.accuracy <= 35f) r.distanceTo(l) / s else 0f
                    refLoc = l
                }
            }
        }

        if (v < 0.35f || (v < 0.65f && linearAccMag < 0.45f)) v = 0f
        if (l.accuracy > 55f && v < 1.8f) v = 0f
        if (v > 125f) return

        var dt = if (prevNs == 0L) 0L else (tNs - prevNs) / 1_000_000
        if (dt < 0 || dt > 10000) dt = 0
        val dtSec = dt / 1000f
        if (dt > 0) {
            val up = 18f * dtSec
            if (v - lastV > up) v = lastV + up
        }
        prevNs = tNs

        // 1D Kalman speed filter weighted by GPS accuracy & acceleration
        val q = (0.35f + linearAccMag.coerceAtMost(2.5f)) * dtSec.coerceIn(0.2f, 3f)
        val rNoise = ((l.accuracy.coerceAtLeast(4f) / 14f) * (l.accuracy.coerceAtLeast(4f) / 14f)).coerceAtLeast(0.2f)
        val pPred = kalmanP + q
        val kGain = pPred / (pPred + rNoise)
        var vFilt = if (v == 0f) 0f else kalmanV + kGain * (v - kalmanV)
        if (vFilt < 0.3f) vFilt = 0f
        kalmanV = vFilt
        kalmanP = (1f - kGain) * pPred

        if (l.hasBearing() && vFilt > 0.7f && l.accuracy <= 40f) {
            val cur = fusedHeading
            fusedHeading = if (cur == null) l.bearing else {
                val diff = ((((l.bearing - cur) % 360f) + 540f) % 360f) - 180f
                (cur + diff * 0.25f + 360f) % 360f
            }
        }

        if (state == St.RUN && dt > 0 && l.accuracy <= 50f) {
            distM += (vFilt + lastV) / 2.0 * dt / 1000.0
            if (vFilt > 0f) movingMs += dt
            while (distM >= (splits.size + 1) * 1000.0) splits.add(elapsed())
        }
        lastV = vFilt
        kmh = vFilt * 3.6f

        if (state == St.RUN && l.accuracy <= 35f) {
            if (kmh > maxKmh) maxKmh = kmh
            if (kmh > lapMax) lapMax = kmh
        }

        if (state == St.RUN && l.accuracy <= 45f) {
            if (originLat.isNaN()) {
                originLat = l.latitude; originLon = l.longitude
            }
            val cosLat = cos(Math.toRadians(originLat))
            val x = (l.longitude - originLon) * 111320.0 * cosLat
            val y = (l.latitude - originLat) * 111132.0
            lastDeadX = x; lastDeadY = y; lastDeadAt = SystemClock.elapsedRealtime()
            val prevPt = routePoints.lastOrNull()
            if (prevPt == null || hypot(x - prevPt.x, y - prevPt.y) >= 1.0) {
                routePoints.add(RoutePt(x, y, kmh))
            }
        }

        checkVoice(kmh)
        SoundEngine.onSpeedUpdate(kmh, digitalStyle, mode)

        if (l.hasAltitude() && l.accuracy <= 40f) {
            if (hasBaro) {
                val d = l.altitude - baroAlt
                offset = if (offset.isNaN()) d else offset * 0.98 + d * 0.02
                fuse()
            } else {
                alt = if (alt.isNaN()) l.altitude else alt * 0.85 + l.altitude * 0.15
                track(1.5)
            }
        }
    }

    fun onPressure(hPa: Float) {
        pAvg = if (pAvg.isNaN()) hPa else pAvg * 0.92f + hPa * 0.08f
        baroAlt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, pAvg).toDouble()
        hasBaro = true
        if (!offset.isNaN()) fuse()
    }

    private fun fuse() { alt = baroAlt + offset; track(0.5) }
    private fun track(thr: Double) {
        if (state != St.RUN) return
        if (minAlt.isNaN() || alt < minAlt) minAlt = alt
        if (maxAlt.isNaN() || alt > maxAlt) maxAlt = alt
        if (altRef.isNaN()) altRef = alt
        if (alt - altRef >= thr) { gain += alt - altRef; altRef = alt }
        else if (altRef - alt >= thr) { loss += altRef - alt; altRef = alt }
    }
}
