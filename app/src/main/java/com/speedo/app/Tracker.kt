package com.speedo.app

import android.graphics.Color
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.os.SystemClock

data class Lap(val n: Int, val ms: Long, val m: Double, val maxKmh: Float)

object Tracker {
    enum class St { IDLE, RUN, PAUSE, DONE }
    val GREEN = Color.parseColor("#00E676"); val ORANGE = Color.parseColor("#FF9100"); val RED = Color.parseColor("#FF1744")

    @Volatile var state = St.IDLE
    @Volatile var mode = 0                 // 0 = Runner, 1 = Vehicle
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

    val laps = ArrayList<Lap>()
    val splits = ArrayList<Long>()          // elapsed ms at the moment each full km was completed

    private var acc0 = 0L; private var t0 = 0L
    private var prevNs = 0L; private var lastV = 0f; private var altRef = Double.NaN
    private var refLoc: Location? = null
    private var pAvg = Float.NaN; private var baroAlt = 0.0; private var offset = Double.NaN
    private var lapMs = 0L; private var lapM = 0.0; private var lapMax = 0f

    // Satellite counter (shown on screen so you can see whether GPS really has a lock)
    val gnssCb = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var u = 0
            for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) u++
            satsUsed = u; satsSeen = status.satelliteCount
        }
    }

    fun elapsed(): Long = acc0 + if (state == St.RUN) SystemClock.elapsedRealtime() - t0 else 0L
    fun avgKmh(): Float = if (movingMs > 0) (distM / (movingMs / 1000.0) * 3.6).toFloat() else 0f           // average while moving
    fun avgOverallKmh(): Float { val e = elapsed(); return if (e > 0) (distM / (e / 1000.0) * 3.6).toFloat() else 0f }

    /** Speed for display: drops to 0 if GPS has gone quiet, so the needle never freezes on an old value. */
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
        laps.add(Lap(laps.size + 1, e - lapMs, distM - lapM, lapMax)); lapMs = e; lapM = distM; lapMax = 0f
    }
    private fun clear() {
        acc0 = 0; maxKmh = 0f; distM = 0.0; movingMs = 0; gain = 0.0; loss = 0.0; minAlt = Double.NaN; maxAlt = Double.NaN
        altRef = Double.NaN; laps.clear(); splits.clear(); lapMs = 0; lapM = 0.0; lapMax = 0f
        startWall = 0L; endWall = 0L
    }

    fun statusFor(v: Float): Pair<String, Int> =
        if (mode == 0) when {
            v > 30 -> "SPEEDSTER" to RED
            v > 20 -> "SPRINTER" to ORANGE
            v > 7 -> "RUNNER" to GREEN
            v > 1 -> "WALKING" to GREEN
            else -> "STANDING" to GREEN
        } else when {
            v > 100 -> "VERY FAST" to RED
            v > 60 -> "HIGH" to ORANGE
            v > 20 -> "NORMAL" to GREEN
            v > 1 -> "SLOW" to GREEN
            else -> "STOPPED" to GREEN
        }
    fun status(): Pair<String, Int> = statusFor(liveKmh())

    fun onLocation(l: Location) {
        acc = l.accuracy; lastFix = SystemClock.elapsedRealtime()
        val tNs = l.elapsedRealtimeNanos
        val sAcc = if (l.hasSpeedAccuracy()) l.speedAccuracyMetersPerSecond else 0f

        // 1) raw speed: use GPS Doppler speed; if the phone gives none, derive it from positions >= 1 s apart
        var v = lastV
        if (l.hasSpeed()) {
            v = l.speed
        } else {
            val r = refLoc
            if (r == null) refLoc = l
            else {
                val s = (tNs - r.elapsedRealtimeNanos) / 1e9f
                if (s >= 1f) { v = if (s <= 6f && l.accuracy <= 30f) r.distanceTo(l) / s else 0f; refLoc = l }
            }
        }

        // 2) noise filters (they zero the speed instead of freezing the meter, as the old version did)
        if (v < 0.6f) v = 0f                                   // standing-still GPS jitter
        if (sAcc > 3f && v < sAcc) v = 0f                      // speed is smaller than its own error -> noise
        if (l.accuracy > 50f && v < 2f) v = 0f                 // very weak fix: slow "speed" is drift
        if (v > 120f) return                                   // > 430 km/h: GPS glitch

        // 3) limit impossible acceleration instead of throwing the fix away
        var dt = if (prevNs == 0L) 0L else (tNs - prevNs) / 1_000_000
        if (dt < 0 || dt > 5000) dt = 0
        if (dt > 0) { val up = 15f * dt / 1000f; if (v - lastV > up) v = lastV + up }
        prevNs = tNs

        // 4) distance, moving time, km splits (speed integrated: no position jitter adds fake distance)
        if (state == St.RUN && dt > 0 && l.accuracy <= 40f) {
            distM += (v + lastV) / 2.0 * dt / 1000.0
            if (v > 0f) movingMs += dt
            while (distM >= (splits.size + 1) * 1000.0) splits.add(elapsed())
        }
        lastV = v; kmh = v * 3.6f

        // 5) top speed only from good fixes
        if (state == St.RUN && l.accuracy <= 25f && sAcc <= 3f) {
            if (kmh > maxKmh) maxKmh = kmh
            if (kmh > lapMax) lapMax = kmh
        }

        // 6) altitude
        if (l.hasAltitude() && l.accuracy <= 30f) {
            if (hasBaro) {
                val d = l.altitude - baroAlt           // GPS only anchors the barometer's absolute level
                offset = if (offset.isNaN()) d else offset * 0.98 + d * 0.02
                fuse()
            } else {
                alt = if (alt.isNaN()) l.altitude else alt * 0.85 + l.altitude * 0.15
                track(1.5)
            }
        }
    }

    // Barometer: very smooth short-term changes (+/-0.3 m), GPS supplies the absolute reference.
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
